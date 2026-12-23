package nl.sterklicht.sniffer

import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException

/** Waarom ontvangen niet (helemaal) lukt; het scherm maakt er een zin van. */
sealed interface ReceiverError {
    val port: Int
    class CannotListen(override val port: Int, val cause: String) : ReceiverError
    /** Aanmelden bij multicast mislukt; unicast komt nog wel binnen. */
    class NoMulticast(override val port: Int) : ReceiverError
}

/**
 * Luistert op één UDP-poort (alle netwerkkaarten, ook broadcast) en meldt zich
 * desgewenst aan bij multicastgroepen. Draait in een eigen thread; [stop] wacht niet.
 */
class Receiver(
    private val port: Int,
    private val multicastGroups: List<String> = emptyList(),
    private val onPacket: (buf: ByteArray, len: Int, from: String) -> Unit,
    private val onError: (ReceiverError?) -> Unit,
) {
    @Volatile private var running = false
    @Volatile private var socket: MulticastSocket? = null
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "ontvanger-$port").apply {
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
        val buf = ByteArray(1500)
        while (running) {
            try {
                MulticastSocket(null).use { s ->
                    socket = s
                    s.reuseAddress = true
                    s.broadcast = true
                    s.soTimeout = 500
                    s.receiveBufferSize = 256 * 1024
                    s.bind(InetSocketAddress(port))
                    val joinError = joinGroups(s)
                    onError(joinError)
                    val packet = DatagramPacket(buf, buf.size)
                    while (running) {
                        try {
                            packet.setLength(buf.size)
                            s.receive(packet)
                            onPacket(buf, packet.length, packet.address?.hostAddress ?: "?")
                        } catch (_: SocketTimeoutException) {
                            // even kijken of we moeten stoppen
                        }
                    }
                }
            } catch (e: Exception) {
                if (!running) break
                onError(ReceiverError.CannotListen(port, e.message ?: e.javaClass.simpleName))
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

    /** Meldt zich aan bij de groepen, op de wifi-kaart als die er is. Geeft een fout terug of null. */
    private fun joinGroups(s: MulticastSocket): ReceiverError? {
        if (multicastGroups.isEmpty()) return null
        val nif = multicastInterface()
        var failed = 0
        for (g in multicastGroups) {
            try {
                val addr = InetSocketAddress(InetAddress.getByName(g), 0)
                if (nif != null) s.joinGroup(addr, nif) else s.joinGroup(addr, null)
            } catch (_: Exception) {
                failed++
            }
        }
        return if (failed == multicastGroups.size) {
            ReceiverError.NoMulticast(port)
        } else {
            null
        }
    }

    private fun multicastInterface(): NetworkInterface? = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && it.supportsMulticast() }
            .filter { n -> n.inetAddresses.toList().any { it is Inet4Address } }
            .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
            .firstOrNull()
    } catch (_: Exception) {
        null
    }
}
