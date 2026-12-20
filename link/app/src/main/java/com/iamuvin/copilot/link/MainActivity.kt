package com.iamuvin.copilot.link

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.location.Location
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.LocalDate
import java.util.Locale
import com.iamuvin.copilot.link.Ui.dp
import com.iamuvin.copilot.link.Ui.lp
import com.iamuvin.copilot.link.Ui.set
import com.iamuvin.copilot.link.Ui.text

/**
 * The Pixel app in the day look (docs/design/Link*.dc.html): Home, Map, Car and Settings tabs, rendered from the car's
 * snap (LinkService, memory only) once a second. Controls send act and grey out while the car drives or there's no
 * link; the car's own 5 km/h check is the one that counts. Ignores intent extras (SetupActivity takes them).
 */
class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { refresh(); main.postDelayed(this, 1000) }
    }
    private var tab = 0
    private val pages = arrayOfNulls<View>(4)
    private val tabs = arrayOfNulls<ImageView>(4)
    private var resumed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab = savedInstanceState?.getInt("tab") ?: 0
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = Ui.ground() }
        val content = FrameLayout(this)
        root.addView(content, lp(this, -1, 0, 1f))
        pages[0] = home(); pages[1] = map(); pages[2] = car(); pages[3] = settings()
        pages.forEach { content.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        val bar = LinearLayout(this).apply {
            background = android.graphics.drawable.LayerDrawable(arrayOf(Ui.shape(this@MainActivity, Ui.LINE, 0), Ui.shape(this@MainActivity, 0xFFFFFFFF.toInt(), 0)))
                .apply { setLayerInset(1, 0, dp(this@MainActivity, 1), 0, 0) } // the 1 dp top border
            setPadding(dp(this@MainActivity, 24), dp(this@MainActivity, 4), dp(this@MainActivity, 24), dp(this@MainActivity, 4))
        }
        val names = arrayOf("Home", "Map", "Car", "Settings")
        intArrayOf(R.drawable.ic_home, R.drawable.ic_map, R.drawable.ic_car, R.drawable.ic_settings).forEachIndexed { i, res ->
            val b = FrameLayout(this).apply { contentDescription = names[i]; Ui.press(this, 26); setOnClickListener { show(i) } }
            val ic = Ui.icon(this, res, Ui.ICON)
            b.addView(ic, FrameLayout.LayoutParams(dp(this, 24), dp(this, 24), Gravity.CENTER))
            tabs[i] = ic
            bar.addView(b, lp(this, 0, 52, 1f))
        }
        root.addView(bar, lp(this, -1, -2))
        // Edge to edge is forced at target 35+: pages clear the status bar, the tab bar clears the gesture bar.
        root.setOnApplyWindowInsetsListener { _, i ->
            val b = i.getInsets(WindowInsets.Type.systemBars())
            root.setPadding(b.left, 0, b.right, 0)
            bar.setPadding(bar.paddingLeft, bar.paddingTop, bar.paddingRight, dp(this, 4) + b.bottom)
            pages.forEachIndexed { n, p -> if (n != 1) (p as ViewGroup).getChildAt(0).let { it.setPadding(it.paddingLeft, b.top + dp(this, 8), it.paddingRight, it.paddingBottom) } }
            mapTop.setPadding(0, b.top + dp(this, 12), 0, 0)
            i
        }
        setContentView(root)
        window.insetsController?.setSystemBarsAppearance(
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        show(tab)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("tab", tab) }

    override fun onResume() {
        super.onResume()
        resumed = true
        startLink()
        main.post(tick)
    }

    override fun onPause() {
        resumed = false
        main.removeCallbacks(tick)
        mapHidden()
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        startLink()
        refresh()
    }

    private fun show(i: Int) {
        tab = i
        pages.forEachIndexed { n, p -> p?.visibility = if (n == i) View.VISIBLE else View.GONE }
        tabs.forEachIndexed { n, t -> t?.imageTintList = android.content.res.ColorStateList.valueOf(if (n == i) Ui.INK else Ui.ICON) }
        if (i != 1) mapHidden() // no Maps request while the tab is hidden
        refresh()
    }

    /** The service needs foreground location to start. In the foreground, so it may add the microphone. */
    private fun startLink() {
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) LinkService.start(this, mic = true)
    }

    private fun refresh() {
        when (tab) { 0 -> homeRefresh(); 1 -> mapRefresh(); 2 -> carRefresh(); 3 -> settingsRefresh() }
    }

    // ---- shared: the car's state ----

    private val snap: JSONObject? get() = LinkService.snap
    private fun str(j: JSONObject?, k: String) = j?.takeIf { it.has(k) && !it.isNull(k) }?.optString(k)?.takeIf { it.isNotBlank() }
    private fun driving() = snap?.optString("s") == "driving"
    /** LINK.md › Car sync: controls work only with a link, a snap, and the car parked. */
    private fun controls() = LinkService.connected && snap != null && !driving()

    private var sentAt = 0L
    private fun act(a: String, q: String = "") {
        if (!controls()) return
        if (LinkService.act(a, q)) { sentAt = SystemClock.elapsedRealtime(); set(note, "Sent to the car"); note.visibility = View.VISIBLE }
    }

    /** The acted answer for 10 s: "moving" reads "Parked only", else the car's own line. */
    private fun actedLine(): String? {
        val now = SystemClock.elapsedRealtime()
        val r = LinkService.acted?.takeIf { it.at >= sentAt && now - it.at < 10_000 }
            ?: return if (sentAt != 0L && now - sentAt < 5000) "Sent to the car" else null
        return if (!r.ok && r.why == "moving") "Parked only" else r.why ?: if (r.ok) "Done" else "The car didn't do it"
    }

    private fun minutes(ms: Long): String {
        val m = (ms / 60_000).coerceAtLeast(0)
        return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
    }

    private fun page(): Pair<ScrollView, LinearLayout> {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(this@MainActivity, 20), dp(this@MainActivity, 8), dp(this@MainActivity, 20), dp(this@MainActivity, 20))
            clipToPadding = false
        }
        val sv = ScrollView(this).apply { clipToPadding = false; isVerticalScrollBarEnabled = false; addView(col) }
        return sv to col
    }

    /** Header: a 48 dp row with the title in the middle (and a status line), [right] or a spacer on the right. */
    private fun header(col: LinearLayout, title: TextView, status: TextView?, right: View?) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(View(this), lp(this, 48, 48))
        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        mid.addView(title.apply { gravity = Gravity.CENTER })
        status?.let { mid.addView(it.apply { gravity = Gravity.CENTER; setPadding(0, dp(this@MainActivity, 2), 0, 0) }) }
        row.addView(mid, lp(this, 0, -2, 1f))
        row.addView(right ?: View(this), lp(this, 48, 48))
        col.addView(row, lp(this, -1, 48))
    }

    private fun carImage(h: Int) = ImageView(this).apply {
        setImageResource(R.drawable.car)
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = "The car" // no plate in the picture (rule 8): it comes only from snap.p
        layoutParams = lp(this@MainActivity, -1, h)
    }

    // ---- Home ----

    private lateinit var homeTitle: TextView
    private lateinit var homeStatus: TextView
    private lateinit var avatar: TextView
    private lateinit var batPct: TextView
    private lateinit var batNote: TextView
    private lateinit var batBolt: ImageView
    private lateinit var batFill: View
    private lateinit var batRest: View
    private lateinit var temp: TextView
    private lateinit var tempNote: TextView
    private lateinit var linkPill: TextView
    private lateinit var linkDot: FrameLayout
    private lateinit var linkCheck: ImageView
    private lateinit var quick: LinearLayout
    private lateinit var note: TextView
    private lateinit var where: TextView
    private lateinit var whereNote: TextView
    private lateinit var limit: TextView
    private lateinit var limitNote: TextView
    private lateinit var limitUp: View
    private lateinit var limitDown: View

    private fun home(): View {
        val (sv, col) = page()
        homeTitle = text(this, 17f, 700, s = "Aqua One")
        homeStatus = text(this, 12f, color = Ui.INK2, tnum = true)
        // Initials from snap.n only (rule 8); IAMUVIN orange, as the design's avatar.
        avatar = text(this, 14f, 700, 0xFF1A1206.toInt()).apply {
            gravity = Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFFF7B44A.toInt(), 0xFFF7931A.toInt())).apply { cornerRadius = dp(this@MainActivity, 20).toFloat() }
            visibility = View.INVISIBLE
        }
        val av = FrameLayout(this).apply { addView(avatar, FrameLayout.LayoutParams(dp(this@MainActivity, 40), dp(this@MainActivity, 40), Gravity.CENTER)) }
        header(col, homeTitle, homeStatus, av)
        col.addView(carImage(196), lp(this, -1, 196, top = 14))

        val row1 = LinearLayout(this)
        val bat = Ui.card(this)
        val batTop = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        batTop.addView(text(this, 15f, 600, s = "Pixel battery"), lp(this, 0, -2, 1f))
        batBolt = Ui.icon(this, R.drawable.ic_bolt, Ui.ICON, 16)
        batTop.addView(batBolt)
        bat.addView(batTop)
        batNote = text(this, 11f, color = Ui.INK3)
        bat.addView(batNote, lp(this, -2, -2, top = 2))
        val track = LinearLayout(this).apply { background = Ui.shape(this@MainActivity, Ui.DIVIDER, 4); clipToOutline = true }
        batFill = View(this).apply { background = Ui.shape(this@MainActivity, Ui.GREEN, 4) }
        batRest = View(this)
        track.addView(batFill, lp(this, 0, -1, 0f)); track.addView(batRest, lp(this, 0, -1, 1f))
        bat.addView(track, lp(this, -1, 8, top = 12))
        bat.addView(View(this), lp(this, -1, 0, 1f))
        val batBottom = LinearLayout(this).apply { gravity = Gravity.BOTTOM }
        batPct = text(this, 30f, 700, tnum = true)
        batBottom.addView(batPct, lp(this, 0, -2, 1f))
        val tcol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        temp = text(this, 15f, 600, tnum = true); tempNote = text(this, 11f, color = Ui.INK3)
        tcol.addView(temp); tcol.addView(tempNote)
        batBottom.addView(tcol)
        bat.addView(batBottom)
        row1.addView(bat, lp(this, 0, 150, 1.35f))

        val link = FrameLayout(this).apply { background = Ui.shape(this@MainActivity, 0xFFFFFFFF.toInt(), 22); Ui.soft(this, 6) }
        val lcol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(this@MainActivity, 16), dp(this@MainActivity, 16), dp(this@MainActivity, 16), dp(this@MainActivity, 16)) }
        lcol.addView(text(this, 15f, 600, s = "Car link"))
        linkPill = text(this, 11f, 600).apply { setPadding(dp(this@MainActivity, 9), dp(this@MainActivity, 3), dp(this@MainActivity, 9), dp(this@MainActivity, 3)) }
        lcol.addView(linkPill, lp(this, -2, -2, top = 6))
        lcol.addView(View(this), lp(this, -1, 0, 1f))
        lcol.addView(Ui.icon(this, R.drawable.ic_link, 0xFF9AA2AE.toInt()).apply { layoutParams = lp(this@MainActivity, 74, 44) })
        link.addView(lcol, FrameLayout.LayoutParams(-1, -1))
        linkDot = FrameLayout(this)
        linkCheck = Ui.icon(this, R.drawable.ic_check, 0xFFFFFFFF.toInt(), 14)
        linkDot.addView(linkCheck, FrameLayout.LayoutParams(dp(this, 14), dp(this, 14), Gravity.CENTER))
        link.addView(linkDot, FrameLayout.LayoutParams(dp(this, 24), dp(this, 24), Gravity.END or Gravity.BOTTOM).apply { setMargins(0, 0, dp(this@MainActivity, 14), dp(this@MainActivity, 14)) })
        row1.addView(link, lp(this, 0, 150, 1f).apply { marginStart = dp(this@MainActivity, 12) })
        col.addView(row1, lp(this, -1, -2, top = 14))

        quick = LinearLayout(this)
        listOf(Triple(R.drawable.ic_home, "Home", "home"), Triple(R.drawable.ic_mic, "Captain", "status"),
            Triple(R.drawable.ic_speaker, "Briefing", "brief"), Triple(R.drawable.ic_spin, "Spin", "spin")).forEach { (res, label, a) ->
            val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            val desc = when (a) { "home" -> "Take me home"; "status" -> "Ask Captain Aqua for the status"; "brief" -> "Read the briefing"; else -> "Spin the car" }
            c.addView(Ui.round(this, res, 64, 24, desc = desc).apply { setOnClickListener { act(a) } })
            c.addView(text(this, 11f, color = Ui.INK2, s = label), lp(this, -2, -2, top = 6))
            quick.addView(c, lp(this, 0, -2, 1f))
        }
        col.addView(quick, lp(this, -1, -2, top = 16))
        note = text(this, 13f, 500, Ui.INK2).apply { gravity = Gravity.CENTER; maxLines = 4; visibility = View.GONE }
        col.addView(note, lp(this, -1, -2, top = 10))

        val row2 = LinearLayout(this)
        val loc = Ui.card(this)
        loc.addView(text(this, 15f, 600, s = "Location"))
        loc.addView(Ui.icon(this, R.drawable.ic_pin, Ui.ICON, 22).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(this@MainActivity, 6) })
        loc.addView(View(this), lp(this, -1, 0, 1f))
        where = text(this, 13f).apply { maxLines = 2 }
        whereNote = text(this, 11f, color = Ui.INK3, tnum = true)
        loc.addView(where); loc.addView(whereNote, lp(this, -2, -2, top = 2))
        row2.addView(loc, lp(this, 0, 150, 1f))
        val sp = Ui.card(this, vertical = false)
        val scol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scol.addView(text(this, 15f, 600, s = "Speed alert"))
        scol.addView(View(this), lp(this, -1, 0, 1f))
        val num = LinearLayout(this).apply { gravity = Gravity.BOTTOM }
        limit = text(this, 34f, 700, tnum = true)
        num.addView(limit); num.addView(text(this, 13f, color = Ui.INK2, s = " km/h"), lp(this, -2, -2).apply { bottomMargin = dp(this@MainActivity, 4) })
        scol.addView(num)
        limitNote = text(this, 11f, color = Ui.INK3)
        scol.addView(limitNote)
        sp.addView(scol, lp(this, 0, -1, 1f))
        val btns = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        limitUp = Ui.round(this, R.drawable.ic_up, 48, 18, radius = 14, desc = "Raise the alert").apply { setOnClickListener { stepLimit(true) } }
        limitDown = Ui.round(this, R.drawable.ic_down, 48, 18, radius = 14, desc = "Lower the alert").apply { setOnClickListener { stepLimit(false) } }
        btns.addView(limitUp); btns.addView(limitDown, lp(this, 48, 48, top = 6))
        sp.addView(btns, lp(this, -2, -1))
        row2.addView(sp, lp(this, 0, 150, 1f).apply { marginStart = dp(this@MainActivity, 12) })
        col.addView(row2, lp(this, -1, -2, top = 14))
        return sv
    }

    private fun stepLimit(up: Boolean) {
        val sl = snap?.optInt("sl", -1) ?: -1
        if (sl > 0) Rules.step(sl, up)?.let { act("lim", it.toString()) }
    }

    private fun initials(n: String) = n.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2)
        .joinToString("") { it.substring(0, it.offsetByCodePoints(0, 1)).uppercase(Locale.ROOT) }

    private fun homeRefresh() {
        val s = snap
        val linked = LinkService.connected
        set(homeTitle, str(s, "c") ?: "Aqua One")
        val place = str(s, "rd") ?: LinkService.here
        set(homeStatus, when {
            !LinkService.running -> "Link stopped"
            !linked -> "Waiting for the car"
            s == null -> "Linked"
            driving() -> if (s.has("k")) "In flight · ${s.optInt("k")} km/h" else "In flight"
            else -> if (place != null) "Parked · $place" else "Parked"
        })
        val n = str(s, "n")
        if (n != null) { set(avatar, initials(n)); avatar.contentDescription = n; avatar.visibility = View.VISIBLE } else avatar.visibility = View.INVISIBLE

        // The Pixel's own battery: the sticky broadcast, no receiver kept.
        registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), RECEIVER_NOT_EXPORTED)?.let { b ->
            val lvl = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val pct = if (lvl >= 0 && scale > 0) lvl * 100 / scale else -1
            val chg = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val t = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            set(batPct, if (pct >= 0) "$pct%" else "—")
            set(batNote, if (chg) "Charging" else "On battery")
            batBolt.visibility = if (chg) View.VISIBLE else View.INVISIBLE
            val w = pct.coerceIn(0, 100).toFloat()
            (batFill.layoutParams as LinearLayout.LayoutParams).let { if (it.weight != w) { it.weight = w; (batRest.layoutParams as LinearLayout.LayoutParams).weight = 100 - w; batFill.requestLayout() } }
            if (t != Int.MIN_VALUE) { set(temp, String.format(Locale.US, "%.0f°C", t / 10.0)); set(tempNote, if (t >= 400) "Hot" else "Cool") }
        }
        val (pill, bg, fg, dot) = when {
            linked -> listOf("Linked", 0xFFE3F7EC.toInt(), 0xFF1C7A45.toInt(), Ui.GREEN)
            LinkService.running -> listOf("Waiting", 0xFFFFF3DC.toInt(), 0xFF8A5A00.toInt(), Ui.AMBER)
            else -> listOf("Off", Ui.OFF_BG, Ui.INK3, Ui.OFF_BG)
        }
        if (linkPill.tag != pill) { // new drawables only on a change
            linkPill.tag = pill
            linkPill.text = pill as String
            linkPill.background = Ui.shape(this, bg as Int, 10); linkPill.setTextColor(fg as Int)
            linkDot.background = Ui.shape(this, dot as Int, 12)
            linkCheck.visibility = if (linked) View.VISIBLE else View.GONE
        }

        val on = controls()
        quick.alpha = if (on) 1f else 0.35f
        for (i in 0 until quick.childCount) (quick.getChildAt(i) as ViewGroup).getChildAt(0).isEnabled = on
        val line = actedLine()
        if (line != null) { set(note, line); note.visibility = View.VISIBLE } else note.visibility = View.GONE

        set(where, place ?: "—")
        val pt = s?.optLong("pt", 0L) ?: 0L
        set(whereNote, when {
            s == null -> ""
            driving() -> "In flight"
            pt > 0 -> "Parked " + minutes(System.currentTimeMillis() - pt * 1000)
            else -> "Parked"
        })
        val sl = s?.optInt("sl", -1) ?: -1
        set(limit, if (sl > 0) sl.toString() else "—")
        set(limitNote, if (sl > 0 && s?.optInt("lm", -1) == sl) "Road limit" else if (sl > 0) "Your alert" else "")
        val up = on && sl > 0 && Rules.step(sl, true) != null
        val down = on && sl > 0 && Rules.step(sl, false) != null
        limitUp.isEnabled = up; limitUp.alpha = if (up) 1f else 0.35f
        limitDown.isEnabled = down; limitDown.alpha = if (down) 1f else 0.35f
    }

    // ---- Map: Maps Static, only while the tab shows ----

    private lateinit var mapImg: ImageView
    private lateinit var mapNote: TextView
    private lateinit var mapTop: LinearLayout
    private lateinit var mapCount: TextView
    private lateinit var sheetTitle: TextView
    private lateinit var sheetSub: TextView
    private lateinit var sheetEta: TextView
    private lateinit var sheetTraffic: TextView
    private lateinit var sheetCar: TextView

    private fun map(): View {
        val f = FrameLayout(this).apply { setBackgroundColor(0xFFE9ECEF.toInt()) }
        mapImg = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; contentDescription = "Map around the car" }
        f.addView(mapImg, FrameLayout.LayoutParams(-1, -1))
        mapNote = text(this, 14f, 500, Ui.INK3).apply { gravity = Gravity.CENTER; setPadding(dp(this@MainActivity, 32), 0, dp(this@MainActivity, 32), dp(this@MainActivity, 200)) }
        f.addView(mapNote, FrameLayout.LayoutParams(-1, -1))
        mapTop = LinearLayout(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
        mapCount = text(this, 14f, 600, tnum = true).apply {
            gravity = Gravity.CENTER; setPadding(dp(this@MainActivity, 20), 0, dp(this@MainActivity, 20), 0)
            background = Ui.shape(this@MainActivity, 0xFFFFFFFF.toInt(), 22); Ui.soft(this, 6)
        }
        mapTop.addView(mapCount, lp(this, -2, 44))
        f.addView(mapTop, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.shape(this@MainActivity, 0xFFFFFFFF.toInt(), 28); Ui.soft(this, 12)
            setPadding(dp(this@MainActivity, 20), dp(this@MainActivity, 20), dp(this@MainActivity, 20), dp(this@MainActivity, 20))
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val tcol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sheetTitle = text(this, 22f, 700).apply { maxLines = 2 }
        sheetSub = text(this, 13f, color = Ui.INK2)
        tcol.addView(sheetTitle); tcol.addView(sheetSub, lp(this, -2, -2, top = 2))
        top.addView(tcol, lp(this, 0, -2, 1f))
        sheetEta = text(this, 16f, 700, tnum = true).apply { gravity = Gravity.CENTER; background = Ui.shape(this@MainActivity, Ui.BUTTON, 32, Ui.LINE) }
        top.addView(sheetEta, lp(this, 64, 64))
        sheet.addView(top)
        fun row(label: String): TextView {
            val r = LinearLayout(this)
            r.addView(text(this, 13f, color = Ui.INK3, s = label), lp(this, 0, -2, 1f))
            val v = text(this, 13f, 600, tnum = true)
            r.addView(v)
            sheet.addView(r, lp(this, -1, -2, top = 10))
            return v
        }
        sheetTraffic = row("Traffic delay")
        sheetCar = row("Car")
        f.addView(sheet, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(this@MainActivity, 16), 0, dp(this@MainActivity, 16), dp(this@MainActivity, 16)) })
        return FrameLayout(this).apply { addView(f, FrameLayout.LayoutParams(-1, -1)) }
    }

    private fun mapRefresh() {
        val s = snap
        val n = LinkService.places?.length() ?: 0
        set(mapCount, if (n == 1) "1 saved place" else "$n saved places")
        val d = str(s, "d")
        set(sheetTitle, d ?: "No destination")
        set(sheetSub, if (d != null) "Destination on the car" else "Set one in the car or from Telegram")
        val tf = if (s?.has("tf") == true) s.optInt("tf", -1) else -1
        set(sheetEta, if (tf > 0) "+$tf\nmin" else "—")
        set(sheetTraffic, when { tf < 0 -> "—"; tf == 0 -> "None"; else -> "+$tf min" })
        set(sheetCar, when { !LinkService.connected -> "No link"; s == null -> "Linked"; driving() -> "In flight"; else -> "Parked" })
        if (resumed) mapTick()
    }

    private var mapBmp: Bitmap? = null
    private var mapLa = 0.0; private var mapLo = 0.0; private var mapPlaces = ""
    private var mapBusy = false
    private var mapAt = 0L
    @Volatile private var mapConn: HttpURLConnection? = null
    @Volatile private var mapGen = 0 // a fetch started before the tab hid is dropped; read by the worker too

    /** Main thread, while the Map tab shows. A new image only when the car moved 200 m or the places changed. */
    private fun mapTick() {
        if (mapBusy || mapImg.width == 0) return
        val s = snap
        val la = s?.optDouble("la", Double.NaN) ?: Double.NaN
        val lo = s?.optDouble("lo", Double.NaN) ?: Double.NaN
        val car = !la.isNaN() && !lo.isNaN()
        val pl = LinkService.places?.toString().orEmpty()
        if (!car && pl.length <= 2) { if (mapBmp == null) set(mapNote, "Waiting for the car's position"); return }
        if (!Vault.has(this, LinkService.K_MAPS)) { if (mapBmp == null) set(mapNote, "The map needs the maps key (adb, see LINK.md)"); return }
        if (mapBmp != null && pl == mapPlaces && (!car || moved(la, lo) < 200f)) return
        val w = (mapImg.width / resources.displayMetrics.density).toInt().coerceIn(100, 640)
        val h = (mapImg.height / resources.displayMetrics.density).toInt().coerceIn(100, 640)
        val url = mapUrl(if (car) la else null, lo, w, h)
        // The cached file is reused after a restart when the rounded spot and the places still match (prefs hold a hash, no coordinates).
        val sig = sha(String.format(Locale.US, "%.3f,%.3f|%s|%dx%d", la, lo, pl, w, h))
        val file = File(cacheDir, "map.png")
        val gen = ++mapGen
        if (mapBmp == null && file.exists() && LinkService.prefs(this).getString("map_sig", null) == sig) {
            mapBusy = true
            Thread({
                val b = BitmapFactory.decodeFile(file.path)
                runOnUiThread { mapBusy = false; if (b != null && gen == mapGen) mapShow(b, la, lo, pl) }
            }, "link-map").start()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (mapAt != 0L && now - mapAt < 60_000) return
        val p = LinkService.prefs(this)
        val today = LocalDate.now().toString()
        val n = Rules.mapsTake(p.getString("map_day", null), p.getInt("map_n", 0), today) ?: return // 50 a day, or refused today
        p.edit().putString("map_day", today).putInt("map_n", n).apply()
        mapBusy = true; mapAt = now
        val app = applicationContext
        Thread({
            var bmp: Bitmap? = null
            val key = Vault.get(app, LinkService.K_MAPS)?.let { String(it) } // the Keystore, off the main thread
            if (key != null && gen == mapGen) { // hidden during the Keystore unwrap: no request
                var c: HttpURLConnection? = null
                try {
                    c = URL(url + "&key=" + URLEncoder.encode(key, "UTF-8")).openConnection() as HttpURLConnection
                    mapConn = c
                    if (gen != mapGen) throw IOException("hidden") // hidden before mapConn was set, so mapHidden couldn't cut it
                    c.connectTimeout = 3000; c.readTimeout = 3000
                    // The key is restricted to this package and the release signing certificate (LINK.md › Map tab).
                    c.setRequestProperty("X-Android-Package", app.packageName)
                    certSha1()?.let { c.setRequestProperty("X-Android-Cert", it) }
                    val code = c.responseCode
                    if (code == 200) {
                        val bytes = c.inputStream.use { it.readBytes() }
                        bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (bmp != null) { file.writeBytes(bytes); p.edit().putString("map_sig", sig).apply() }
                    } else {
                        Log.i(LinkService.TAG, "map: HTTP $code") // the code only: the URL holds the key and coordinates
                        if (code == 403 || code == 429) p.edit().putString("map_day", today).putInt("map_n", Rules.MAPS_A_DAY).apply() // not again today
                    }
                } catch (e: IOException) {
                    Log.i(LinkService.TAG, "map skipped: ${e.javaClass.simpleName}") // offline or hidden: keep what's shown
                } finally {
                    c?.disconnect(); mapConn = null
                }
            }
            runOnUiThread { mapBusy = false; bmp?.let { if (gen == mapGen) mapShow(it, la, lo, pl) } }
        }, "link-map").start()
    }

    private fun mapShow(b: Bitmap, la: Double, lo: Double, pl: String) {
        mapBmp = b; mapLa = la; mapLo = lo; mapPlaces = pl
        mapImg.setImageBitmap(b)
        set(mapNote, "")
    }

    /** The tab hid or the app paused: cut a request in flight, so no network runs while hidden. */
    private fun mapHidden() {
        mapGen++
        mapConn?.let { c -> Thread({ c.disconnect() }, "link-map-stop").start() }
    }

    private fun moved(la: Double, lo: Double): Float {
        val r = FloatArray(1)
        Location.distanceBetween(mapLa, mapLo, la, lo, r)
        return r[0]
    }

    /** Day style; the car as a black marker, each place a white marker with its first letter (Static Maps labels are one A-Z or 0-9). */
    private fun mapUrl(la: Double?, lo: Double, w: Int, h: Int): String {
        val b = StringBuilder("https://maps.googleapis.com/maps/api/staticmap?scale=2&format=png&size=${w}x$h")
        if (la != null) b.append(String.format(Locale.US, "&center=%.5f,%.5f&zoom=14", la, lo))
        listOf("element:geometry|color:0xe9ecef", "feature:water|element:geometry|color:0xcfe2f1",
            "feature:poi.park|element:geometry|color:0xd6edd8", "feature:road|element:geometry|color:0xffffff",
            "feature:road|element:geometry.stroke|color:0xdde1e6", "element:labels.text.fill|color:0x7a8391",
            "element:labels.text.stroke|color:0xffffff", "feature:poi|element:labels|visibility:off",
            "feature:transit|visibility:off").forEach { b.append("&style=").append(enc(it)) }
        LinkService.places?.let { arr ->
            for (i in 0 until minOf(arr.length(), 20)) {
                val o = arr.optJSONObject(i) ?: continue
                val pla = o.optDouble("la", Double.NaN); val plo = o.optDouble("lo", Double.NaN)
                if (pla.isNaN() || plo.isNaN()) continue
                val c = o.optString("n").firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' || it in '0'..'9' }
                b.append("&markers=").append(enc(String.format(Locale.US, "size:mid|color:0xffffff|%s%.5f,%.5f", c?.let { "label:$it|" } ?: "", pla, plo)))
            }
        }
        if (la != null) b.append("&markers=").append(enc(String.format(Locale.US, "size:mid|color:0x111418|%.5f,%.5f", la, lo)))
        return b.toString()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** The signing certificate's SHA-1, upper-case hex without colons, as Google's Android key restriction expects. */
    private fun certSha1(): String? = try {
        packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
            .signingInfo?.apkContentsSigners?.firstOrNull()
            ?.let { MessageDigest.getInstance("SHA-1").digest(it.toByteArray()).joinToString("") { b -> "%02X".format(b) } }
    } catch (e: PackageManager.NameNotFoundException) { null }

    // ---- Car systems ----

    private class Light(val dot: ImageView, val mini: ImageView, val detail: TextView, val res: Int, val name: String)
    private val lights = ArrayList<Light>()
    private lateinit var carSub: TextView

    private fun car(): View {
        val (sv, col) = page()
        carSub = text(this, 12f, color = Ui.INK2, tnum = true)
        header(col, text(this, 17f, 700, s = "Car systems"), carSub, null)
        val stage = FrameLayout(this)
        stage.addView(carImage(210), FrameLayout.LayoutParams(-1, dp(this, 210), Gravity.TOP).apply { topMargin = dp(this@MainActivity, 20) })
        col.addView(stage, lp(this, -1, 250, top = 14))
        val rows = Ui.card(this, pad = 0).apply { setPadding(dp(this@MainActivity, 16), dp(this@MainActivity, 4), dp(this@MainActivity, 16), dp(this@MainActivity, 4)) }
        // Dots placed as the design does, as fractions of the 372 x 250 stage.
        listOf(Triple(R.drawable.ic_wifi, "Pixel hotspot", 0.25f to 0.14f), Triple(R.drawable.ic_gps, "Pixel GPS", 0.49f to 0f),
            Triple(R.drawable.ic_player, "Player", 0.76f to 0.17f), Triple(R.drawable.ic_speaker, "Voice", 0.05f to 0.6f),
            Triple(R.drawable.ic_obd, "OBD adapter", 0.87f to 0.67f), Triple(R.drawable.ic_alert, "Player GPS", 0.46f to 0.79f)).forEachIndexed { i, (res, name, at) ->
            val dot = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER; setImageResource(res) }
            stage.addView(dot, FrameLayout.LayoutParams(dp(this, 48), dp(this, 48)))
            stage.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> dot.x = at.first * v.width; dot.y = at.second * v.height }
            val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            val mini = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; dp(this@MainActivity, 7).let { setPadding(it, it, it, it) } } // a 14 dp icon in a 28 dp badge
            r.addView(mini, lp(this, 28, 28))
            r.addView(text(this, 14f, 600, s = name), lp(this, 0, -2, 1f).apply { marginStart = dp(this@MainActivity, 12) })
            val detail = text(this, 12f, color = Ui.INK3, tnum = true).apply { gravity = Gravity.END; maxLines = 2 }
            r.addView(detail, lp(this, -2, -2).apply { marginStart = dp(this@MainActivity, 8) })
            if (i > 0) rows.addView(View(this).apply { setBackgroundColor(Ui.DIVIDER) }, lp(this, -1, 1))
            rows.addView(r, lp(this, -1, 48))
            lights.add(Light(dot, mini, detail, res, name))
        }
        col.addView(rows, lp(this, -1, -2, top = 14))
        return sv
    }

    /** ok, bad or off: the dot on the car and the row's small badge. */
    private fun light(l: Light, state: Int, detail: String) {
        set(l.detail, detail)
        l.dot.contentDescription = "${l.name}: $detail"
        if (l.dot.tag == state) return // new drawables only on a change
        l.dot.tag = state
        val (bg, fg) = when (state) { OK -> Ui.OK_BG to Ui.OK_FG; BAD -> Ui.ALERT to 0xFFFFFFFF.toInt(); else -> Ui.OFF_BG to Ui.INK3 }
        val ring = when (state) { OK -> 0x2434C46A; BAD -> 0x2EF2542D; else -> 0 }
        l.dot.background = Ui.shape(this, bg, 24).apply { if (ring != 0) setStroke(dp(this@MainActivity, 5), ring) }
        l.dot.imageTintList = android.content.res.ColorStateList.valueOf(fg)
        l.mini.background = Ui.shape(this, bg, 14)
        l.mini.setImageResource(if (state == OK) l.res else if (state == BAD) R.drawable.ic_alert else R.drawable.ic_minus)
        l.mini.imageTintList = android.content.res.ColorStateList.valueOf(fg)
        l.detail.setTextColor(if (state == BAD) 0xFFB53A1C.toInt() else Ui.INK3)
    }

    private fun carRefresh() {
        val s = snap
        val linked = LinkService.connected
        val now = SystemClock.elapsedRealtime()
        var bad = 0
        fun put(i: Int, state: Int, detail: String) { if (state == BAD) bad++; light(lights[i], state, detail) }
        put(0, if (LinkService.hotspot) OK else BAD, when {
            !LinkService.running -> "Link app stopped"
            !LinkService.hotspot -> "Off"
            linked -> "On · player joined"
            else -> "On · waiting for the player"
        })
        val acc = LinkService.fixAcc
        put(1, if (acc >= 0) OK else OFF, when {
            acc >= 0 -> String.format(Locale.US, "±%.0f m", acc) + (if (LinkService.sats >= 0) " · ${LinkService.sats} satellites" else "")
            linked -> "Waiting for a fix"
            else -> "Off with the car"
        })
        val f = LinkService.flight
        put(2, if (linked) OK else if (f.off(now)) OFF else BAD, when {
            linked -> "Linked · sealed v3 · " + minutes(now - f.since)
            !f.off(now) -> "Gone · reconnecting"
            else -> "Car off"
        })
        // vo: the car's offline voice model is ready; ob: "none" or "linked". An absent key: an older car build.
        when {
            s == null || !s.has("vo") || s.isNull("vo") -> put(3, OFF, "Not reported")
            s.optBoolean("vo") -> put(3, OK, "Offline voice ready")
            else -> put(3, OFF, "Voice loading")
        }
        when (str(s, "ob")) {
            "linked" -> put(4, OK, "Linked")
            "none" -> put(4, OFF, "Not fitted")
            else -> put(4, OFF, "Not reported")
        }
        val gs = str(s, "gs")
        when {
            s == null -> put(5, OFF, "No data yet")
            s.optBoolean("g") -> put(5, OK, gs ?: "Fix")
            else -> put(5, BAD, listOfNotNull(gs ?: "No fix", if (s.optString("ss") == "pixel") "using the Pixel" else null).joinToString(" · "))
        }
        set(carSub, if (bad == 0) "All good" else "$bad to check")
    }

    // ---- Settings ----

    private class Row(val sub: TextView, val end: FrameLayout)
    private lateinit var count: TextView
    private lateinit var countFill: View
    private lateinit var countRest: View
    private val rows = HashMap<String, Row>()

    private fun settings(): View {
        val (sv, col) = page()
        header(col, text(this, 17f, 700, s = "Settings"), null, null)
        val list = Ui.card(this).apply { setPadding(dp(this@MainActivity, 16), dp(this@MainActivity, 16), dp(this@MainActivity, 16), dp(this@MainActivity, 4)) }
        val head = LinearLayout(this).apply { gravity = Gravity.BOTTOM }
        head.addView(text(this, 15f, 600, s = "Setup checklist"), lp(this, 0, -2, 1f))
        count = text(this, 13f, color = Ui.INK2, tnum = true)
        head.addView(count)
        list.addView(head)
        val track = LinearLayout(this).apply { background = Ui.shape(this@MainActivity, Ui.DIVIDER, 3); clipToOutline = true }
        countFill = View(this).apply { background = Ui.shape(this@MainActivity, Ui.GREEN, 3) }
        countRest = View(this)
        track.addView(countFill, lp(this, 0, -1, 0f)); track.addView(countRest, lp(this, 0, -1, 1f))
        list.addView(track, lp(this, -1, 6).apply { setMargins(0, dp(this@MainActivity, 10), 0, dp(this@MainActivity, 8)) })
        row(list, "perm", R.drawable.ic_pin, "Permissions") { nextPermission() }
        row(list, "battery", R.drawable.ic_battery, "Battery: Unrestricted") { unrestricted() }
        row(list, "hotspot", R.drawable.ic_wifi, "Hotspot always on") { hotspotSettings() }
        row(list, "charge", R.drawable.ic_bolt, "Charging limit 80%") { open(Intent(Intent.ACTION_POWER_USAGE_SUMMARY)) }
        row(list, "mic", R.drawable.ic_mic, "Microphone") { ask(Manifest.permission.RECORD_AUDIO) }
        row(list, "cal", R.drawable.ic_pin, "Calendar") { ask(Manifest.permission.READ_CALENDAR) }
        col.addView(list, lp(this, -1, -2, top = 14))

        val keys = Ui.card(this).apply { setPadding(dp(this@MainActivity, 16), dp(this@MainActivity, 16), dp(this@MainActivity, 16), dp(this@MainActivity, 4)) }
        keys.addView(text(this, 15f, 600, s = "Car and keys"), lp(this, -2, -2).apply { bottomMargin = dp(this@MainActivity, 8) })
        row(keys, "pair", R.drawable.ic_car, "Paired car") {
            Toast.makeText(this, "On the car: System › Pixel, then scan its QR with this phone", Toast.LENGTH_LONG).show()
        }
        row(keys, "gemini", R.drawable.ic_key, "Captain Aqua key", null)
        row(keys, "bot", R.drawable.ic_send, "Telegram bot token", null)
        row(keys, "maps", R.drawable.ic_map, "Maps key", null)
        col.addView(keys, lp(this, -1, -2, top = 14))

        val foot = Ui.card(this, vertical = false).apply { gravity = Gravity.CENTER_VERTICAL }
        val fcol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val version = try { packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0)).versionName } catch (e: PackageManager.NameNotFoundException) { null }
        fcol.addView(text(this, 14f, 600, s = "Aqua One Link ${version.orEmpty()}"))
        fcol.addView(text(this, 12f, color = Ui.INK3, s = "${Build.MODEL} · Android ${Build.VERSION.RELEASE}"), lp(this, -2, -2, top = 2))
        foot.addView(fcol, lp(this, 0, -2, 1f))
        // CLAUDE.md rule 6: the footer signature.
        val sign = text(this, 11f, color = Ui.INK3, s = "Designed and built by IAMUVIN · iamuvin.com").apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL; minHeight = dp(this@MainActivity, 48); maxWidth = dp(this@MainActivity, 150)
            Ui.press(this, 8)
            setOnClickListener { open(Intent(Intent.ACTION_VIEW, Uri.parse("https://iamuvin.com"))) }
        }
        foot.addView(sign)
        col.addView(foot, lp(this, -1, -2, top = 14))
        return sv
    }

    private fun row(parent: LinearLayout, id: String, res: Int, title: String, onClick: (() -> Unit)?) {
        parent.addView(View(this).apply { setBackgroundColor(Ui.DIVIDER) }, lp(this, -1, 1))
        val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(this@MainActivity, 52) }
        if (onClick != null) { Ui.press(r, 12); r.setOnClickListener { onClick() } }
        val ic = FrameLayout(this).apply { background = Ui.shape(this@MainActivity, 0xFFF1F3F6.toInt(), 16) }
        ic.addView(Ui.icon(this, res, Ui.INK, 16), FrameLayout.LayoutParams(dp(this, 16), dp(this, 16), Gravity.CENTER))
        r.addView(ic, lp(this, 32, 32))
        val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(this@MainActivity, 8), 0, dp(this@MainActivity, 8)) }
        tx.addView(text(this, 14f, 600, s = title))
        val sub = text(this, 12f, color = Ui.INK3)
        tx.addView(sub, lp(this, -2, -2, top = 1))
        r.addView(tx, lp(this, 0, -2, 1f).apply { setMargins(dp(this@MainActivity, 12), 0, dp(this@MainActivity, 8), 0) })
        val end = FrameLayout(this)
        r.addView(end, lp(this, -2, -2))
        parent.addView(r, lp(this, -1, -2))
        rows[id] = Row(sub, end)
    }

    /** The row's right side: a check when done, else [label] ("Open ›", "Optional"). Rebuilt only when it changes. */
    private fun rowState(id: String, sub: String, done: Boolean, label: String) {
        val r = rows[id] ?: return
        set(r.sub, sub)
        val tag = if (done) "done" else label
        if (r.end.tag == tag) return
        r.end.tag = tag
        r.end.removeAllViews()
        r.end.addView(if (done) Ui.check(this) else text(this, 13f, 600, if (label == "Optional") Ui.INK3 else Ui.INK, s = label))
    }

    private fun permsDone() = granted(Manifest.permission.ACCESS_FINE_LOCATION) && granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) &&
        granted(Manifest.permission.POST_NOTIFICATIONS) && (Build.VERSION.SDK_INT < 37 || granted(Manifest.permission.ACCESS_LOCAL_NETWORK))

    private fun settingsRefresh() {
        val battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        val paired = Vault.has(this, LinkService.K_PAIR) // never unwrapped here: refresh runs every second
        val done = listOf(permsDone(), battery, LinkService.hotspot, paired).count { it }
        set(count, "$done of 4")
        (countFill.layoutParams as LinearLayout.LayoutParams).let { if (it.weight != done.toFloat()) { it.weight = done.toFloat(); (countRest.layoutParams as LinearLayout.LayoutParams).weight = 4f - done; countFill.requestLayout() } }
        rowState("perm", "Location all the time, local network, notifications", permsDone(), "Allow ›")
        rowState("battery", "Keeps the link alive, screen off", battery, "Open ›")
        rowState("hotspot", if (LinkService.hotspot) "On now · keep \"Turn off automatically\" off" else "Turn on, and \"Turn off automatically\" off", LinkService.hotspot, "Open ›")
        rowState("charge", "Kinder to the battery in heat", false, "Open ›") // not readable by an app: never counted
        rowState("mic", "Optional: the car listens through the Pixel", granted(Manifest.permission.RECORD_AUDIO), "Optional")
        rowState("cal", "Optional: the next event's place for the car", granted(Manifest.permission.READ_CALENDAR), "Optional")
        val plate = str(snap, "p")
        rowState("pair", if (!paired) "Not paired" else "Aqua One" + (plate?.let { " · $it" } ?: ""), false, "Pair again ›")
        fun key(id: String, k: String, sub: String) = rowState(id, if (Vault.has(this, k)) sub else "Not set · by adb only", Vault.has(this, k), "")
        key("gemini", LinkService.K_GEMINI, "Saved in the Keystore")
        key("bot", LinkService.K_BOT, if (LinkService.prefs(this).getBoolean(LinkService.K_BOT_SENT, false)) "Sent to the car" else "Saved, goes to the car on the next link")
        key("maps", LinkService.K_MAPS, "Saved in the Keystore")
    }

    /** One permission at a time, in the order Android needs: precise location, then all the time, then the rest. */
    private fun nextPermission() {
        when {
            !granted(Manifest.permission.ACCESS_FINE_LOCATION) -> ask(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            // Android shows "Allow all the time" only in Settings, after foreground location; this request opens it.
            !granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) -> ask(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            !granted(Manifest.permission.POST_NOTIFICATIONS) -> ask(Manifest.permission.POST_NOTIFICATIONS)
            Build.VERSION.SDK_INT >= 37 && !granted(Manifest.permission.ACCESS_LOCAL_NETWORK) -> ask(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
    }

    /** The tethering screen where it exists [UNVERIFIED on the 8a], else Network settings. */
    private fun hotspotSettings() {
        val tether = Intent("android.settings.TETHER_SETTINGS")
        open(if (tether.resolveActivity(packageManager) != null) tether else Intent(Settings.ACTION_WIRELESS_SETTINGS))
    }

    private fun open(i: Intent) = try { startActivity(i) } catch (e: android.content.ActivityNotFoundException) { }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun ask(vararg p: String) = requestPermissions(p, 1)

    // A sideloaded, single-purpose hub: Doze must not cut the hotspot socket. Not for Play, so the direct request is fine.
    @SuppressLint("BatteryLife")
    private fun unrestricted() =
        open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))

    private companion object { const val OK = 0; const val BAD = 1; const val OFF = 2 }
}
