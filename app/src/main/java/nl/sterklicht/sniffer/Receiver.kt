package nl.sterklicht.sniffer

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/**
 * Luistert op UDP-poort 6454 (alle netwerkkaarten, ook broadcast) en geeft elk
 * pakket aan de [Monitor]. Draait in een eigen thread; [stop] wacht niet.
 */
class Receiver(
    private val monitor: Monitor,
    private val port: Int = ArtNet.PORT,
    private val clock: () -> Long,
    private val onError: (String?) -> Unit,
) {
    @Volatile private var running = false
    @Volatile private var socket: DatagramSocket? = null
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "artnet-ontvanger").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        socket?.close()
        thread = null
    }

    private fun loop() {
        val buf = ByteArray(1024)
        while (running) {
            try {
                DatagramSocket(null).use { s ->
                    socket = s
                    s.reuseAddress = true
                    s.broadcast = true
                    s.soTimeout = 500
                    s.receiveBufferSize = 256 * 1024
                    s.bind(InetSocketAddress(port))
                    onError(null)
                    val packet = DatagramPacket(buf, buf.size)
                    while (running) {
                        try {
                            packet.setLength(buf.size)
                            s.receive(packet)
                            val from = packet.address?.hostAddress ?: "?"
                            monitor.receive(buf, packet.length, from, clock())
                        } catch (_: SocketTimeoutException) {
                            // even kijken of we moeten stoppen
                        }
                    }
                }
            } catch (e: Exception) {
                if (!running) break
                onError("Kan niet luisteren op poort $port: ${e.message ?: e.javaClass.simpleName}")
                try {
                    Thread.sleep(2000)
                } catch (_: InterruptedException) {
                    break
                }
            } finally {
                socket = null
            }
        }
    }
}
