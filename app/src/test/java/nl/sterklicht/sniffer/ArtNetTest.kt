package nl.sterklicht.sniffer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

class ArtNetTest {

    /** Zelfde opbouw als build_artdmx in sterklicht/crates/output/src/artnet.rs. */
    private fun sterklichtPacket(portAddress: Int, seq: Int, data: ByteArray = ByteArray(512)): ByteArray {
        val p = ByteArray(18 + 512)
        "Art-Net".toByteArray().copyInto(p)
        p[8] = 0x00; p[9] = 0x50 // OpDmx little-endian
        p[10] = 0; p[11] = 14 // protocol 14
        p[12] = seq.toByte()
        p[13] = 0
        p[14] = (portAddress and 0xff).toByte()
        p[15] = ((portAddress shr 8) and 0x7f).toByte()
        p[16] = 0x02; p[17] = 0x00 // 512, big-endian
        data.copyInto(p, 18)
        return p
    }

    @Test
    fun leestPakketVanSterklicht() {
        val data = ByteArray(512).also { it[0] = 255.toByte(); it[511] = 7 }
        val p = ArtNet.parse(sterklichtPacket(0x0123, 42, data), 530) as ArtNet.Dmx
        assertEquals(42, p.sequence)
        assertEquals(0x0123, p.portAddress)
        assertEquals(14, p.protocol)
        assertEquals(512, p.data.size)
        assertEquals(255, p.data[0].toInt() and 0xff)
        assertEquals(7, p.data[511].toInt())
        assertEquals("1:2:3", ArtNet.portAddressText(0x0123))
        assertEquals(1, ArtNet.sterklichtUniverse(0))
    }

    @Test
    fun weigertGeenArtNet() {
        assertNull(ArtNet.parse(ByteArray(530), 530))
        assertNull(ArtNet.parse("Art-Net".toByteArray(), 7))
    }

    @Test
    fun kortPakketKnipt() {
        val p = sterklichtPacket(0, 1)
        val d = ArtNet.parse(p, 18 + 24) as ArtNet.Dmx // afgekapt pakket
        assertEquals(24, d.data.size)
    }

    @Test
    fun anderOpcode() {
        val p = sterklichtPacket(0, 1)
        p[8] = 0x00; p[9] = 0x20
        val o = ArtNet.parse(p, 14) as ArtNet.Other
        assertEquals("ArtPoll", ArtNet.opName(o.opCode))
    }

    @Test
    fun teltGemistEnVerkeerdeVolgorde() {
        val m = Monitor()
        var t = 1000L
        fun send(seq: Int, v: Int = 0) {
            val d = ByteArray(512).also { it[0] = v.toByte() }
            val p = sterklichtPacket(0, seq, d)
            m.receive(p, p.size, "192.168.1.40", t)
            t += 23
        }
        for (s in 1..10) send(s)
        assertEquals(0L, m.summary(t).missed)
        send(13) // 11 en 12 gemist
        assertEquals(2L, m.summary(t).missed)
        send(12, v = 99) // te laat: tellen en negeren
        assertEquals(1L, m.summary(t).outOfOrder)
        assertEquals(0, m.snapshot(0, t)!!.values[0].toInt())
        // Rondgang 255 -> 1 is geen fout
        val m2 = Monitor()
        for (s in listOf(254, 255, 1, 2)) {
            val p = sterklichtPacket(1, s)
            m2.receive(p, p.size, "x", t); t += 23
        }
        assertEquals(0L, m2.summary(t).missed)
        assertEquals(0L, m2.summary(t).outOfOrder)
        assertEquals(listOf(1), m2.summary(t).universes)
    }

    @Test
    fun herstartNaStilteIsGeenFout() {
        val m = Monitor()
        val a = sterklichtPacket(0, 100)
        m.receive(a, a.size, "x", 0)
        val b = sterklichtPacket(0, 1)
        m.receive(b, b.size, "x", 5000)
        assertEquals(0L, m.summary(5000).missed + m.summary(5000).outOfOrder)
    }

    @Test
    fun ziet2Bronnen() {
        val m = Monitor()
        val p = sterklichtPacket(0, 0)
        m.receive(p, p.size, "10.0.0.1", 0)
        m.receive(p, p.size, "10.0.0.2", 10)
        assertEquals("10.0.0.1", m.snapshot(0, 20)!!.otherSource)
        assertNull(m.snapshot(0, 10_000)!!.otherSource)
    }

    @Test
    fun pakketPerSeconde() {
        val m = Monitor()
        val p = sterklichtPacket(0, 0)
        for (i in 0 until 88) m.receive(p, p.size, "x", i * 1000L / 44)
        val ps = m.snapshot(0, 2000)!!.perSecond
        assertTrue("was $ps", ps in 43..45)
    }

    @Test
    fun ontvangtEchtOverUdp() {
        val m = Monitor()
        val port = DatagramSocket(0).use { it.localPort }
        val r = Receiver(m, port, clock = { System.currentTimeMillis() }) { if (it != null) throw AssertionError(it) }
        r.start()
        Thread.sleep(300)
        val data = ByteArray(512).also { it[9] = 128.toByte() }
        val p = sterklichtPacket(2, 1, data) // Sterklicht-universe 3
        DatagramSocket().use { it.send(DatagramPacket(p, p.size, InetAddress.getLoopbackAddress(), port)) }
        var u: Monitor.UniverseInfo? = null
        for (i in 0 until 40) {
            u = m.snapshot(2, System.currentTimeMillis())
            if (u != null) break
            Thread.sleep(50)
        }
        r.stop()
        assertEquals(128, u!!.values[9].toInt() and 0xff)
        assertEquals(3, ArtNet.sterklichtUniverse(u.portAddress))
    }
}
