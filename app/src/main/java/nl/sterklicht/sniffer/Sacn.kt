package nl.sterklicht.sniffer

/**
 * sACN (ANSI E1.31) lezen. Sterklicht-universe 1 is sACN-universe 1, via
 * multicast op 239.255.0.1 of rechtstreeks (unicast) naar een node.
 */
object Sacn {
    const val PORT = 5568
    const val OPTION_PREVIEW = 0x80
    const val OPTION_TERMINATED = 0x40
    private const val VECTOR_ROOT_DATA = 4
    private const val VECTOR_FRAMING_DATA = 2
    private const val HEADER_LEN = 126

    private val ACN_ID = byteArrayOf(
        0x41, 0x53, 0x43, 0x2d, 0x45, 0x31, 0x2e, 0x31, 0x37, 0x00, 0x00, 0x00, // "ASC-E1.17\0\0\0"
    )

    sealed class Packet
    class Data(
        val universe: Int,
        val sequence: Int,
        val priority: Int,
        val options: Int,
        val sourceName: String,
        val startCode: Int,
        val data: ByteArray,
    ) : Packet() {
        val terminated get() = options and OPTION_TERMINATED != 0
        val preview get() = options and OPTION_PREVIEW != 0
    }
    /** Ander E1.31-pakket, bijvoorbeeld universe discovery of sync. */
    class Other(val vector: Int) : Packet()

    /** Geeft null terug als het geen (geldig) E1.31 is. */
    fun parse(buf: ByteArray, len: Int): Packet? {
        if (len < 22 || buf.size < len) return null
        if (u16(buf, 0) != 0x0010) return null
        for (i in ACN_ID.indices) if (buf[4 + i] != ACN_ID[i]) return null
        val rootVector = u32(buf, 18)
        if (rootVector != VECTOR_ROOT_DATA) return Other(rootVector)
        if (len < HEADER_LEN) return null
        val framingVector = u32(buf, 40)
        if (framingVector != VECTOR_FRAMING_DATA) return Other(framingVector)
        if (buf[117].toInt() != 0x02) return null // VECTOR_DMP_SET_PROPERTY
        val nameEnd = (44 until 108).firstOrNull { buf[it].toInt() == 0 } ?: 108
        val name = String(buf, 44, nameEnd - 44, Charsets.UTF_8)
        val count = u16(buf, 123) // startcode + kanalen
        val n = minOf(count - 1, len - HEADER_LEN, ArtNet.CHANNELS).coerceAtLeast(0)
        return Data(
            universe = u16(buf, 113),
            sequence = u8(buf, 111),
            priority = u8(buf, 108),
            options = u8(buf, 112),
            sourceName = name,
            startCode = u8(buf, 125),
            data = buf.copyOfRange(HEADER_LEN, HEADER_LEN + n),
        )
    }

    /** Multicast-adres van een universe: 239.255.hoog.laag. */
    fun multicastAddress(universe: Int) = "239.255.${(universe shr 8) and 0xff}.${universe and 0xff}"

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xff
    private fun u16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)
    private fun u32(b: ByteArray, i: Int) = (u16(b, i) shl 16) or u16(b, i + 2)
}
