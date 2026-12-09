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
    @Volatile private var artNetError: String? = null
    @Volatile private var sacnError: String? = null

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
    private lateinit var help: TextView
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
        help = findViewById(R.id.help)
        others = findViewById(R.id.others)

        val prefs = getPreferences(Context.MODE_PRIVATE)
        percent = prefs.getBoolean("percent", true)
        unitPct.setOnClickListener { setUnit(true) }
        unitDmx.setOnClickListener { setUnit(false) }
        setUnit(percent)

        freeze.setOnClickListener {
            frozen = !frozen
            freeze.isActivated = frozen
            freeze.text = if (frozen) "Vastgezet – tik om los te laten" else "Vastzetten"
        }
        findViewById<Button>(R.id.reset).setOnClickListener { monitor.resetCounters() }
        grid.onChannelTap = { refresh(force = true) }

        help.text = HELP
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
        val err = listOfNotNull(artNetError, sacnError)

        // Groot oordeel: komt er iets binnen, via welk protocol?
        val live = Monitor.Proto.values().filter { p ->
            (s.lastByProto[p] ?: 0L).let { it > 0 && now - it < LOST_MS }
        }
        when {
            receiving -> status(R.color.ok, "Ontvangt", "Ontvangt " + live.joinToString(" + ") { it.label })
            s.lastDmx > 0 -> status(R.color.bad, "Geen signaal", "Signaal weg")
            artNetError != null && sacnError != null -> status(R.color.bad, "Fout", "Kan niet luisteren")
            else -> status(R.color.muted, "Wacht", "Wacht op signaal…")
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
            uniInfo.text = "Nog niets ontvangen."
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
                val ago = if (grid.changedAt[ch] == 0L) "nog niet veranderd"
                else "${seconds(now - grid.changedAt[ch])} geleden veranderd"
                "Kanaal ${ch + 1}: $v (${(v * 100 + 127) / 255}%) · $ago"
            } else ""
        }

        others.text = buildString {
            if (s.otherPackets.isNotEmpty()) {
                append("Andere pakketten: ")
                append(s.otherPackets.entries.joinToString(", ") { "${it.key} ${it.value}×" })
            }
            if (s.ignored > 0) {
                if (isNotEmpty()) append('\n')
                append("Onbekende pakketten op poort ${ArtNet.PORT}/${Sacn.PORT}: ${s.ignored}×")
            }
        }

        if (now - lastIpCheck > 3000) {
            lastIpCheck = now
            myIp.text = localAddresses().ifEmpty { listOf("geen netwerk") }.joinToString("\n")
        }
    }

    /** "Art-Net: van 192.168.1.40" / "sACN: niets ontvangen" / "…: weg sinds 3,2 s". */
    private fun protoLine(p: Monitor.Proto, s: Monitor.Summary, now: Long): String {
        val last = s.lastByProto[p] ?: 0L
        val n = s.streams.count { it.proto == p }
        return when {
            last == 0L -> "${p.label}: niets ontvangen"
            now - last < LOST_MS -> "${p.label}: van ${s.sourcesByProto[p].orEmpty().joinToString(", ")} · " +
                "$n universe${if (n == 1) "" else "s"}"
            else -> "${p.label}: weg sinds ${seconds(now - last)}"
        }
    }

    private fun streamInfo(u: Monitor.StreamInfo): String {
        val k = u.key
        val common = "${u.length} kanalen · ${u.perSecond}/s · van ${u.source}"
        return when (k.proto) {
            Monitor.Proto.ARTNET -> "Universe ${k.universe} = Art-Net " +
                "${ArtNet.portAddressText(k.universe - 1)} · $common · protocol ${u.protocolVersion}"
            Monitor.Proto.SACN -> "Universe ${k.universe} = sACN ${k.universe} " +
                "(multicast ${Sacn.multicastAddress(k.universe)}) · $common · " +
                "bron „${u.sourceName}” · prioriteit ${u.priority}"
        }
    }

    private fun showWarnings(s: Monitor.Summary, u: Monitor.StreamInfo?, now: Long) {
        val lines = mutableListOf<String>()
        if (u?.otherSource != null) {
            lines += "Twee bronnen sturen ${u.key.proto.label} naar universe ${u.key.universe}: " +
                "${u.otherSource} en ${u.source}. Draait Sterklicht twee keer, of zendt er nog een tafel?"
        }
        if (u != null && now - u.lastSeen < LOST_MS && u.perSecond in 1 until EXPECTED_MIN) {
            lines += "Maar ${u.perSecond} pakketten per seconde; Sterklicht stuurt er 44. " +
                "De wifi laat pakketten vallen, of Sterklicht heeft het druk."
        }
        if (u != null && u.terminated) {
            lines += "Sterklicht heeft de sACN-stroom van universe ${u.key.universe} netjes beëindigd " +
                "(afgesloten of sACN uitgezet)."
        }
        if (u != null && u.preview) lines += "Deze sACN-stroom is als voorvertoning gemarkeerd; nodes negeren hem."
        if (s.missed > 0) lines += "${s.missed} pakketten gemist (volgnummer sprong vooruit)."
        if (s.outOfOrder > 0) lines += "${s.outOfOrder} pakketten in de verkeerde volgorde of dubbel."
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

    private fun seconds(ms: Long): String = when {
        ms < 60_000 -> String.format(Locale("nl", "NL"), "%.1f s", ms / 1000.0)
        ms < 3_600_000 -> "${ms / 60_000} min"
        else -> "${ms / 3_600_000} uur"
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

        val HELP = """
            1. Telefoon en Sterklicht-computer op hetzelfde netwerk (wifi).
            2. In Sterklicht: Beheer › Netwerk instellen… › kies de netwerkkaart van dat netwerk en vink Art-Net en/of sACN aan.
            3. Komt er niets binnen? Kies bij Art-Net of sACN „Naar één node” en vul het adres hierboven in. Veel wifi-routers laten broadcast en multicast slecht door; zo stuurt Sterklicht rechtstreeks naar deze telefoon.
            sACN via multicast ziet de app voor universe 1 t/m 16.
            4. Zitten je nodes op een 2.x.x.x-netwerk, dan ziet de telefoon dat alleen als hij ook in dat netwerk zit.
            Zet de app op de voorgrond: op de achtergrond luistert hij niet.
        """.trimIndent()
    }
}
