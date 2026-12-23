package nl.sterklicht.sniffer

/**
 * Houdt bij wat er binnenkomt, per protocol en universe. Universes zijn genummerd
 * zoals in Sterklicht (vanaf 1). Thread-veilig: de ontvangers schrijven, het scherm
 * leest met [snapshot] en [summary].
 */
class Monitor {

    enum class Proto(val label: String) { ARTNET("Art-Net"), SACN("sACN") }

    /** Eén stroom: een universe via één protocol. */
    data class Key(val proto: Proto, val universe: Int) : Comparable<Key> {
        override fun compareTo(other: Key) =
            compareValuesBy(this, other, { it.universe }, { it.proto.ordinal })
        val label get() = "${proto.label} $universe"
    }

    /** Soort pakket zonder kanaalwaarden; [code] is de opcode, vector of startcode. */
    data class OtherPacket(val kind: Kind, val code: Int) {
        enum class Kind { ARTNET, SACN_VECTOR, SACN_START_CODE }
    }

    private class Stream {
        val values = ByteArray(ArtNet.CHANNELS)
        val changedAt = LongArray(ArtNet.CHANNELS)
        var length = 0
        var packets = 0L
        var missed = 0L
        var outOfOrder = 0L
        var lastSeq = -1
        var lastSeen = 0L
        var source = ""
        var otherSource: String? = null
        var otherSourceAt = 0L
        val arrivals = ArrayDeque<Long>()
        // Art-Net
        var protocolVersion = 0
        // sACN
        var sourceName = ""
        var priority = 0
        var terminated = false
        var preview = false
    }

    class StreamInfo(
        val key: Key,
        val values: ByteArray,
        val changedAt: LongArray,
        val length: Int,
        val packets: Long,
        val missed: Long,
        val outOfOrder: Long,
        val perSecond: Int,
        val lastSeen: Long,
        val source: String,
        /** Een tweede bron die de afgelopen seconden naar dezelfde universe stuurde. */
        val otherSource: String?,
        val protocolVersion: Int,
        val sourceName: String,
        val priority: Int,
        val terminated: Boolean,
        val preview: Boolean,
    )

    class Summary(
        /** Alle stromen die ooit iets ontvingen, op universe en dan protocol. */
        val streams: List<Key>,
        val lastDmx: Long,
        val totalDmx: Long,
        val perSecond: Int,
        val missed: Long,
        val outOfOrder: Long,
        /** Per protocol: laatste pakket en afzenders. */
        val lastByProto: Map<Proto, Long>,
        val sourcesByProto: Map<Proto, List<String>>,
        val otherPackets: Map<OtherPacket, Long>,
        val ignored: Long,
    )

    private val lock = Any()
    private val streams = sortedMapOf<Key, Stream>()
    private val other = linkedMapOf<OtherPacket, Long>()
    private var ignored = 0L

    /** Een UDP-pakket van poort 6454. [now] in milliseconden (monotone klok). */
    fun receiveArtNet(buf: ByteArray, len: Int, source: String, now: Long) {
        val p = ArtNet.parse(buf, len)
        synchronized(lock) {
            when (p) {
                null -> ignored++
                is ArtNet.Other -> count(OtherPacket.Kind.ARTNET, p.opCode)
                is ArtNet.Dmx -> {
                    val s = stream(Key(Proto.ARTNET, ArtNet.sterklichtUniverse(p.portAddress)), source, now)
                    s.protocolVersion = p.protocol
                    if (artNetSequenceOk(s, p.sequence)) apply(s, p.data, now)
                }
            }
        }
    }

    /** Een UDP-pakket van poort 5568. */
    fun receiveSacn(buf: ByteArray, len: Int, source: String, now: Long) {
        val p = Sacn.parse(buf, len)
        synchronized(lock) {
            when (p) {
                null -> ignored++
                is Sacn.Other -> count(OtherPacket.Kind.SACN_VECTOR, p.vector)
                is Sacn.Data -> {
                    if (p.startCode != 0) {
                        count(OtherPacket.Kind.SACN_START_CODE, p.startCode)
                        return
                    }
                    val s = stream(Key(Proto.SACN, p.universe), source, now)
                    s.sourceName = p.sourceName
                    s.priority = p.priority
                    s.preview = p.preview
                    s.terminated = p.terminated
                    if (sacnSequenceOk(s, p.sequence) && !p.terminated) apply(s, p.data, now)
                }
            }
        }
    }

    private fun count(kind: OtherPacket.Kind, code: Int) {
        val what = OtherPacket(kind, code)
        other[what] = (other[what] ?: 0L) + 1
    }

