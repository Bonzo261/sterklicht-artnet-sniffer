package nl.sterklicht.sniffer

import nl.sterklicht.sniffer.Monitor.Key
import nl.sterklicht.sniffer.Monitor.Proto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** Pakketten precies zoals Sterklicht ze bouwt (crates/output/src/artnet.rs en sacn.rs). */
object Sterklicht {
    fun artDmx(portAddress: Int, seq: Int, data: ByteArray = ByteArray(512)): ByteArray {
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

    fun sacn(universe: Int, seq: Int, data: ByteArray = ByteArray(512), options: Int = 0, priority: Int = 100): ByteArray {
        val len = 126 + 512
        val p = ByteArray(len)
        fun be16(i: Int, v: Int) { p[i] = (v shr 8).toByte(); p[i + 1] = v.toByte() }
        fun be32(i: Int, v: Int) { be16(i, v shr 16); be16(i + 2, v and 0xffff) }
        be16(0, 0x0010)
        "ASC-E1.17".toByteArray().copyInto(p, 4)
        be16(16, 0x7000 or (len - 16))
        be32(18, 4)
        ByteArray(16) { 7 }.copyInto(p, 22)
        be16(38, 0x7000 or (len - 38))
        be32(40, 2)
        "Sterklicht".toByteArray().copyInto(p, 44)
        p[108] = priority.toByte()
        p[111] = seq.toByte()
        p[112] = options.toByte()
        be16(113, universe)
        be16(115, 0x7000 or (len - 115))
        p[117] = 0x02
        p[118] = 0xa1.toByte()
        be16(121, 1)
        be16(123, 513)
        p[125] = 0
        data.copyInto(p, 126)
        return p
    }
}

class ArtNetTest {
    private val a1 = Key(Proto.ARTNET, 1)

    @Test
    fun leestArtDmxVanSterklicht() {
        val data = ByteArray(512).also { it[0] = 255.toByte(); it[511] = 7 }
        val p = ArtNet.parse(Sterklicht.artDmx(0x0123, 42, data), 530) as ArtNet.Dmx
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
        val d = ArtNet.parse(Sterklicht.artDmx(0, 1), 18 + 24) as ArtNet.Dmx
        assertEquals(24, d.data.size)
    }

    @Test
    fun anderOpcode() {
        val p = Sterklicht.artDmx(0, 1)
        p[8] = 0x00; p[9] = 0x20
        val o = ArtNet.parse(p, 14) as ArtNet.Other
        assertEquals("ArtPoll", ArtNet.opName(o.opCode))
    }

    @Test
    fun teltGemistEnVerkeerdeVolgorde() {
        val m = Monitor()
        var t = 1000L
        fun send(seq: Int, v: Int = 0) {
            val p = Sterklicht.artDmx(0, seq, ByteArray(512).also { it[0] = v.toByte() })
            m.receiveArtNet(p, p.size, "192.168.1.40", t)
            t += 23
        }
        for (s in 1..10) send(s)
        assertEquals(0L, m.summary(t).missed)
        send(13) // 11 en 12 gemist
        assertEquals(2L, m.summary(t).missed)
        send(12, v = 99) // te laat: tellen en negeren
        assertEquals(1L, m.summary(t).outOfOrder)
        assertEquals(0, m.snapshot(a1, t)!!.values[0].toInt())
        // Rondgang 255 -> 1 is geen fout
        val m2 = Monitor()
        for (s in listOf(254, 255, 1, 2)) {
            val p = Sterklicht.artDmx(1, s)
            m2.receiveArtNet(p, p.size, "x", t); t += 23
        }
        assertEquals(0L, m2.summary(t).missed + m2.summary(t).outOfOrder)
        assertEquals(listOf(Key(Proto.ARTNET, 2)), m2.summary(t).streams)
    }

    @Test
    fun herstartNaStilteIsGeenFout() {
        val m = Monitor()
        val a = Sterklicht.artDmx(0, 100)
        m.receiveArtNet(a, a.size, "x", 0)
        val b = Sterklicht.artDmx(0, 1)
        m.receiveArtNet(b, b.size, "x", 5000)
        assertEquals(0L, m.summary(5000).missed + m.summary(5000).outOfOrder)
    }

    @Test
    fun ziet2Bronnen() {
        val m = Monitor()
        val p = Sterklicht.artDmx(0, 0)
        m.receiveArtNet(p, p.size, "10.0.0.1", 0)
        m.receiveArtNet(p, p.size, "10.0.0.2", 10)
        assertEquals("10.0.0.1", m.snapshot(a1, 20)!!.otherSource)
        assertNull(m.snapshot(a1, 10_000)!!.otherSource)
    }

    @Test
    fun pakketPerSeconde() {
        val m = Monitor()
        val p = Sterklicht.artDmx(0, 0)
        for (i in 0 until 88) m.receiveArtNet(p, p.size, "x", i * 1000L / 44)
        val ps = m.snapshot(a1, 2000)!!.perSecond
        assertTrue("was $ps", ps in 43..45)
    }

    // ---------------------------------------------------------------- sACN

