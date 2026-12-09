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
    private var receiver: Receiver? = null
    @Volatile private var receiverError: String? = null

    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private val handler = Handler(Looper.getMainLooper())
    private var shownUniverse = -1
    private var universeButtons = listOf<Int>()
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
        receiver = Receiver(monitor, clock = { SystemClock.elapsedRealtime() }) { receiverError = it }
            .also { it.start() }
        lastIpCheck = 0
        handler.post(tick)
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        receiver?.stop()
        receiver = null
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
        val age = now - s.lastDmx
        val receiving = s.totalDmx > 0 && s.lastDmx > 0 && age < LOST_MS
        val err = receiverError

        // Groot oordeel
        when {
            err != null -> {
                status(R.color.bad, "Fout", "Kan niet luisteren")
                sub.text = err
            }
            receiving -> {
                status(R.color.ok, "Ontvangt", "Ontvangt Art-Net")
                sub.text = "van ${s.sources.joinToString(", ")} · " +
                    "${s.universes.size} universe${if (s.universes.size == 1) "" else "s"}"
            }
            s.lastDmx > 0 -> {
                status(R.color.bad, "Geen signaal", "Signaal weg")
                sub.text = "Laatste pakket ${seconds(age)} geleden"
            }
            else -> {
                status(R.color.muted, "Wacht", "Wacht op signaal…")
                sub.text = "Luistert op UDP-poort ${ArtNet.PORT}"
            }
        }
        statRate.text = s.perSecond.toString()
        statTotal.text = s.totalDmx.toString()
        statMissed.text = (s.missed + s.outOfOrder).toString()
        statMissed.setTextColor(getColor(if (s.missed + s.outOfOrder > 0) R.color.yellow else R.color.text))

        // Universe-knoppen
        if (s.universes != universeButtons) buildUniverseButtons(s.universes)
        if (shownUniverse !in s.universes && s.universes.isNotEmpty()) selectUniverse(s.universes.first())

        val u = if (shownUniverse >= 0) monitor.snapshot(shownUniverse, now) else null
        showWarnings(s, u, receiving, now)

        if (u == null) {
            uniInfo.text = "Nog niets ontvangen."
        } else {
            uniInfo.text = "Universe ${ArtNet.sterklichtUniverse(u.portAddress)} = Art-Net " +
                "${ArtNet.portAddressText(u.portAddress)} · ${u.length} kanalen · " +
                "${u.perSecond}/s · protocol ${u.protocol}"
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
                append("Andere Art-Net-pakketten: ")
                append(s.otherPackets.entries.joinToString(", ") { "${it.key} ${it.value}×" })
            }
            if (s.ignored > 0) {
                if (isNotEmpty()) append('\n')
                append("Geen Art-Net op poort ${ArtNet.PORT}: ${s.ignored}×")
            }
        }

        if (now - lastIpCheck > 3000) {
            lastIpCheck = now
            myIp.text = localAddresses().ifEmpty { listOf("geen netwerk") }.joinToString("\n")
        }
    }

    private fun showWarnings(s: Monitor.Summary, u: Monitor.UniverseInfo?, receiving: Boolean, now: Long) {
        val lines = mutableListOf<String>()
        if (u?.otherSource != null) {
            lines += "Twee bronnen sturen naar universe ${ArtNet.sterklichtUniverse(u.portAddress)}: " +
                "${u.otherSource} en ${u.source}. Draait Sterklicht twee keer, of zendt er nog een tafel?"
        }
        if (receiving && u != null && now - u.lastSeen < LOST_MS && u.perSecond in 1 until EXPECTED_MIN) {
            lines += "Maar ${u.perSecond} pakketten per seconde; Sterklicht stuurt er 44. " +
                "De wifi laat pakketten vallen, of Sterklicht heeft het druk."
        }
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

    private fun buildUniverseButtons(list: List<Int>) {
        universeButtons = list
        universes.removeAllViews()
        val d = resources.displayMetrics.density
        for (pa in list) {
            val b = Button(this, null, 0, R.style.Btn)
            b.text = ArtNet.sterklichtUniverse(pa).toString()
            b.minWidth = (52 * d).toInt()
            b.minimumWidth = (52 * d).toInt()
            b.isActivated = pa == shownUniverse
            b.setOnClickListener { selectUniverse(pa) }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (44 * d).toInt())
            lp.marginEnd = (4 * d).toInt()
            universes.addView(b, lp)
        }
    }

    private fun selectUniverse(pa: Int) {
        shownUniverse = pa
        for (i in 0 until universes.childCount) {
            universes.getChildAt(i).isActivated = universeButtons.getOrNull(i) == pa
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

        val HELP = """
            1. Telefoon en Sterklicht-computer op hetzelfde netwerk (wifi).
            2. In Sterklicht: Beheer › Netwerk instellen… › vink Art-Net aan en kies de netwerkkaart van dat netwerk.
            3. Komt er niets binnen? Kies in Sterklicht „Naar één node” en vul het adres hierboven in. Veel wifi-routers laten broadcast slecht door; zo stuurt Sterklicht rechtstreeks naar deze telefoon.
            4. Zitten je nodes op een 2.x.x.x-netwerk, dan ziet de telefoon dat alleen als hij ook in dat netwerk zit.
            Zet de app op de voorgrond: op de achtergrond luistert hij niet.
        """.trimIndent()
    }
}