    private fun stream(key: Key, source: String, now: Long): Stream {
        val s = streams.getOrPut(key) { Stream() }
        // Lange stilte (Sterklicht herstart): volgnummer opnieuw laten beginnen.
        if (now - s.lastSeen > RESYNC_MS) s.lastSeq = -1
        s.packets++
        s.lastSeen = now
        s.arrivals.addLast(now)
        prune(s, now)
        if (s.source.isNotEmpty() && source != s.source) {
            s.otherSource = s.source
            s.otherSourceAt = now
        }
        s.source = source
        return s
    }

    private fun apply(s: Stream, data: ByteArray, now: Long) {
        for (i in data.indices) {
            if (s.values[i] != data[i]) {
                s.values[i] = data[i]
                s.changedAt[i] = now
            }
        }
        s.length = data.size
    }

    /** Art-Net: volgnummer 1..255, 0 = uit. False = te laat binnen, negeren. */
    private fun artNetSequenceOk(s: Stream, seq: Int): Boolean {
        if (seq == 0) {
            s.lastSeq = -1
            return true
        }
        val last = s.lastSeq
        if (last > 0) {
            val expected = last % 255 + 1
            if (seq != expected) {
                val ahead = Math.floorMod(seq - expected, 255) // 1..254
                if (ahead <= 127) {
                    s.missed += ahead
                } else {
                    s.outOfOrder++
                    return false
                }
            }
        }
        s.lastSeq = seq
        return true
    }

    /**
     * sACN: volgnummer 0..255 dat rondloopt. Volgens E1.31 is een pakket te laat
     * als het verschil met het vorige tussen -20 en 0 ligt; dat wordt genegeerd.
     */
    private fun sacnSequenceOk(s: Stream, seq: Int): Boolean {
        val last = s.lastSeq
        if (last >= 0) {
            val diff = (seq - last).toByte().toInt() // -128..127
            if (diff in -19..0) {
                s.outOfOrder++
                return false
            }
            if (diff > 1) s.missed += diff - 1
        }
        s.lastSeq = seq
        return true
    }

    private fun prune(s: Stream, now: Long) {
        while (s.arrivals.isNotEmpty() && now - s.arrivals.first() > 1000) s.arrivals.removeFirst()
    }

    fun snapshot(key: Key, now: Long): StreamInfo? = synchronized(lock) {
        val s = streams[key] ?: return null
        prune(s, now)
        StreamInfo(
            key = key,
            values = s.values.copyOf(),
            changedAt = s.changedAt.copyOf(),
            length = s.length,
            packets = s.packets,
            missed = s.missed,
            outOfOrder = s.outOfOrder,
            perSecond = s.arrivals.size,
            lastSeen = s.lastSeen,
            source = s.source,
            otherSource = s.otherSource.takeIf { now - s.otherSourceAt < TWO_SOURCES_MS },
            protocolVersion = s.protocolVersion,
            sourceName = s.sourceName,
            priority = s.priority,
            terminated = s.terminated,
            preview = s.preview,
        )
    }

    fun summary(now: Long): Summary = synchronized(lock) {
        streams.values.forEach { prune(it, now) }
        val last = mutableMapOf<Proto, Long>()
        val sources = mutableMapOf<Proto, MutableList<String>>()
        for ((k, s) in streams) {
            last[k.proto] = maxOf(last[k.proto] ?: 0L, s.lastSeen)
            val l = sources.getOrPut(k.proto) { mutableListOf() }
            if (s.source.isNotEmpty() && s.source !in l) l += s.source
        }
        Summary(
            streams = streams.keys.toList(),
            lastDmx = streams.values.maxOfOrNull { it.lastSeen } ?: 0L,
            totalDmx = streams.values.sumOf { it.packets },
            perSecond = streams.values.sumOf { it.arrivals.size },
            missed = streams.values.sumOf { it.missed },
            outOfOrder = streams.values.sumOf { it.outOfOrder },
            lastByProto = last,
            sourcesByProto = sources,
            otherPackets = LinkedHashMap(other),
            ignored = ignored,
        )
    }

    /** Tellers op nul; de laatste kanaalwaarden blijven staan. */
    fun resetCounters() = synchronized(lock) {
        for (s in streams.values) {
            s.packets = 0
            s.missed = 0
            s.outOfOrder = 0
            s.otherSource = null
        }
        other.clear()
        ignored = 0
    }

    companion object {
        const val RESYNC_MS = 2000L
        const val TWO_SOURCES_MS = 3000L
    }
}
