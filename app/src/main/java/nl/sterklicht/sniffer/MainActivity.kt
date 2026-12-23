package nl.sterklicht.sniffer

import android.app.Activity
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale

class MainActivity : Activity() {

    private val monitor = Monitor()
    private var receivers = listOf<Receiver>()
    @Volatile private var artNetError: ReceiverError? = null
    @Volatile private var sacnError: ReceiverError? = null

    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private val handler = Handler(Looper.getMainLooper())
    private var shown: Monitor.Key? = null
    private var universeButtons = listOf<Monitor.Key>()
    private var frozen = false
    private var percent = true
    private var lastIpCheck = 0L

    private lateinit var dot: View
    private lateinit var topStatus: TextView
    private lateinit var big: TextView
    private lateinit var sub: TextView
    private lateinit var statRate: TextView
    private lateinit var statTotal: TextView
    private lateinit var statMissed: TextView
    private lateinit var warn: TextView
    private lateinit var universes: LinearLayout
    private lateinit var uniInfo: TextView
    private lateinit var grid: ChannelGridView
    private lateinit var chanDetail: TextView
    private lateinit var unitPct: Button
    private lateinit var unitDmx: Button
    private lateinit var freeze: Button
    private lateinit var myIp: TextView
    private lateinit var others: TextView

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 50) // 20× per seconde
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        edgeToEdge()

        dot = findViewById(R.id.dot)
        topStatus = findViewById(R.id.topStatus)
        big = findViewById(R.id.big)
        sub = findViewById(R.id.sub)
        statRate = findViewById(R.id.statRate)
        statTotal = findViewById(R.id.statTotal)
        statMissed = findViewById(R.id.statMissed)
        warn = findViewById(R.id.warn)
        universes = findViewById(R.id.universes)
        uniInfo = findViewById(R.id.uniInfo)
        grid = findViewById(R.id.grid)
        chanDetail = findViewById(R.id.chanDetail)
        unitPct = findViewById(R.id.unitPct)
        unitDmx = findViewById(R.id.unitDmx)
        freeze = findViewById(R.id.freeze)
        myIp = findViewById(R.id.myIp)
        others = findViewById(R.id.others)

        val prefs = getPreferences(Context.MODE_PRIVATE)
        percent = prefs.getBoolean("percent", true)
        unitPct.setOnClickListener { setUnit(true) }
        unitDmx.setOnClickListener { setUnit(false) }
        setUnit(percent)

        freeze.setOnClickListener {
            frozen = !frozen
            freeze.isActivated = frozen
            freeze.text = text(if (frozen) R.string.hold_active else R.string.hold)
        }
        findViewById<Button>(R.id.reset).setOnClickListener { monitor.resetCounters() }
        grid.onChannelTap = { refresh(force = true) }
    }

    override fun onStart() {
        super.onStart()
        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        multicastLock = wifi.createMulticastLock("sterklicht-artnet").apply {
            setReferenceCounted(false)
            acquire()
        }
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wifiLock = wifi.createWifiLock(mode, "sterklicht-artnet").apply {
            setReferenceCounted(false)
            acquire()
        }
        val clock = { SystemClock.elapsedRealtime() }
        receivers = listOf(
            Receiver(
                port = ArtNet.PORT,
                onPacket = { b, n, from -> monitor.receiveArtNet(b, n, from, clock()) },
                onError = { artNetError = it },
            ),
            Receiver(
                port = Sacn.PORT,
                multicastGroups = (1..SACN_UNIVERSES).map { Sacn.multicastAddress(it) },
                onPacket = { b, n, from -> monitor.receiveSacn(b, n, from, clock()) },
                onError = { sacnError = it },
            ),
        )
        receivers.forEach { it.start() }
        lastIpCheck = 0
        handler.post(tick)
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        receivers.forEach { it.stop() }
        receivers = emptyList()
        multicastLock?.let { if (it.isHeld) it.release() }
        wifiLock?.let { if (it.isHeld) it.release() }
        super.onStop()
    }

    private fun setUnit(pct: Boolean) {
        percent = pct
        unitPct.isActivated = pct
        unitDmx.isActivated = !pct
        grid.percent = pct
        grid.invalidate()
        getPreferences(Context.MODE_PRIVATE).edit().putBoolean("percent", pct).apply()
    }

    // ------------------------------------------------------------------ scherm bijwerken

    private fun refresh(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        val s = monitor.summary(now)
        val receiving = s.lastDmx > 0 && now - s.lastDmx < LOST_MS
        val err = listOfNotNull(artNetError, sacnError).map { errorText(it) }

        // Groot oordeel: komt er iets binnen, via welk protocol?
        val live = Monitor.Proto.values().filter { p ->
            (s.lastByProto[p] ?: 0L).let { it > 0 && now - it < LOST_MS }
        }
        when {
            receiving -> status(R.color.ok, text(R.string.status_receiving_short),
                text(R.string.status_receiving, live.joinToString(" + ") { it.label }))
            s.lastDmx > 0 -> status(R.color.bad, text(R.string.status_lost_short), text(R.string.status_lost))
            artNetError != null && sacnError != null -> status(R.color.bad,
                text(R.string.status_error_short), text(R.string.status_error))
            else -> status(R.color.muted, text(R.string.status_waiting_short), text(R.string.status_waiting))
        }
        sub.text = (Monitor.Proto.values().map { protoLine(it, s, now) } + err).joinToString("\n")

        statRate.text = s.perSecond.toString()
        statTotal.text = s.totalDmx.toString()
        statMissed.text = (s.missed + s.outOfOrder).toString()
        statMissed.setTextColor(getColor(if (s.missed + s.outOfOrder > 0) R.color.yellow else R.color.text))

        // Knoppen per stroom (protocol + universe)
        if (s.streams != universeButtons) buildUniverseButtons(s.streams)
        if (shown !in s.streams && s.streams.isNotEmpty()) selectStream(s.streams.first())

        val u = shown?.let { monitor.snapshot(it, now) }
        showWarnings(s, u, now)

        if (u == null) {
            uniInfo.text = text(R.string.nothing_yet)
        } else {
            uniInfo.text = streamInfo(u)
            if (!frozen || force) {
                grid.values = u.values
                grid.changedAt = u.changedAt
                grid.length = u.length
                grid.now = now
                grid.invalidate()
            }
            val ch = grid.selected
            chanDetail.text = if (ch >= 0) {
                val v = grid.values[ch].toInt() and 0xff
                val ago = if (grid.changedAt[ch] == 0L) text(R.string.channel_unchanged)
                else text(R.string.channel_changed, duration(now - grid.changedAt[ch]))
                text(R.string.channel_detail, ch + 1, v, (v * 100 + 127) / 255, ago)
            } else ""
        }

        others.text = buildString {
            if (s.otherPackets.isNotEmpty()) {
                val list = s.otherPackets.entries.joinToString(", ") { "${otherText(it.key)} ${it.value}×" }
                append(text(R.string.other_packets, list))
            }
            if (s.ignored > 0) {
                if (isNotEmpty()) append('\n')
                append(text(R.string.unknown_packets, ArtNet.PORT, Sacn.PORT, s.ignored))
            }
        }

        if (now - lastIpCheck > 3000) {
            lastIpCheck = now
            myIp.text = localAddresses().ifEmpty { listOf(text(R.string.no_network)) }.joinToString("\n")
        }
    }

    /** "Art-Net: van 192.168.1.40" / "sACN: niets ontvangen" / "…: weg sinds 3,2 s". */
    private fun protoLine(p: Monitor.Proto, s: Monitor.Summary, now: Long): String {
        val last = s.lastByProto[p] ?: 0L
        val n = s.streams.count { it.proto == p }
        return when {
            last == 0L -> text(R.string.proto_nothing, p.label)
            now - last < LOST_MS -> text(R.string.proto_from, p.label,
                s.sourcesByProto[p].orEmpty().joinToString(", "), plural(R.plurals.universes, n.toLong()))
            else -> text(R.string.proto_lost, p.label, duration(now - last))
        }
    }

    private fun streamInfo(u: Monitor.StreamInfo): String {
        val k = u.key
        val common = text(R.string.stream_common, u.length, u.perSecond, u.source)
        return when (k.proto) {
            Monitor.Proto.ARTNET -> text(R.string.stream_artnet, k.universe,
                ArtNet.portAddressText(k.universe - 1), common, u.protocolVersion)
            Monitor.Proto.SACN -> text(R.string.stream_sacn, k.universe,
                Sacn.multicastAddress(k.universe), common, u.sourceName, u.priority)
        }
    }

    private fun showWarnings(s: Monitor.Summary, u: Monitor.StreamInfo?, now: Long) {
        val lines = mutableListOf<String>()
        if (u?.otherSource != null) {
            lines += text(R.string.warn_two_sources, u.key.proto.label, u.key.universe,
                u.otherSource, u.source)
        }
        if (u != null && now - u.lastSeen < LOST_MS && u.perSecond in 1 until EXPECTED_MIN) {
            lines += plural(R.plurals.warn_slow, u.perSecond.toLong())
        }
        if (u != null && u.terminated) {
            lines += text(R.string.warn_terminated, u.key.universe)
        }
        if (u != null && u.preview) lines += text(R.string.warn_preview)
        if (s.missed > 0) lines += plural(R.plurals.warn_missed, s.missed)
        if (s.outOfOrder > 0) lines += plural(R.plurals.warn_out_of_order, s.outOfOrder)
        warn.visibility = if (lines.isEmpty()) View.GONE else View.VISIBLE
        warn.text = lines.joinToString("\n")
    }

    private fun status(color: Int, short: String, long: String) {
        val c = getColor(color)
        dot.background.mutate().setTint(c)
        topStatus.text = short
        topStatus.setTextColor(if (color == R.color.muted) c else getColor(R.color.text))
        big.text = long
        big.setTextColor(c)
    }

    private fun buildUniverseButtons(list: List<Monitor.Key>) {
        universeButtons = list
        universes.removeAllViews()
        val d = resources.displayMetrics.density
        for (k in list) {
            val b = Button(this, null, 0, R.style.Btn)
            b.text = k.label
            b.isActivated = k == shown
            b.setOnClickListener { selectStream(k) }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (44 * d).toInt())
            lp.marginEnd = (4 * d).toInt()
            universes.addView(b, lp)
        }
    }

    private fun selectStream(k: Monitor.Key) {
        shown = k
        for (i in 0 until universes.childCount) {
            universes.getChildAt(i).isActivated = universeButtons.getOrNull(i) == k
        }
        refresh(force = true)
    }

    // ------------------------------------------------------------------ hulpjes

    /** Taal van de getoonde teksten; op bijv. een Duitse telefoon is dat Engels. */
    private val locale by lazy { Locale.forLanguageTag(getString(R.string.language_tag)) }

    /** Tekst in de taal van de telefoon, met getallen in diezelfde taal. */
    private fun text(id: Int, vararg args: Any?): String =
        if (args.isEmpty()) getString(id) else String.format(locale, getString(id), *args)

    private fun plural(id: Int, n: Long): String =
        String.format(locale, resources.getQuantityString(id, n.coerceAtMost(1000L).toInt()), n)

    private fun duration(ms: Long): String = when {
        ms < 60_000 -> text(R.string.seconds, ms / 1000.0)
        ms < 3_600_000 -> text(R.string.minutes, ms / 60_000)
        else -> text(R.string.hours, ms / 3_600_000)
    }

    private fun errorText(e: ReceiverError): String = when (e) {
        is ReceiverError.CannotListen -> text(R.string.error_listen, e.port, e.cause)
        is ReceiverError.NoMulticast -> text(R.string.error_multicast, e.port)
    }

    private fun otherText(p: Monitor.OtherPacket): String = when (p.kind) {
        Monitor.OtherPacket.Kind.ARTNET -> "Art-Net ${ArtNet.opName(p.code)}"
        Monitor.OtherPacket.Kind.SACN_VECTOR -> text(R.string.other_sacn_vector, p.code)
        Monitor.OtherPacket.Kind.SACN_START_CODE -> text(R.string.other_sacn_start_code, p.code)
    }

    /** IPv4-adressen van dit toestel, wifi eerst. */
    private fun localAddresses(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
            .flatMap { nif ->
                nif.inetAddresses.toList().filterIsInstance<Inet4Address>()
                    .map { "${it.hostAddress}  (${nif.name})" }
            }
    } catch (_: Exception) {
        emptyList()
    }

    /** Vanaf Android 15 tekent de app achter de systeembalken: zelf opvullen. */
    private fun edgeToEdge() {
        val root = findViewById<View>(R.id.root)
        val top = findViewById<View>(R.id.top)
        val scroll = findViewById<View>(R.id.scroll)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            root.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        val topPad = top.paddingTop
        root.setOnApplyWindowInsetsListener { _, insets ->
            val (l, t, r, b) = if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                listOf(i.left, i.top, i.right, i.bottom)
            } else {
                @Suppress("DEPRECATION")
                listOf(
                    insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom,
                )
            }
            root.setPadding(l, 0, r, 0)
            top.setPadding(top.paddingLeft, topPad + t, top.paddingRight, top.paddingBottom)
            scroll.setPadding(0, 0, 0, b)
            insets
        }
        root.requestApplyInsets()
    }

    companion object {
        const val LOST_MS = 1500L
        const val EXPECTED_MIN = 30
        /** Voor zoveel sACN-universes meldt de app zich aan bij de multicastgroep. */
        const val SACN_UNIVERSES = 16
    }
}
