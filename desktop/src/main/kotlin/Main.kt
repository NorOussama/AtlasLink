package ma.ensa.atlas.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import ma.ensa.atlas.AccountStore
import ma.ensa.atlas.ui.*
import java.net.InetAddress
import java.nio.file.Path
import javax.swing.SwingUtilities

fun main() = launchDesktop(Host::interfaces)

fun launchDesktop(networks: () -> List<InetAddress>) = application {
    val session = remember { Session({ work -> SwingUtilities.invokeLater(work) }, ::desktopPhotoPreview) }
    val access = remember { LocalAccess() }
    val accounts = remember {
        val root = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
            ?.let { Path.of(it, "AtlasLink") }
            ?: Path.of(System.getProperty("user.home"), ".atlaslink")
        AccountStore(root.resolve("accounts"))
    }
    Window(onCloseRequest = { session.dispose(); exitApplication() }, title = "AtlasLink",
        state = rememberWindowState(width = 800.dp, height = 750.dp)) {
        Frame(session, access, accounts, "Desktop", "Android phone",
            pickPhoto = { pickDesktopPhoto(window, session) },
            savePhoto = { saveDesktopPhoto(window, session, it) }
        ) { HostPanel(session, networks) }
    }
}

@Composable private fun HostPanel(session: Session, networks: () -> List<InetAddress>) {
    var interfaces by remember { mutableStateOf(runCatching(networks).getOrDefault(emptyList<InetAddress>())) }
    var selected by remember { mutableStateOf(interfaces.firstOrNull()) }
    var choosing by remember { mutableStateOf(false) }
    Title("Pair your phone")
    when (session.phase) {
        Phase.IDLE -> {
            Hint("Connect both devices to the same Wi-Fi or personal hotspot, then create an invitation.")
            if (interfaces.isNotEmpty()) Box {
                OutlinedButton(onClick = { choosing = true }) { Text("Network address   " + selected?.hostAddress + "   ▾") }
                DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                    interfaces.forEach { ip -> DropdownMenuItem(onClick = { selected = ip; choosing = false }) { Text(ip.hostAddress) } }
                }
            } else Hint("No network address found. Connect to Wi-Fi and refresh.")
            Row {
                Action("Create invitation", selected != null) {
                    val ip = selected ?: return@Action
                    session.begin { job ->
                        Host(ip).use { host ->
                            job.track(host)
                            job.offer(host.invite.link())
                            host.await()
                        }
                    }
                }
                TextButton(onClick = {
                    interfaces = runCatching(networks).getOrDefault(emptyList())
                    selected = interfaces.firstOrNull()
                }) { Text("Refresh networks") }
            }
        }
        Phase.INVITING -> {
            Hint("Scan this one-use invitation in AtlasLink on Android. It expires after two minutes.")
            val code = remember(session.invitation) { QRCodeWriter().encode(session.invitation, BarcodeFormat.QR_CODE, 1, 1) }
            Canvas(Modifier.size(252.dp).background(Color.White)) {
                val cell = kotlin.math.floor(size.minDimension / code.width)
                val origin = kotlin.math.floor((size.minDimension - cell * code.width) / 2)
                for (y in 0 until code.height) for (x in 0 until code.width) if (code[x,y])
                    drawRect(Color.Black, Offset(origin + x * cell, origin + y * cell), Size(cell, cell))
            }
            Hint("Waiting for Android on " + selected?.hostAddress)
            OutlinedButton(onClick = { session.stop() }) { Text("Cancel invitation") }
        }
        Phase.CONNECTING -> { LinearProgressIndicator(); Hint("Preparing a private invitation…") }
        Phase.CHAT -> Unit
    }
}
