package ma.ensa.atlas.ui

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import ma.ensa.atlas.Channel
import ma.ensa.atlas.PhotoFormat
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors

data class Line(
    val id: UUID,
    val text: String,
    val mine: Boolean,
    val status: String = "",
    val photo: Photo? = null,
    val progress: Int? = null
)
enum class Phase { IDLE, CONNECTING, INVITING, CHAT }
class Job(val track: (Closeable) -> Unit, val offer: (String) -> Unit)

/** UI state is mutated only on the platform's main event queue. */
class Session(
    private val dispatch: (() -> Unit) -> Unit,
    private val decodePreview: (ByteArray) -> ImageBitmap
) {
    var phase by mutableStateOf(Phase.IDLE); private set
    var notice by mutableStateOf(""); private set
    var invitation by mutableStateOf(""); private set
    val lines = mutableStateListOf<Line>()
    var photoDraft by mutableStateOf<Photo?>(null); private set
    var loadingPhoto by mutableStateOf(false); private set
    var sendingPhoto by mutableStateOf(false); private set
    val sessionId get() = synchronized(lock) { generation }
    private val network = Executors.newCachedThreadPool { r -> Thread(r, "atlas-network").apply { isDaemon = true } }
    private val sender = Executors.newSingleThreadExecutor { r -> Thread(r, "atlas-send").apply { isDaemon = true } }
    private val lock = Any()
    private var generation = 0
    private val resources = mutableListOf<Closeable>()
    private var channel by mutableStateOf<Channel?>(null)
    val transportProtocol get() = channel?.transportProtocol.orEmpty()
    val transportCipherSuite get() = channel?.transportCipherSuite.orEmpty()
    private var pendingPhoto: UUID? = null

    fun note(message: String) { notice = message }
    private fun closeQuietly(resource: Closeable) { runCatching { resource.close() } }
    private fun onUi(id: Int, action: () -> Unit) = dispatch {
        if (synchronized(lock) { generation == id }) action()
    }
    private fun track(id: Int, resource: Closeable) {
        val stale = synchronized(lock) {
            if (generation == id) { resources.add(resource); false } else true
        }
        if (stale) {
            closeQuietly(resource)
            throw java.io.IOException("Session closed.")
        }
    }
    fun stop(message: String = "") {
        val old = synchronized(lock) {
            generation++
            val old = resources.toList()
            resources.clear()
            old
        }
        channel = null
        old.forEach(::closeQuietly)
        phase = Phase.IDLE
        invitation = ""
        lines.clear()
        photoDraft = null
        loadingPhoto = false
        sendingPhoto = false
        pendingPhoto = null
        notice = message
    }
    fun dispose() { stop(); network.shutdownNow(); sender.shutdownNow() }

    fun begin(connect: (Job) -> Channel) {
        stop()
        val id = synchronized(lock) { generation }
        phase = Phase.CONNECTING
        network.execute {
            try {
                val job = Job({ track(id, it) }, { link ->
                    onUi(id) { invitation = link; phase = Phase.INVITING }
                })
                val live = connect(job)
                track(id, live)
                onUi(id) { invitation = ""; channel = live; phase = Phase.CHAT }
                while (true) {
                    val msg = live.receive()
                    if (msg.type == Channel.ACK) {
                        onUi(id) {
                            updateSent(msg.id) { it.copy(status = "Delivered", progress = null) }
                            if (pendingPhoto == msg.id) {
                                pendingPhoto = null
                                sendingPhoto = false
                            }
                        }
                    } else {
                        val photo = msg.photo?.let(::makePhoto)
                        onUi(id) { append(Line(msg.id, msg.text, false, photo = photo)) }
                        enqueue(id) { live.send(Channel.ACK, msg.id, "") }
                    }
                }
            } catch (ex: Exception) { fail(id, ex) }
        }
    }
    private fun fail(id: Int, ex: Exception) = onUi(id) {
        val message = when (ex) {
            is EOFException, is java.net.SocketException -> if (phase == Phase.CHAT)
                "Device disconnected. Create a new invitation on Windows to pair again."
            else "Could not connect. Check the Wi-Fi and scan a new invitation."
            is javax.crypto.AEADBadTagException -> "Message verification failed. Session closed."
            is javax.net.ssl.SSLHandshakeException -> "Could not verify the secure connection. Pair again."
            is java.net.SocketTimeoutException -> "Connection timed out. Check Wi-Fi and the Windows firewall."
            else -> ex.localizedMessage ?: "Connection closed. Pair again."
        }
        stop(message)
    }
    private fun append(item: Line) {
        if (lines.size >= 200) lines.removeAt(0)
        lines.add(item)
        if (item.photo != null) {
            // Keep existing text and bound the memory used by originals and decoded previews.
            var retainedBytes = 0
            var retainedPhotos = 0
            for (index in lines.indices.reversed()) {
                val stored = lines[index]
                val photo = stored.photo ?: continue
                retainedBytes += photo.bytes.size
                retainedPhotos++
                if (retainedBytes > 24 * 1024 * 1024 || retainedPhotos > 8) {
                    lines[index] = stored.copy(text = "Earlier photo cleared from memory.", photo = null)
                }
            }
        }
    }

    private fun updateSent(id: UUID, update: (Line) -> Line) {
        val index = lines.indexOfFirst { it.mine && it.id == id }
        if (index >= 0) lines[index] = update(lines[index])
    }

    private fun enqueue(id: Int, action: () -> Unit) {
        if (sender.isShutdown) return
        try {
            sender.execute {
                try {
                    if (sessionId == id) action()
                } catch (ex: Exception) {
                    fail(id, ex)
                }
            }
        } catch (ex: java.util.concurrent.RejectedExecutionException) {
            if (!sender.isShutdown) throw ex
        }
    }

    private fun makePhoto(bytes: ByteArray): Photo {
        val format = PhotoFormat.detect(bytes) ?: throw IOException("Choose a JPEG or PNG photo.")
        return Photo(bytes, format, decodePreview(bytes))
    }

    fun loadPhoto(id: Int, read: () -> ByteArray) {
        if (sessionId != id || phase != Phase.CHAT || loadingPhoto || sendingPhoto) return
        loadingPhoto = true
        notice = ""
        network.execute {
            val result = runCatching { makePhoto(read()) }
            onUi(id) {
                loadingPhoto = false
                result.onSuccess { photoDraft = it }
                    .onFailure { notice = it.localizedMessage ?: "Could not open the photo." }
            }
        }
    }

    fun clearPhotoDraft() {
        photoDraft = null
    }

    fun sendPhoto() {
        val live = channel ?: return
        val photo = photoDraft ?: return
        if (sendingPhoto) return
        val id = sessionId
        val messageId = UUID.randomUUID()
        photoDraft = null
        sendingPhoto = true
        pendingPhoto = messageId
        notice = ""
        append(Line(messageId, "", true, "Sending photo…", photo = photo, progress = 0))
        enqueue(id) {
            live.sendPhoto(messageId, photo.bytes) { progress ->
                onUi(id) {
                    updateSent(messageId) {
                        when {
                            it.status == "Delivered" -> it
                            progress == 100 -> it.copy(status = "Waiting for receipt…", progress = null)
                            else -> it.copy(progress = progress)
                        }
                    }
                }
            }
        }
    }

    fun savePhoto(write: () -> Unit) {
        val id = sessionId
        network.execute {
            val result = runCatching(write)
            onUi(id) {
                notice = if (result.isSuccess) "Photo saved."
                else result.exceptionOrNull()?.localizedMessage ?: "Could not save the photo."
            }
        }
    }

    fun send(text: String): Boolean {
        val live = channel ?: return false
        if (text.isBlank()) return false
        if (text.toByteArray().size > Channel.MAX_TEXT_BYTES) {
            notice = "A message can contain up to 16 KiB of UTF-8 text."
            return false
        }
        notice = ""
        val id = synchronized(lock) { generation }
        val messageId = UUID.randomUUID()
        append(Line(messageId, text, true, "Sending…"))
        enqueue(id) {
            live.send(Channel.TEXT, messageId, text)
            onUi(id) {
                updateSent(messageId) {
                    if (it.status == "Sending…") it.copy(status = "Waiting for receipt…") else it
                }
            }
        }
        return true
    }
}