    @Test
    fun leestSacnVanSterklicht() {
        val data = ByteArray(512).also { it[0] = 255.toByte(); it[511] = 9 }
        val p = Sacn.parse(Sterklicht.sacn(2, 9, data), 638) as Sacn.Data
        assertEquals(2, p.universe)
        assertEquals(9, p.sequence)
        assertEquals(100, p.priority)
        assertEquals("Sterklicht", p.sourceName)
        assertEquals(0, p.startCode)
        assertEquals(512, p.data.size)
        assertEquals(255, p.data[0].toInt() and 0xff)
        assertEquals(9, p.data[511].toInt())
        assertFalse(p.terminated)
        assertEquals("239.255.0.1", Sacn.multicastAddress(1))
        assertEquals("239.255.1.0", Sacn.multicastAddress(256))
    }

    @Test
    fun weigertGeenSacn() {
        assertNull(Sacn.parse(ByteArray(638), 638))
        assertNull(Sacn.parse(Sterklicht.artDmx(0, 1), 530))
    }

    @Test
    fun sacnVolgnummers() {
        val m = Monitor()
        var t = 0L
        fun send(seq: Int, v: Int = 0) {
            val p = Sterklicht.sacn(1, seq, ByteArray(512).also { it[0] = v.toByte() })
            m.receiveSacn(p, p.size, "192.168.1.40", t); t += 23
        }
        val k = Key(Proto.SACN, 1)
        // Sterklicht loopt via 255 naar 0: dat is geen fout
        for (s in listOf(253, 254, 255, 0, 1, 2)) send(s)
        assertEquals(0L, m.snapshot(k, t)!!.missed + m.snapshot(k, t)!!.outOfOrder)
        send(5) // 3 en 4 gemist
        assertEquals(2L, m.snapshot(k, t)!!.missed)
        send(3, v = 50) // te laat
        assertEquals(1L, m.snapshot(k, t)!!.outOfOrder)
        assertEquals(0, m.snapshot(k, t)!!.values[0].toInt())
        send(6, v = 60)
        assertEquals(60, m.snapshot(k, t)!!.values[0].toInt())
    }

    @Test
    fun sacnStreamBeeindigd() {
        val m = Monitor()
        val p = Sterklicht.sacn(1, 1, ByteArray(512).also { it[0] = 10 })
        m.receiveSacn(p, p.size, "x", 0)
        val end = Sterklicht.sacn(1, 2, options = Sacn.OPTION_TERMINATED)
        m.receiveSacn(end, end.size, "x", 23)
        val s = m.snapshot(Key(Proto.SACN, 1), 30)!!
        assertTrue(s.terminated)
        assertEquals("waarden blijven staan", 10, s.values[0].toInt())
    }

    @Test
    fun beideProtocollenNaastElkaar() {
        val m = Monitor()
        val a = Sterklicht.artDmx(0, 1)
        val s = Sterklicht.sacn(1, 1)
        m.receiveArtNet(a, a.size, "10.0.0.5", 0)
        m.receiveSacn(s, s.size, "10.0.0.5", 1)
        val sum = m.summary(10)
        assertEquals(listOf(Key(Proto.ARTNET, 1), Key(Proto.SACN, 1)), sum.streams)
        assertEquals(setOf(Proto.ARTNET, Proto.SACN), sum.lastByProto.keys)
        assertEquals("sACN 1", sum.streams[1].label)
    }

    // ---------------------------------------------------------------- echte UDP

    private fun receiveOverUdp(packet: ByteArray, sacn: Boolean): Monitor {
        val m = Monitor()
        val port = DatagramSocket(0).use { it.localPort }
        val r = Receiver(
            port = port,
            multicastGroups = if (sacn) listOf(Sacn.multicastAddress(1)) else emptyList(),
            onPacket = { b, n, from ->
                if (sacn) m.receiveSacn(b, n, from, System.currentTimeMillis())
                else m.receiveArtNet(b, n, from, System.currentTimeMillis())
            },
            onError = { },
        )
        r.start()
        Thread.sleep(300)
        DatagramSocket().use { it.send(DatagramPacket(packet, packet.size, InetAddress.getLoopbackAddress(), port)) }
        for (i in 0 until 40) {
            if (m.summary(System.currentTimeMillis()).totalDmx > 0) break
            Thread.sleep(50)
        }
        r.stop()
        return m
    }

    @Test
    fun ontvangtArtNetOverUdp() {
        val p = Sterklicht.artDmx(2, 1, ByteArray(512).also { it[9] = 128.toByte() }) // universe 3
        val m = receiveOverUdp(p, sacn = false)
        val u = m.snapshot(Key(Proto.ARTNET, 3), System.currentTimeMillis())!!
        assertEquals(128, u.values[9].toInt() and 0xff)
    }

    @Test
    fun ontvangtSacnOverUdp() {
        val p = Sterklicht.sacn(1, 1, ByteArray(512).also { it[3] = 77 })
        val m = receiveOverUdp(p, sacn = true)
        val u = m.snapshot(Key(Proto.SACN, 1), System.currentTimeMillis())!!
        assertEquals(77, u.values[3].toInt())
    }
}
