package ma.ensa.atlas

import ma.ensa.atlas.desktop.Host
import ma.ensa.atlas.ui.Phase
import ma.ensa.atlas.ui.Session
import java.net.InetAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Reuse both app session objects across disconnects to exercise queued callbacks and receipts. */
fun checkSessionRecovery() {
    val queue = LinkedBlockingQueue<() -> Unit>()
    fun device() = Session({ queue.add(it) }, { error("Unexpected photo") })
    val desktop = device()
    val phone = device()
    fun awaitState(description: String, ready: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
        while (!ready()) {
            check(System.nanoTime() < deadline) { "Timed out: $description" }
            queue.poll(100, TimeUnit.MILLISECONDS)?.invoke()
        }
    }
    fun pair(): String {
        desktop.begin { job ->
            Host(InetAddress.getByName("127.0.0.1")).use { host ->
                job.track(host)
                job.offer(host.invite.link())
                host.await()
            }
        }
        awaitState("invitation") { desktop.phase == Phase.INVITING }
        val link = desktop.invitation
        phone.begin { job -> Pairing.join(Invite.parse(link), job.track) }
        awaitState("paired") { desktop.phase == Phase.CHAT && phone.phase == Phase.CHAT }
        check(desktop.transportProtocol == "TLSv1.3")
        check(desktop.transportCipherSuite.isNotBlank() && phone.transportCipherSuite == desktop.transportCipherSuite)
        check(phone.lines.isEmpty() && desktop.lines.isEmpty())
        return link
    }
    fun exchange(from: Session, to: Session, text: String) {
        check(from.send(text))
        awaitState("new message and receipt") {
            from.lines.lastOrNull()?.status == "Delivered" && to.lines.lastOrNull()?.text == text
        }
    }
    try {
        val first = pair()
        exchange(phone, desktop, "First session")
        phone.stop()
        awaitState("desktop detects closed peer") { desktop.phase == Phase.IDLE }
        check(desktop.lines.isEmpty() && desktop.transportCipherSuite.isEmpty())
        check(first != pair())
        exchange(desktop, phone, "Reconnected")
        desktop.stop()
        awaitState("phone detects closed peer") { phone.phase == Phase.IDLE }
        check(phone.lines.isEmpty() && phone.transportProtocol.isEmpty())
        println("PASS disconnect from either device, fresh pairing, cleared session state and post-reconnect delivery")
    } finally {
        desktop.dispose()
        phone.dispose()
    }
}
