package nl.sterklicht.sniffer

/**
 * Houdt bij wat er binnenkomt, per universe. Thread-veilig: de ontvanger schrijft,
 * het scherm leest met [snapshot] en [summary].
 */
class Monitor {

    /** Stand van één universe. Alleen gebruiken binnen de lock van [Monitor]. */
    private class Universe(val portAddress: Int) {
        val values = ByteArray(ArtNet.CHANNELS)
        val changedAt = LongArray(ArtNet.CHANNELS)
        var length = 0
        var packets = 0L
        var missed = 0L
        var outOfOrder = 0L
        var lastSeq = -1
        var lastSeen = 0L
        var protocol = 0
        var source = ""
        var otherSource: String? = null
        var otherSourceAt = 0L
        val arrivals = ArrayDeque<Long>()
    }

    class UniverseInfo(
        val portAddress: Int,
        val values: ByteArray,
        val changedAt: LongArray,
        val length: Int,
        val packets: Long,
        val missed: Long,
        val outOfOrder: Long,
        val perSecond: Int,
        val lastSeen: Long,
        val protocol: Int,
        val source: String,
        /** Een tweede bron die de afgelopen seconden naar dezelfde universe stuurde. */
        val otherSource: String?,
    )

    class Summary(
        /** Port-Addresses die ooit iets ontvingen, oplopend. */
        val universes: List<Int>,
        val lastDmx: Long,
        val totalDmx: Long,
        val perSecond: Int,
        val missed: Long,
        val outOfOrder: Long,
        val sources: List<String>,
        val otherPackets: Map<String, Long>,
        val ignored: Long,
    )

    private val lock = Any()
    private val universes = sortedMapOf<Int, Universe>()
    private val other = linkedMapOf<String, Long>()
    private var ignored = 0L

    /** Verwerkt één UDP-pakket. [now] in milliseconden (monotone klok). */
    fun receive(buf: ByteArray, len: Int, source: String, now: Long) {
        val p = ArtNet.parse(buf, len)
        synchronized(lock) {
            when (p) {
                null -> ignored++
                is ArtNet.Other -> {
                    val k = ArtNet.opName(p.opCode)
                    other[k] = (other[k] ?: 0L) + 1
                }
                is ArtNet.Dmx -> accept(p, source, now)
            }
        }
    }

    private fun accept(p: ArtNet.Dmx, source: String, now: Long) {
        val u = universes.getOrPut(p.portAddress) { Universe(p.portAddress) }
        // Lange stilte (Sterklicht herstart): volgnummer opnieuw laten beginnen.
        if (now - u.lastSeen > RESYNC_MS) u.lastSeq = -1
        u.packets++
        u.lastSeen = now
        u.arrivals.addLast(now)
        prune(u, now)
        if (u.source.isNotEmpty() && source != u.source) {
            u.otherSource = u.source
            u.otherSourceAt = now
        }
        u.source = source
        u.protocol = p.protocol
        if (!sequenceOk(u, p.sequence)) return // te laat binnen: negeren, zoals een node doet
        for (i in p.data.indices) {
            if (u.values[i] != p.data[i]) {
                u.values[i] = p.data[i]
                u.changedAt[i] = now
            }
        }
        u.length = p.data.size
    }

    /**
     * Controleert het volgnummer (1..255, 0 = uit). Telt gemiste pakketten en
     * pakketten die in de verkeerde volgorde binnenkomen. False = pakket negeren.
     */
    private fun sequenceOk(u: Universe, seq: Int): Boolean {
        if (seq == 0) {
            u.lastSeq = -1
            return true
        }
        val last = u.lastSeq
        if (last > 0) {
            val expected = last % 255 + 1
            if (seq != expected) {
                val ahead = Math.floorMod(seq - expected, 255) // 1..254
                if (ahead <= 127) {
                    u.missed += ahead
                } else {
                    u.outOfOrder++
                    return false
                }
            }
        }
        u.lastSeq = seq
        return true
    }

    private fun prune(u: Universe, now: Long) {
        while (u.arrivals.isNotEmpty() && now - u.arrivals.first() > 1000) u.arrivals.removeFirst()
    }

    fun snapshot(portAddress: Int, now: Long): UniverseInfo? = synchronized(lock) {
        val u = universes[portAddress] ?: return null
        prune(u, now)
        UniverseInfo(
            portAddress = u.portAddress,
            values = u.values.copyOf(),
            changedAt = u.changedAt.copyOf(),
            length = u.length,
            packets = u.packets,
            missed = u.missed,
            outOfOrder = u.outOfOrder,
            perSecond = u.arrivals.size,
            lastSeen = u.lastSeen,
            protocol = u.protocol,
            source = u.source,
            otherSource = u.otherSource.takeIf { now - u.otherSourceAt < TWO_SOURCES_MS },
        )
    }

    fun summary(now: Long): Summary = synchronized(lock) {
        universes.values.forEach { prune(it, now) }
        Summary(
            universes = universes.keys.toList(),
            lastDmx = universes.values.maxOfOrNull { it.lastSeen } ?: 0L,
            totalDmx = universes.values.sumOf { it.packets },
            perSecond = universes.values.sumOf { it.arrivals.size },
            missed = universes.values.sumOf { it.missed },
            outOfOrder = universes.values.sumOf { it.outOfOrder },
            sources = universes.values.map { it.source }.filter { it.isNotEmpty() }.distinct(),
            otherPackets = LinkedHashMap(other),
            ignored = ignored,
        )
    }

    /** Tellers op nul; de laatste kanaalwaarden blijven staan. */
    fun resetCounters() = synchronized(lock) {
        for (u in universes.values) {
            u.packets = 0
            u.missed = 0
            u.outOfOrder = 0
            u.otherSource = null
        }
        other.clear()
        ignored = 0
    }

    /** Alles vergeten, ook welke universes er waren. */
    fun clear() = synchronized(lock) {
        universes.clear()
        other.clear()
        ignored = 0
    }

    companion object {
        const val RESYNC_MS = 2000L
        const val TWO_SOURCES_MS = 3000L
    }
}
