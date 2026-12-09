package nl.sterklicht.sniffer

/**
 * Art-Net 4 lezen: alleen wat nodig is om te controleren wat Sterklicht uitstuurt.
 *
 * Nummering zoals in Sterklicht: Sterklicht-universe 1 = Art-Net Port-Address 0
 * (net 0, subnet 0, universe 0), universe 2 = Port-Address 1, enzovoort.
 */
object ArtNet {
    const val PORT = 6454
    const val OP_POLL = 0x2000
    const val OP_POLL_REPLY = 0x2100
    const val OP_DMX = 0x5000
    const val OP_SYNC = 0x5200
    const val CHANNELS = 512

    private val ID = byteArrayOf(
        'A'.code.toByte(), 'r'.code.toByte(), 't'.code.toByte(), '-'.code.toByte(),
        'N'.code.toByte(), 'e'.code.toByte(), 't'.code.toByte(), 0,
    )

    sealed class Packet
    /** Een ArtDmx-pakket. [data] is zo lang als het pakket aangeeft (max. 512). */
    class Dmx(
        val sequence: Int,
        val physical: Int,
        val portAddress: Int,
        val protocol: Int,
        val declaredLength: Int,
        val data: ByteArray,
    ) : Packet()
    /** Ander Art-Net-pakket (ArtPoll, ArtSync, …). */
    class Other(val opCode: Int) : Packet()

    /** Geeft null terug als het geen (geldig) Art-Net is. */
    fun parse(buf: ByteArray, len: Int): Packet? {
        if (len < 10 || buf.size < len) return null
        for (i in 0 until 8) if (buf[i] != ID[i]) return null
        val op = u8(buf, 8) or (u8(buf, 9) shl 8) // little-endian
        if (op != OP_DMX) return Other(op)
        if (len < 18) return null
        val protocol = (u8(buf, 10) shl 8) or u8(buf, 11) // big-endian
        val sequence = u8(buf, 12)
        val physical = u8(buf, 13)
        val portAddress = u8(buf, 14) or ((u8(buf, 15) and 0x7f) shl 8) // SubUni + Net
        val declared = (u8(buf, 16) shl 8) or u8(buf, 17) // big-endian
        val n = minOf(declared, len - 18, CHANNELS)
        return Dmx(sequence, physical, portAddress, protocol, declared, buf.copyOfRange(18, 18 + n))
    }

    /** Sterklicht-universe (vanaf 1) bij een Port-Address. */
    fun sterklichtUniverse(portAddress: Int) = portAddress + 1

    /** "net:subnet:universe", zoals veel nodes het tonen. */
    fun portAddressText(portAddress: Int) =
        "${(portAddress shr 8) and 0x7f}:${(portAddress shr 4) and 0x0f}:${portAddress and 0x0f}"

    fun opName(op: Int) = when (op) {
        OP_POLL -> "ArtPoll"
        OP_POLL_REPLY -> "ArtPollReply"
        OP_DMX -> "ArtDmx"
        OP_SYNC -> "ArtSync"
        else -> "0x%04X".format(op)
    }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xff
}
