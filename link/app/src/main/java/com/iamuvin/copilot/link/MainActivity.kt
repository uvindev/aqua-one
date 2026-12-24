package com.iamuvin.copilot.link

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.InputFilter
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.GoogleMapOptions
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MapColorScheme
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import org.json.JSONObject
import java.util.Locale
import com.iamuvin.copilot.link.Ui.dp
import com.iamuvin.copilot.link.Ui.lp
import com.iamuvin.copilot.link.Ui.set
import com.iamuvin.copilot.link.Ui.text

/**
 * The Pixel app in the day look (docs/design/Link*.dc.html): Drive, Map, Car and Settings tabs, rendered from the car's
 * snap (LinkService, memory only) once a second. Every control is enabled by DriveActs.enabled, a mirror of the car's
 * rules; the car's own check is the one that counts. Ignores intent extras (SetupActivity takes them).
 */
class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { refresh(); main.postDelayed(this, 1000) }
    }
    private var tab = 0
    private val pages = arrayOfNulls<View>(4)
    private val tabs = arrayOfNulls<ImageView>(4)
    private var started = false
    private var resumed = false
    private var mapState: Bundle? = null // the MapView's own saved state, until it is created

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab = savedInstanceState?.getInt("tab") ?: 0
        mapState = savedInstanceState?.getBundle("map")
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = Ui.ground() }
        val content = FrameLayout(this)
        root.addView(content, lp(this, -1, 0, 1f))
        pages[0] = drive(); pages[1] = map(); pages[2] = car(); pages[3] = settings()
        pages.forEach { content.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        val bar = LinearLayout(this).apply {
            background = android.graphics.drawable.LayerDrawable(arrayOf(Ui.shape(this@MainActivity, Ui.LINE, 0), Ui.shape(this@MainActivity, 0xFFFFFFFF.toInt(), 0)))
                .apply { setLayerInset(1, 0, dp(this@MainActivity, 1), 0, 0) } // the 1 dp top border
            setPadding(dp(this@MainActivity, 24), dp(this@MainActivity, 4), dp(this@MainActivity, 24), dp(this@MainActivity, 4))
        }
        val names = arrayOf("Drive", "Map", "Car", "Settings")
        intArrayOf(R.drawable.ic_plane, R.drawable.ic_map, R.drawable.ic_car, R.drawable.ic_settings).forEachIndexed { i, res ->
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
            // 1.1.2: the keyboard (Map search, Name this place) takes its height off the bottom and the tab bar steps aside, so
            // the page's scroll view keeps the field being typed in on screen. The map stays (GONE loses its surface: black).
            val ime = i.getInsets(WindowInsets.Type.ime()).bottom
            root.setPadding(b.left, 0, b.right, ime)
            bar.visibility = if (ime > 0) View.GONE else View.VISIBLE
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

    // The MapView's lifecycle by hand (no AndroidX lifecycle owner here); it exists only after the Map tab first shows.
    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt("tab", tab)
        mapView?.let { v -> out.putBundle("map", Bundle().also { v.onSaveInstanceState(it) }) }
    }

    override fun onStart() { super.onStart(); started = true; mapView?.onStart() }

    override fun onResume() {
        super.onResume()
        resumed = true
        mapView?.onResume()
        startLink()
        main.post(tick)
    }

    override fun onPause() {
        resumed = false
        main.removeCallbacks(tick)
        mapView?.onPause()
        super.onPause()
    }

    override fun onStop() { started = false; mapView?.onStop(); super.onStop() }
    override fun onDestroy() { cinema?.dismiss(); mapView?.onDestroy(); super.onDestroy() }
    @Deprecated("Activity.onLowMemory") override fun onLowMemory() { super.onLowMemory(); mapView?.onLowMemory() }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        startLink()
        refresh()
    }

    private fun show(i: Int) {
        tab = i
        // Settings shows key and pairing state: secure only there, so Drive and Map can still be screenshotted for QA.
        if (i == 3) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        pages.forEachIndexed { n, p -> p?.visibility = if (n == i) View.VISIBLE else View.GONE }
        tabs.forEachIndexed { n, t -> t?.imageTintList = android.content.res.ColorStateList.valueOf(if (n == i) Ui.INK else Ui.ICON) }
        if (i == 1) makeMap() // Play services start only when the map is first wanted, never at app start
        refresh()
    }

    /**
     * The service needs foreground location to start. In the foreground, so it may add the microphone, and the camera
     * when Full Power's conditions hold (0.10): Android won't add either later from the background.
     */
    private fun startLink() {
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) LinkService.start(this, mic = true, cam = fullWanted())
    }

    /** Full Power's own conditions (on the charger, below SEVERE) with the camera allowed. The car link is checked by the service. */
    // No heat check here (decided 2026-12-22): the camera type stays granted while hot, so Vision resumes by itself once
    // the Pixel cools. Ai.update already stops all camera and sound AI at SEVERE.
    private fun fullWanted() = granted(Manifest.permission.CAMERA) && Ai.plugged(this)

    private var fullAt = 0L

    private fun refresh() {
        // Plugged in (or out) with the app open: ask the service again, at most every 10 s, to add (or drop) the camera type.
        val now = SystemClock.elapsedRealtime()
        if (resumed && now - fullAt >= 10_000) { fullAt = now; if (fullWanted() != LinkService.camType) startLink() }
        gate()
        when (tab) { 0 -> driveRefresh(); 1 -> mapRefresh(); 2 -> carRefresh(); 3 -> settingsRefresh() }
    }

    // ---- shared: the car's state, and the one gate for every control ----

    private val snap: JSONObject? get() = LinkService.snap
    private fun str(j: JSONObject?, k: String) = j?.takeIf { it.has(k) && !it.isNull(k) }?.optString(k)?.takeIf { it.isNotBlank() }
    // No snap yet (since the process started, or since a re-pair): the Pixel's own fix speed, so typing stays parked only (rule 5).
    private fun driving() = snap?.let { it.optString("s") == "driving" } ?: (LinkService.kmhNow() >= 5f)

    /** The saved places as the car sent them (`places`, Home first as "home"): (name, lat, lng). */
    private fun places(): List<Triple<String, Double, Double>> {
        val arr = LinkService.places ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val n = o.optString("n").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val la = o.optDouble("la", Double.NaN); val lo = o.optDouble("lo", Double.NaN)
            if (la.isNaN() || lo.isNaN()) null else Triple(n, la, lo)
        }
    }
    private fun names() = places().map { it.first }.toSet()

    /** A control and its rule; [link]: it sends an act, so it needs a link and a snap too. */
    private class Gate(val v: View, val link: Boolean, val on: () -> Boolean)
    private val gates = ArrayList<Gate>()
    private fun <T : View> gated(v: T, link: Boolean = true, on: () -> Boolean): T = v.also { gates += Gate(it, link, on) }
    private fun act(a: String, q: String = "") = DriveActs.enabled(a, q, driving(), names())

    /** Every second: grey what the car would refuse, and close any keyboard once the car moves (rule 5, both devices). */
    private fun gate() {
        val linked = LinkService.connected && snap != null
        for (g in gates) {
            val e = (!g.link || linked) && g.on()
            if (g.v.isEnabled != e) { g.v.isEnabled = e; g.v.alpha = if (e) 1f else 0.35f }
            if (!e && g.v is EditText && g.v.hasFocus()) {
                g.v.clearFocus()
                getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(g.v.windowToken, 0)
            }
        }
        if (driving()) cinema?.dismiss()
    }

    private var sentAt = 0L
    private var flash: LinkService.Note? = null // a local line: why nothing was sent

    /** Sends act [a] if the gate allows it now; the car answers acted. */
    private fun send(a: String, q: String = "", go: Boolean = false): Boolean {
        if (!act(a, q)) { flash = LinkService.Note("Parked only", SystemClock.elapsedRealtime()); refresh(); return false } // never silent
        val ok = if (go) LinkService.go(this, q) else LinkService.act(a, q)
        if (ok) sentAt = SystemClock.elapsedRealtime()
        else flash = LinkService.Note(if (LinkService.connected) "One at a time: try again" else "Not linked to the car", SystemClock.elapsedRealtime())
        refresh()
        return ok
    }

    /** The line under the Talk button: listening, Captain's reply (15 s), what was heard, the acted answer (10 s). */
    private fun noteLine(): String? {
        val now = SystemClock.elapsedRealtime()
        fun fresh(n: LinkService.Note?, ms: Long) = n?.takeIf { now - it.at < ms }
        if (LinkService.talking) return "Listening…"
        val said = fresh(LinkService.said, 15_000)
        val heard = fresh(LinkService.talkNote, 8000)
        val local = fresh(flash, 5000)
        listOfNotNull(said, heard, local).maxByOrNull { it.at }?.let { return if (it === said) "Captain: ${it.text}" else it.text }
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

    /** An 88 dp button with an icon over its label: big enough to hit without looking long (driver first). */
    private fun big(res: Int, label: String, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = Ui.shape(this@MainActivity, Ui.BUTTON, 22, Ui.LINE); Ui.soft(this, 3); Ui.press(this, 22)
        contentDescription = label
        addView(Ui.icon(this@MainActivity, res, Ui.INK, 26))
        addView(text(this@MainActivity, 13f, 600, s = label).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
            lp(this@MainActivity, -2, -2, top = 6))
        setOnClickListener { onClick() }
    }

    /** One row of equal [views], 88 dp high, 10 dp apart. */
    private fun row(col: LinearLayout, vararg views: View, top: Int = 10) {
        val r = LinearLayout(this)
        views.forEachIndexed { i, v -> r.addView(v, lp(this, 0, 88, 1f).apply { if (i > 0) marginStart = dp(this@MainActivity, 10) }) }
        col.addView(r, lp(this, -1, -2, top = top))
    }

    /** A one-line field. Typing is parked only on both devices (rule 5): its gate disables it and closes the keyboard. */
    private fun field(hint: String, max: Int) = EditText(this).apply {
        this.hint = hint
        setSingleLine(); imeOptions = EditorInfo.IME_ACTION_DONE
        filters = arrayOf<InputFilter>(InputFilter.LengthFilter(max))
        typeface = Ui.font(this@MainActivity, 500); textSize = 16f; setTextColor(Ui.INK); setHintTextColor(Ui.INK3)
        background = Ui.shape(this@MainActivity, 0xFFFFFFFF.toInt(), 18, Ui.LINE)
        setPadding(dp(this@MainActivity, 16), 0, dp(this@MainActivity, 16), 0)
    }

    private fun label(col: LinearLayout, s: String) = col.addView(text(this, 13f, 600, Ui.INK2, s = s), lp(this, -2, -2, top = 18))

    // ---- Drive (C1, C2, C6) ----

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
    private lateinit var note: TextView
    private lateinit var talkLabel: TextView
    private lateinit var muteLabel: TextView
    private val chips = ArrayList<Pair<LinearLayout, TextView>>()
    private var chipNames = arrayOfNulls<String>(4)
    private lateinit var walk: View
    private lateinit var music: View // the music row's first button
    private lateinit var musicNote: TextView
    private lateinit var where: TextView
    private lateinit var whereNote: TextView
    private lateinit var limit: TextView
    private lateinit var limitNote: TextView
    private lateinit var limitUp: View
    private lateinit var limitDown: View
    private var cinema: AlertDialog? = null
    private lateinit var endDrive: View

    private fun drive(): View {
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

        // Talk (C2): the Pixel's on-device recogniser, then act talk; the car answers as if it were said in the car.
        val talk = gated(big(R.drawable.ic_mic, "Talk to Captain") {
            if (!granted(Manifest.permission.RECORD_AUDIO)) ask(Manifest.permission.RECORD_AUDIO) else LinkService.talk(this)
        }) { act("talk") && !LinkService.talking }
        talkLabel = (talk.getChildAt(1) as TextView).apply { textSize = 16f }
        col.addView(talk, lp(this, -1, 88, top = 14))
        note = text(this, 13f, 500, Ui.INK2).apply { gravity = Gravity.CENTER; maxLines = 4; visibility = View.GONE }
        col.addView(note, lp(this, -1, -2, top = 10))
        // End trip (1.0.4): while the car has a destination; one tap at any speed, the car ends Google Maps' route too.
        endDrive = gated(Ui.pill(this, "End trip", 56, 16f).apply { setOnClickListener { send("end") } }) { act("end") }
        col.addView(endDrive, lp(this, -1, 56, top = 10))

        val mute = gated(big(R.drawable.ic_speaker, "Mute Captain") { send("mute", if (snap?.optBoolean("mu") == true) "off" else "on") }) { act("mute") }
        muteLabel = mute.getChildAt(1) as TextView
        row(col, gated(big(R.drawable.ic_home, "Home") { send("home") }) { act("home") },
            gated(big(R.drawable.ic_speaker, "Briefing") { send("brief") }) { act("brief") })
        row(col, gated(big(R.drawable.ic_check, "Status") { send("status") }) { act("status") }, mute)
        // Music (1.0.0 final): this phone's own player (LinkService.media), never the car's; no link needed, any speed.
        fun tune(res: Int, label: String, a: String) = big(res, label) {
            LinkService.media(this, a)?.let { flash = LinkService.Note(it, SystemClock.elapsedRealtime()); refresh() }
        }
        music = tune(R.drawable.ic_prev, "Previous", "previous")
        row(col, music, tune(R.drawable.ic_playpause, "Play/Pause", "toggle"), tune(R.drawable.ic_next, "Next", "next"))
        musicNote = text(this, 12f, color = Ui.INK3, s = "YouTube keeps playing with the Pixel screen off only with YouTube Premium. Without it, keep YouTube open on the Pixel.")
        col.addView(musicNote, lp(this, -1, -2, top = 6)) // 1.1 H.8

        // The first four saved places by the car's order, after Home (the Home button above is that one): go by name, any speed.
        repeat(4) { i ->
            val c = big(R.drawable.ic_pin, "") { chipNames[i]?.let { send("go", it, go = true) } }
            chips += c to (c.getChildAt(1) as TextView)
            gated(c) { chipNames[i]?.let { act("go", it) } == true }
            // 1.1.2: a long press offers Remove, as the place's pin on the Map tab does (parked only, as act dp).
            c.setOnLongClickListener { chipNames[i]?.takeIf { act("dp", "x") }?.let { askRemove(it); true } ?: false }
        }
        row(col, chips[0].first, chips[1].first)
        row(col, chips[2].first, chips[3].first)

        // C6 Find my car: walking directions to where the car last parked, kept after car off. Parked only.
        walk = gated(big(R.drawable.ic_car, "Walk to car") { walkToCar() }, link = false) { !driving() }
        col.addView(walk, lp(this, -1, 88, top = 10))

        label(col, "Parked only")
        row(col, gated(big(R.drawable.ic_map, "Search") { show(1); search.requestFocus() }, link = false) { !driving() },
            gated(big(R.drawable.ic_send, "Cinema") { cinema() }) { act("yt", "x") },
            gated(big(R.drawable.ic_spin, "Spin") { send("spin") }) { act("spin") }, top = 8)
        // Save place: the car's sp ("lat,lng,Name") at the car's own position.
        val placeName = gated(field("Name this place", 24)) { act("sp", "x") }
        val save = gated(big(R.drawable.ic_pin, "Save place") { savePlace(placeName) }) { act("sp", "x") }
        fieldRow(col, placeName, save)
        // No keyboard learning of guest names: the name is sent once (act welcome), the field cleared, nothing kept.
        val guest = gated(field("A guest's name", 30).apply {
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO // a guest's name is never saved by autofill either
        }) { act("welcome", "x") }
        val welcome = gated(big(R.drawable.ic_player, "Welcome") {
            val n = guest.text.toString().trim()
            if (n.isNotEmpty()) { send("welcome", n); guest.setText("") }
        }) { act("welcome", "x") }
        fieldRow(col, guest, welcome)

        // The Pixel and the link, and where the car is.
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
        col.addView(row1, lp(this, -1, -2, top = 18))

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
        fun lim(up: Boolean) = snap?.optInt("sl", -1)?.takeIf { it > 0 }?.let { Rules.step(it, up) }
        limitUp = gated(Ui.round(this, R.drawable.ic_up, 48, 18, radius = 14, desc = "Raise the alert").apply { setOnClickListener { lim(true)?.let { send("lim", "$it") } } }) { lim(true) != null && act("lim") }
        limitDown = gated(Ui.round(this, R.drawable.ic_down, 48, 18, radius = 14, desc = "Lower the alert").apply { setOnClickListener { lim(false)?.let { send("lim", "$it") } } }) { lim(false) != null && act("lim") }
        btns.addView(limitUp); btns.addView(limitDown, lp(this, 48, 48, top = 6))
        sp.addView(btns, lp(this, -2, -1))
        row2.addView(sp, lp(this, 0, 150, 1f).apply { marginStart = dp(this@MainActivity, 12) })
        col.addView(row2, lp(this, -1, -2, top = 14))
        return sv
    }

    private fun fieldRow(col: LinearLayout, f: EditText, b: View) {
        val r = LinearLayout(this)
        r.addView(f, lp(this, 0, 88, 1f))
        r.addView(b, lp(this, 120, 88).apply { marginStart = dp(this@MainActivity, 10) })
        col.addView(r, lp(this, -1, -2, top = 10))
    }

    private fun savePlace(f: EditText) {
        val s = snap
        val la = s?.optDouble("la", Double.NaN) ?: Double.NaN
        val lo = s?.optDouble("lo", Double.NaN) ?: Double.NaN
        val q = if (la.isNaN() || lo.isNaN()) null else Rules.spQ(la, lo, f.text.toString())
        // Each refusal says why and when it works (R3). Home is fine: the car replaces it and answers "Home updated.".
        if (q == null) { flash = LinkService.Note(if (la.isNaN()) "Not saved: the car has no position yet. It works once the Map tab shows the car." else "Type a name for this place", SystemClock.elapsedRealtime()); refresh(); return }
        send("sp", q)
        f.setText("")
    }

    /** Cinema: a pasted YouTube link becomes act yt with its id (the car opens the YouTube app, parked only). */
    private fun cinema() {
        val f = field("Paste a YouTube link", 300)
        cinema = AlertDialog.Builder(this).setTitle("Cinema in the car").setView(FrameLayout(this).apply {
            setPadding(dp(this@MainActivity, 20), dp(this@MainActivity, 8), dp(this@MainActivity, 20), 0)
            addView(f, FrameLayout.LayoutParams(-1, dp(this@MainActivity, 56)))
        }).setPositiveButton("Play in the car") { _, _ ->
            val yt = Share.parse(f.text.toString()) as? Share.YouTube
            if (yt != null) send("yt", yt.id) else { flash = LinkService.Note("Not a YouTube link", SystemClock.elapsedRealtime()); refresh() }
        }.setNegativeButton(R.string.cancel, null).setOnDismissListener { cinema = null }.show()
    }

    private fun walkToCar() {
        val at = LinkService.prefs(this).getString(LinkService.K_CAR_AT, null) ?: return
        open(Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$at&mode=w")).setPackage(MAPS))
    }

    private fun initials(n: String) = n.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2)
        .joinToString("") { it.substring(0, it.offsetByCodePoints(0, 1)).uppercase(Locale.ROOT) }

    private fun driveRefresh() {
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

        set(talkLabel, if (LinkService.talking) "Listening…" else "Talk to Captain")
        val line = noteLine()
        if (line != null) { set(note, line); note.visibility = View.VISIBLE } else note.visibility = View.GONE
        set(muteLabel, if (s?.optBoolean("mu") == true) "Unmute Captain" else "Mute Captain")
        // A destination, or Google Maps navigating without one (a route the car's own Maps search started): End trip ends either.
        endDrive.visibility = if (str(s, "d") != null || str(s, "nav") != null) View.VISIBLE else View.GONE
        val pl = places().map { it.first }.filter { !it.equals("home", ignoreCase = true) }
        chips.forEachIndexed { i, (c, t) ->
            val name = pl.getOrNull(i)
            chipNames[i] = name
            c.visibility = if (name != null) View.VISIBLE else View.INVISIBLE
            set(t, name?.replaceFirstChar { it.titlecase(Locale.UK) } ?: "")
            c.contentDescription = name?.let { "Go to $it" } ?: ""
        }
        (chips[0].first.parent as View).visibility = if (pl.isEmpty()) View.GONE else View.VISIBLE
        (chips[2].first.parent as View).visibility = if (pl.size <= 2) View.GONE else View.VISIBLE
        walk.visibility = if (LinkService.prefs(this).contains(LinkService.K_CAR_AT)) View.VISIBLE else View.GONE
        (if (LinkService.prefs(this).getBoolean(LinkService.K_MUSIC, true)) View.VISIBLE else View.GONE).let { (music.parent as View).visibility = it; musicNote.visibility = it }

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
    }

    // ---- Map (C3): one Maps SDK MapView, made in code on the first visit ----

    private lateinit var mapFrame: FrameLayout
    private lateinit var mapNote: TextView
    private lateinit var mapTop: LinearLayout
    private lateinit var mapCount: TextView
    private lateinit var pick: LinearLayout
    private lateinit var pickName: TextView
    private lateinit var pickRemove: View
    private var pickQ: String? = null
    private var pickPlace: String? = null // the tapped saved place's name as the car sent it; null for the car marker
    private lateinit var sheetTitle: TextView
    private lateinit var sheetSub: TextView
    private lateinit var endMap: View // End trip, only while the snap has a destination
    private lateinit var search: EditText
    private lateinit var results: LinearLayout
    private lateinit var recents: LinearLayout
    private var recentsShown: List<String>? = null
    private var mapView: MapView? = null
    private var gmap: GoogleMap? = null
    private var carMarker: Marker? = null
    private val placeMarkers = ArrayList<Marker>()
    private var markersFor = ""
    private var follow = true // the camera follows the car until a finger moves the map; a tap on the car resumes it

    private fun map(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mapFrame = FrameLayout(this).apply { setBackgroundColor(0xFFE9ECEF.toInt()) }
        mapNote = text(this, 14f, 500, Ui.INK3).apply { gravity = Gravity.CENTER; setPadding(dp(this@MainActivity, 32), 0, dp(this@MainActivity, 32), 0) }
        mapFrame.addView(mapNote, FrameLayout.LayoutParams(-1, -1))
        mapTop = LinearLayout(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
        mapCount = text(this, 14f, 600, tnum = true).apply {
            gravity = Gravity.CENTER; setPadding(dp(this@MainActivity, 20), 0, dp(this@MainActivity, 20), 0)
            background = Ui.shape(this@MainActivity, 0xFFFFFFFF.toInt(), 22); Ui.soft(this, 6)
        }
        mapTop.addView(mapCount, lp(this, -2, 44))
        mapFrame.addView(mapTop, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        // A tapped marker's sheet: its name and Go (a pinned go: one tap at any speed).
        pick = Ui.card(this, vertical = false).apply { gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
        pickName = text(this, 17f, 700).apply { maxLines = 2 }
        pick.addView(pickName, lp(this, 0, -2, 1f))
        pick.addView(gated(Ui.pill(this, "Go", 56, 16f).apply { setOnClickListener { pickQ?.let { send("go", it, go = true) }; pick.visibility = View.GONE } })
            { pickQ?.let { act("go", it) } == true }, lp(this, 96, 56))
        // R4: Remove a saved place (act dp, parked only), after a confirm. Home stays: a new Home moves it.
        pickRemove = gated(Ui.pill(this, "Remove", 56, 16f).apply { setOnClickListener { pickPlace?.let(::askRemove) } }) { act("dp", "x") }
        pick.addView(pickRemove, lp(this, 112, 56).apply { marginStart = dp(this@MainActivity, 8) })
        mapFrame.addView(pick, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(this@MainActivity, 16), 0, dp(this@MainActivity, 16), dp(this@MainActivity, 16)) })
        col.addView(mapFrame, lp(this, -1, 0, 1.2f))

        val (sv, panel) = page()
        sheetTitle = text(this, 20f, 700).apply { maxLines = 2 }
        sheetSub = text(this, 13f, color = Ui.INK2, tnum = true)
        panel.addView(sheetTitle, lp(this, -1, -2, top = 8)); panel.addView(sheetSub, lp(this, -1, -2, top = 2))
        endMap = gated(Ui.pill(this, "End trip", 56, 16f).apply { setOnClickListener { send("end") } }) { act("end") }
        panel.addView(endMap, lp(this, -1, 56, top = 10))
        // Search (parked only: it's typing): Android's Geocoder, then a pinned go for the picked result.
        search = gated(field("Search a place", 80), link = false) { !driving() }
        search.setOnEditorActionListener { _, _, _ -> find(); true }
        val find = gated(big(R.drawable.ic_map, "Search") { find() }, link = false) { !driving() }
        fieldRow(panel, search, find)
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panel.addView(results)
        label(panel, "Recent")
        recents = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panel.addView(recents)
        roadsCard = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        label(roadsCard, "My Roads")
        roadsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        roadsCard.addView(roadsBox)
        panel.addView(roadsCard)
        reviewCard = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        label(reviewCard, "Trip review")
        reviewBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        reviewCard.addView(reviewBox)
        panel.addView(reviewCard)
        col.addView(sv, lp(this, -1, 0, 1f))
        return col
    }

    /** The API key is a build input (MAPS_SDK_KEY); without it there is no map, only a note. */
    private val hasMapsKey by lazy { // fixed for the install: read once, not every second in Settings
        try {
            packageManager.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
                .metaData?.getString("com.google.android.geo.API_KEY").orEmpty().isNotBlank()
        } catch (e: PackageManager.NameNotFoundException) { false }
    }

    private fun makeMap() {
        if (mapView != null) return
        if (!hasMapsKey) { set(mapNote, "This build has no Maps key (MAPS_SDK_KEY, see LINK.md)"); return }
        // Satellite with road names (Uvin, 2026-12-21), no toolbar: nothing here opens another app by surprise.
        val v = MapView(this, GoogleMapOptions().mapType(GoogleMap.MAP_TYPE_HYBRID).mapToolbarEnabled(false).zoomControlsEnabled(false))
        mapFrame.addView(v, 0, FrameLayout.LayoutParams(-1, -1))
        v.onCreate(mapState); mapState = null
        if (started) v.onStart()
        if (resumed) v.onResume()
        mapView = v
        v.getMapAsync { g ->
            gmap = g
            g.setOnCameraMoveStartedListener { if (it == GoogleMap.OnCameraMoveStartedListener.REASON_GESTURE) follow = false }
            // true: no default info window and no animated camera move (rule 5 map exception: moveCamera only).
            g.setOnMarkerClickListener { m ->
                if (m.tag is MyRoads.Spot) m.showInfoWindow() // a My Roads spot: its name only; Delete is in the list
                else if (m == carMarker) { follow = true; g.moveCamera(CameraUpdateFactory.newLatLng(m.position)); pick.visibility = View.GONE }
                else {
                    pickQ = Rules.goQ(m.position.latitude, m.position.longitude, m.title); set(pickName, m.title.orEmpty())
                    pickPlace = (m.tag as? String)?.takeIf { !it.equals("home", ignoreCase = true) }
                    pickRemove.visibility = if (pickPlace != null) View.VISIBLE else View.GONE
                    pick.visibility = View.VISIBLE; gate()
                }
                true
            }
            g.setOnMapClickListener { pick.visibility = View.GONE }
            markersFor = ""; schemeFor = null; spotsFor = null
            mapRefresh()
        }
    }

    private fun mapRefresh() {
        val s = snap
        val pl = places()
        set(mapCount, if (pl.size == 1) "1 saved place" else "${pl.size} saved places")
        val d = str(s, "d")
        set(sheetTitle, d ?: "No destination")
        endMap.visibility = if (d != null || str(s, "nav") != null) View.VISIBLE else View.GONE
        val tf = if (s?.has("tf") == true) s.optInt("tf", -1) else -1
        val eta = s?.optLong("eta", 0L) ?: 0L
        set(sheetSub, listOfNotNull(
            when { !LinkService.connected -> "No link"; s == null -> "Linked"; driving() -> "In flight"; else -> "Parked" },
            if (d != null && eta > 0) "${Rules.etaMin(eta, System.currentTimeMillis())} min" else null,
            Rules.traffic(tf), noteLine()).joinToString(" · ")) // noteLine: the car's answer to End trip or Remove, here too
        recentsRefresh()
        roadsRefresh()
        reviewRefresh()
        for (box in listOf(results, recents)) for (i in 0 until box.childCount) { // their Go buttons: tag = the go's q
            val go = (box.getChildAt(i) as? ViewGroup)?.getChildAt(1) ?: continue // a plain note row has none
            val e = LinkService.connected && snap != null && act("go", go.tag as String)
            go.isEnabled = e; go.alpha = if (e) 1f else 0.35f
        }
        val g = gmap ?: return
        // 1.1 F.3: the map follows the phone's dark theme when switched on [UNVERIFIED: whether it shows on the hybrid map].
        val dark = LinkService.prefs(this).getBoolean(LinkService.K_MAP_DARK, false)
        if (schemeFor != dark) { schemeFor = dark; g.setMapColorScheme(if (dark) MapColorScheme.FOLLOW_SYSTEM else MapColorScheme.LIGHT) }
        spotMarkersRefresh(g)
        // In flight: no pinch, twist or tilt (two-finger work while driving); a one-finger drag still pans.
        val still = s?.optString("s") != "driving"
        g.uiSettings.let { if (it.isZoomGesturesEnabled != still) { it.isZoomGesturesEnabled = still; it.isRotateGesturesEnabled = still; it.isTiltGesturesEnabled = still } }
        val la = s?.optDouble("la", Double.NaN) ?: Double.NaN
        val lo = s?.optDouble("lo", Double.NaN) ?: Double.NaN
        if (!la.isNaN() && !lo.isNaN()) {
            val at = LatLng(la, lo)
            val m = carMarker
            // At most once a second (this tick), and only when the car moved: the 1 Hz redraw lessons.md 2026-12-22 allows.
            if (m == null) {
                carMarker = g.addMarker(MarkerOptions().position(at).title("The car").icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE)))
                g.moveCamera(CameraUpdateFactory.newLatLngZoom(at, 15f))
            } else if (m.position != at) {
                m.position = at
                if (follow) g.moveCamera(CameraUpdateFactory.newLatLng(at))
            }
        }
        val key = LinkService.places?.toString().orEmpty()
        if (key != markersFor) { // rebuilt only when the car's places change
            markersFor = key
            placeMarkers.forEach { it.remove() }; placeMarkers.clear()
            for ((n, pla, plo) in pl) g.addMarker(MarkerOptions().position(LatLng(pla, plo)).title(n.replaceFirstChar { it.titlecase(Locale.UK) }))?.let { it.tag = n; placeMarkers += it }
            pick.visibility = View.GONE // its place may be gone
            if (carMarker == null) pl.firstOrNull()?.let { g.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(it.second, it.third), 13f)) }
        }
        set(mapNote, if (carMarker == null && pl.isEmpty()) "Waiting for the car's position" else "")
    }

    // ---- Trip review (1.1.7 D, board 13): the car's newest warnings, Right or Wrong on each, parked only ----

    private lateinit var reviewCard: LinearLayout
    private lateinit var reviewBox: LinearLayout
    private var reviewKey = ""
    private var reviewAskedAt = 0L
    private var marking: Pair<Warning, Long>? = null // a warn_mark sent, shown once the car's acted is ok

    private fun askWarns() { if (send("warns")) reviewAskedAt = SystemClock.elapsedRealtime(); reviewKey = "" }

    /** A tap on the mark already set clears it. Shown at once; the car keeps it (and drops a spot after 2 Wrongs). */
    private fun markWarn(w: Warning, m: Int) {
        val to = if (w.mark == m) Warning.UNMARKED else m
        val marked = Review.mark(w, to, !driving()) ?: return
        if (send("warn_mark", "${w.id} $to")) marking = marked to SystemClock.elapsedRealtime()
    }

    private fun reviewRefresh() {
        val on = LinkService.prefs(this).getBoolean(LinkService.K_REVIEW_CAR, false)
        reviewCard.visibility = if (on) View.VISIBLE else View.GONE
        marking?.let { (w, at) -> LinkService.acted?.takeIf { it.a == "warn_mark" && it.at >= at }?.let { a ->
            marking = null
            if (a.ok) LinkService.warns = LinkService.warns?.map { if (it.id == w.id) w else it }
            else flash = LinkService.Note(a.why ?: "The car didn't mark it", SystemClock.elapsedRealtime())
        } }
        val ws = LinkService.warns
        val no = LinkService.acted?.takeIf { reviewAskedAt != 0L && it.at >= reviewAskedAt && it.a == "warns" && !it.ok }
        val key = when {
            !on -> "off"
            driving() -> "drive" // rule 5: nothing to tap
            no != null -> "no:" + (no.why ?: "The car didn't send them")
            ws != null -> "list:" + System.identityHashCode(ws)
            !LinkService.connected || snap == null -> "nolink"
            else -> "ask"
        }
        if (key == reviewKey) return
        reviewKey = key
        reviewBox.removeAllViews()
        fun note(s: String) = reviewBox.addView(text(this, 13f, color = Ui.INK3, s = s).apply { maxLines = 3 }, lp(this, -1, -2, top = 6))
        fun button(label: String, onClick: () -> Unit) =
            reviewBox.addView(Ui.pill(this, label, 52, 15f).apply { setOnClickListener { onClick() } }, lp(this, -1, 52, top = 8))
        when {
            key == "off" -> Unit
            key == "drive" -> note(Review.WHILE_DRIVING)
            key == "nolink" -> note("Link the car to review its warnings")
            key == "ask" -> button("Show the car's warnings", ::askWarns)
            key.startsWith("no:") -> { note(key.removePrefix("no:")); button("Try again", ::askWarns) }
            ws != null -> {
                note(Review.tripLine(ws) + ". Wrong twice on one spot drops it.")
                val fmt = java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.UK)
                ws.asReversed().forEach { w ->
                    reviewBox.addView(LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(this@MainActivity, 6), 0, dp(this@MainActivity, 6))
                        addView(LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(text(this@MainActivity, 15f, 600, s = Review.label(w.type)).apply { maxLines = 2 })
                            addView(text(this@MainActivity, 12f, color = Ui.INK3, tnum = true, s = fmt.format(java.util.Date(w.t))), lp(this@MainActivity, -2, -2, top = 2))
                        }, lp(this@MainActivity, 0, -2, 1f))
                        for ((m, name) in listOf(Warning.RIGHT to "Right", Warning.WRONG to "Wrong")) addView(Ui.pill(this@MainActivity, name, 52, 15f).apply {
                            alpha = if (w.mark == Warning.UNMARKED || w.mark == m) 1f else 0.4f
                            isSelected = w.mark == m
                            contentDescription = "$name: ${Review.label(w.type)}" + if (w.mark == m) ", marked" else ""
                            setOnClickListener { markWarn(w, m) }
                        }, lp(this@MainActivity, 92, 52).apply { marginStart = dp(this@MainActivity, 8) })
                    }, lp(this, -1, -2))
                }
                button("Refresh", ::askWarns)
            }
        }
    }

    // ---- My Roads (1.1 I.5): the car's roads and their spots, parked only; a road's spots go on the map above ----

    private lateinit var roadsCard: LinearLayout
    private lateinit var roadsBox: LinearLayout
    private var roadsKey = "" // what roadsBox shows: rebuilt only when it changes (refresh runs every second)
    private var myRoad: String? = null // the road whose spots were asked for; null: the list of roads
    private var askedAt = 0L // when roads or spots last went
    private var delAt = 0L // when a spot_del went, until its acted
    private val spotMarkers = ArrayList<Marker>()
    private var spotsFor: List<MyRoads.Spot>? = null
    private var schemeFor: Boolean? = null // the map colour scheme set: dark (FOLLOW_SYSTEM) or not

    private fun askRoads() {
        val old = LinkService.roads
        LinkService.roads = null // before the act: its answer can't be cleared after it lands
        if (send("roads")) { myRoad = null; askedAt = SystemClock.elapsedRealtime() } else LinkService.roads = old
        refresh()
    }

    private fun askSpots(n: String) {
        LinkService.spotPages.start(n)
        val old = LinkService.spots
        LinkService.spots = null
        if (send("spots", n)) { myRoad = n; askedAt = SystemClock.elapsedRealtime() } else LinkService.spots = old
        refresh()
    }

    private fun roadsRefresh() {
        val on = LinkService.prefs(this).let { it.getBoolean(LinkService.K_ROADS, false) && it.getBoolean(LinkService.K_ROADS_CAR, false) }
        roadsCard.visibility = if (on) View.VISIBLE else View.GONE
        val now = SystemClock.elapsedRealtime()
        val r = myRoad
        // A delete the car confirmed: the road's spots again, past both one-act-a-second gates (here and the car's).
        LinkService.acted?.takeIf { delAt != 0L && it.a == "spot_del" && it.at >= delAt }?.let { d ->
            delAt = 0L
            if (d.ok && r != null) main.postDelayed({ if (myRoad == r && !isDestroyed) askSpots(r) }, (1100 - (now - d.at)).coerceAtLeast(0))
        }
        val no = LinkService.acted?.takeIf { askedAt != 0L && it.at >= askedAt && (it.a == "roads" || it.a == "spots") && !it.ok }
        val roads = LinkService.roads
        val spots = r?.let { n -> LinkService.spots?.takeIf { it.first == n }?.second }
        val key = when {
            !on -> "off"
            driving() -> "drive" // rule 5: nothing to tap
            !LinkService.connected || snap == null -> "nolink"
            no != null -> "no:" + if (no.why == "moving") "Parked only" else no.why ?: "The car didn't do it" // an older car: not supported
            r == null && roads != null -> "roads:" + System.identityHashCode(roads)
            r != null && spots != null -> "spots:" + System.identityHashCode(spots)
            askedAt == 0L -> "ask"
            now - askedAt < 8000 -> "wait"
            else -> "silent"
        }
        if (key == roadsKey) return
        roadsKey = key
        roadsBox.removeAllViews()
        fun note(s: String) = roadsBox.addView(text(this, 13f, color = Ui.INK3, s = s).apply { maxLines = 3 }, lp(this, -1, -2, top = 6))
        fun button(label: String, onClick: () -> Unit) =
            roadsBox.addView(Ui.pill(this, label, 52, 15f).apply { setOnClickListener { onClick() } }, lp(this, -1, 52, top = 8))
        when {
            key == "off" -> Unit
            key == "drive" -> note(Review.WHILE_DRIVING)
            key == "nolink" -> note("Link the car to see your roads")
            key.startsWith("no:") -> { note(key.removePrefix("no:")); button("Try again", ::askRoads) }
            key == "ask" -> button("Show my roads", ::askRoads)
            key == "wait" -> note("Asking the car…")
            key == "silent" -> { note("The car didn't answer. My Roads needs Aqua One 1.1 in the car."); button("Try again", ::askRoads) }
            r == null -> {
                if (roads.isNullOrEmpty()) note("No roads yet: a road becomes yours once driven on 3 different days in 30.")
                roads?.forEach { road ->
                    roadsBox.addView(LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(this@MainActivity, 52)
                        setPadding(0, dp(this@MainActivity, 6), 0, dp(this@MainActivity, 6)); Ui.press(this, 12)
                        contentDescription = "${road.n}: ${MyRoads.counts(road)}"
                        addView(text(this@MainActivity, 15f, 600, s = road.n).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                        addView(text(this@MainActivity, 12f, color = Ui.INK3, tnum = true, s = MyRoads.counts(road)), lp(this@MainActivity, -2, -2, top = 2))
                        setOnClickListener { askSpots(road.n) }
                    }, lp(this, -1, -2))
                }
            }
            else -> {
                roadsBox.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(Ui.pill(this@MainActivity, "‹ Roads", 52, 15f).apply { setOnClickListener { askRoads() } }, lp(this@MainActivity, 112, 52))
                    addView(text(this@MainActivity, 15f, 600, s = r).apply { maxLines = 2 }, lp(this@MainActivity, 0, -2, 1f).apply { marginStart = dp(this@MainActivity, 12) })
                }, lp(this, -1, -2, top = 6))
                if (spots.isNullOrEmpty()) note("No spots on this road")
                spots?.forEach { sp ->
                    roadsBox.addView(LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(text(this@MainActivity, 14f, 500, tnum = true, s = MyRoads.label(sp)).apply { maxLines = 2 }, lp(this@MainActivity, 0, -2, 1f))
                        addView(Ui.pill(this@MainActivity, "Delete", 52, 15f).apply { contentDescription = "Delete ${MyRoads.label(sp)}"; setOnClickListener { askDelete(sp) } },
                            lp(this@MainActivity, 104, 52).apply { marginStart = dp(this@MainActivity, 10) })
                        setPadding(0, dp(this@MainActivity, 6), 0, dp(this@MainActivity, 6))
                    }, lp(this, -1, -2))
                }
            }
        }
    }

    /** The shown road's spots as markers, rebuilt only when the list changes; the camera moves once to show them all. */
    private fun spotMarkersRefresh(g: GoogleMap) {
        val r = myRoad
        val list = if (r != null && LinkService.prefs(this).getBoolean(LinkService.K_ROADS, false)) LinkService.spots?.takeIf { it.first == r }?.second else null
        if (list === spotsFor) return
        spotsFor = list
        spotMarkers.forEach { it.remove() }; spotMarkers.clear()
        if (list.isNullOrEmpty()) return
        for (sp in list) g.addMarker(MarkerOptions().position(LatLng(sp.la, sp.lo)).title(MyRoads.label(sp))
            .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_ORANGE)))?.let { it.tag = sp; spotMarkers += it }
        follow = false // the spots, not the car, until the car marker is tapped
        try {
            // moveCamera, never animated (rule 5 map exception).
            if (list.size == 1) g.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(list[0].la, list[0].lo), 16f))
            else g.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.builder().apply { list.forEach { include(LatLng(it.la, it.lo)) } }.build(), dp(this, 48)))
        } catch (e: IllegalStateException) { } // the map isn't laid out yet: the markers still show
    }

    /** "Delete this spot?" then act spot_del; once the car confirms, the road's spots are asked for again. Parked only. */
    private fun askDelete(sp: MyRoads.Spot) {
        AlertDialog.Builder(this).setTitle("Delete this spot?")
            .setMessage("${MyRoads.label(sp)}. The car forgets it and stops warning about it.")
            .setPositiveButton("Delete") { _, _ -> if (!driving() && send("spot_del", sp.id)) delAt = SystemClock.elapsedRealtime() }
            .setNegativeButton(R.string.cancel, null).show()
    }

    /** "Remove Gym?" then act dp with the name as the car sent it; the car answers "Removed Gym." (or why not). */
    private fun askRemove(n: String) {
        AlertDialog.Builder(this).setTitle("Remove ${n.replaceFirstChar { it.titlecase(Locale.UK) }}?")
            .setMessage("It goes from the car's saved places.")
            .setPositiveButton("Remove") { _, _ -> pick.visibility = View.GONE; send("dp", n) }
            .setNegativeButton(R.string.cancel, null).show()
    }

    /** A row with a label and a Go button whose tag is the go's q (mapRefresh greys it by DriveActs). */
    private fun goRow(label: String, q: String) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(text(this@MainActivity, 14f, 500, s = label).apply { maxLines = 2 }, lp(this@MainActivity, 0, -2, 1f))
        addView(Ui.pill(this@MainActivity, "Go", 52, 15f).apply { tag = q; setOnClickListener { send("go", q, go = true) } },
            lp(this@MainActivity, 88, 52).apply { marginStart = dp(this@MainActivity, 10) })
        setPadding(0, dp(this@MainActivity, 6), 0, dp(this@MainActivity, 6))
    }

    private fun recentsRefresh() {
        val list = LinkService.recents(this)
        if (list == recentsShown) return
        recentsShown = list
        recents.removeAllViews()
        if (list.isEmpty()) recents.addView(text(this, 13f, color = Ui.INK3, s = "Places you send to the car show here"), lp(this, -2, -2, top = 6))
        else list.forEach { recents.addView(goRow(Rules.goName(it).ifEmpty { "Pinned place" }, it)) }
    }

    /** Geocoder (Android's, on the Pixel), 5 results; parked only. Its callback runs on a binder thread. */
    private fun find() {
        val t = search.text.toString().trim()
        if (t.isEmpty() || driving()) return
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(search.windowToken, 0)
        results.removeAllViews()
        if (!Geocoder.isPresent()) { results.addView(text(this, 13f, color = Ui.INK3, s = "No geocoder on this phone")); return }
        Geocoder(this).getFromLocationName(t, 5, object : Geocoder.GeocodeListener {
            override fun onGeocode(list: MutableList<Address>) = runOnUiThread { showResults(list) }
            override fun onError(msg: String?) = runOnUiThread { showResults(emptyList()) } // offline, most likely
        })
    }

    private fun showResults(list: List<Address>) {
        if (isDestroyed) return
        results.removeAllViews()
        if (list.isEmpty()) { results.addView(text(this, 13f, color = Ui.INK3, s = "Nothing found (offline?)"), lp(this, -2, -2, top = 6)); return }
        for (a in list) {
            val line = a.getAddressLine(0) ?: a.featureName ?: continue
            val name = a.featureName?.takeIf { it.isNotBlank() && !it.all(Char::isDigit) } ?: line
            results.addView(goRow(line.take(80), Rules.goQ(a.latitude, a.longitude, name)))
        }
        mapRefresh()
    }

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
        row(list, "cam", R.drawable.ic_shield, "Camera") { ask(Manifest.permission.CAMERA) }
        row(list, "cal", R.drawable.ic_pin, "Calendar") { ask(Manifest.permission.READ_CALENDAR) }
        col.addView(list, lp(this, -1, -2, top = 14))

        val keys = Ui.card(this).apply { setPadding(dp(this@MainActivity, 16), dp(this@MainActivity, 16), dp(this@MainActivity, 16), dp(this@MainActivity, 4)) }
        keys.addView(text(this, 15f, 600, s = "Car and keys"), lp(this, -2, -2).apply { bottomMargin = dp(this@MainActivity, 8) })
        row(keys, "pair", R.drawable.ic_car, "Paired car") {
            Toast.makeText(this, "On the car: System › Pixel, then scan its QR with this phone", Toast.LENGTH_LONG).show()
        }
        row(keys, "fast", R.drawable.ic_link, "Fast link") { flip(LinkService.K_FAST, true) }
        row(keys, "gemini", R.drawable.ic_key, "Captain Aqua key", null)
        row(keys, "bot", R.drawable.ic_send, "Telegram bot token", null)
        row(keys, "maps", R.drawable.ic_map, "Maps SDK key", null)
        keys.filterTouchesWhenObscured = true // the card filters before its rows see a touch: no overlay taps a key row
        col.addView(keys, lp(this, -1, -2, top = 14))

        // 0.10: the AI on the charger. Switches are prefs; LinkService hears the change and Ai.update() follows.
        val ai = Ui.card(this).apply { setPadding(dp(this@MainActivity, 16), dp(this@MainActivity, 16), dp(this@MainActivity, 16), dp(this@MainActivity, 4)) }
        ai.addView(text(this, 15f, 600, s = "Full Power"), lp(this, -2, -2).apply { bottomMargin = dp(this@MainActivity, 8) })
        row(ai, "full", R.drawable.ic_bolt, "Full Power", null)
        row(ai, "eye", R.drawable.ic_shield, "Guardian Eye") { flip(Ai.K_EYE, true) }
        row(ai, "siren", R.drawable.ic_speaker, "Siren Alert") { flip(Ai.K_SIREN, true) }
        row(ai, "vision", R.drawable.ic_car, "Pixel Vision") {
            if (LinkService.prefs(this).getBoolean(Ai.K_ROAD, false)) flip(Ai.K_VISION, false) else cameraCheck()
        }
        row(ai, "objs", R.drawable.ic_car, "Objects to the car") { flip(Ai.K_OBJS, true) }
        row(ai, "live", R.drawable.ic_car, "Live view") { flip(LinkService.K_LIVE, true) }
        row(ai, "check", R.drawable.ic_check, "Camera check") { cameraCheck() }
        row(ai, "test", R.drawable.ic_alert, "Test mode (parked)") { testMode() }
        row(ai, "stat", R.drawable.ic_stat, "Pixel status to the car") { flip(LinkService.K_STAT, true) }
        col.addView(ai, lp(this, -1, -2, top = 14))

        // Pixel Vision Live (docs/VISION-LIVE-PROMPT.md): its switch and the camera's place in the Aqua, applied before sending.
        val vis = Ui.card(this).apply { setPadding(dp(this@MainActivity, 16), dp(this@MainActivity, 16), dp(this@MainActivity, 16), dp(this@MainActivity, 4)) }
        vis.addView(text(this, 15f, 600, s = "Vision"), lp(this, -2, -2).apply { bottomMargin = dp(this@MainActivity, 8) })
        row(vis, "vlive", R.drawable.ic_car, "Vision Live") { flip(Ai.K_LIVE, false) }
        row(vis, "vheight", R.drawable.ic_car, "Camera height") { metres(Ai.K_HEIGHT, Ai.HEIGHT, "Camera height above the road", 0.5f, 2.5f) }
        row(vis, "vbumper", R.drawable.ic_car, "Camera to front bumper") { metres(Ai.K_BUMPER, Ai.BUMPER, "Camera to the front bumper", 0f, 4f) }
        row(vis, "voffset", R.drawable.ic_car, "Camera offset") { metres(Ai.K_OFFSET, Ai.OFFSET, "Right of the centre line (left is minus)", -1f, 1f) }
        col.addView(vis, lp(this, -1, -2, top = 14))

        // 1.0 Part I and 0.11: both run with no screen of their own; these are their only controls.
        val more = Ui.card(this).apply { setPadding(dp(this@MainActivity, 16), dp(this@MainActivity, 16), dp(this@MainActivity, 16), dp(this@MainActivity, 4)) }
        more.addView(text(this, 15f, 600, s = "Messages, music and Leave-by"), lp(this, -2, -2).apply { bottomMargin = dp(this@MainActivity, 8) })
        row(more, "msgs", R.drawable.ic_send, "Messages to the car") { open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        row(more, "music", R.drawable.ic_playpause, "Music control") { flip(LinkService.K_MUSIC, true) }
        row(more, "np", R.drawable.ic_playpause, "Now playing to the car") { flip(LinkService.K_NP, false) }
        row(more, "leave", R.drawable.ic_car, "Leave-by") { flip(LeaveByReceiver.K_ON, true); LeaveByReceiver.kick(this) }
        col.addView(more, lp(this, -1, -2, top = 14))

        // 1.1: off until each is seen working with a 1.1 car (F.3 needs a release build: debug loads no map tiles).
        val roadsSet = Ui.card(this).apply { setPadding(dp(this@MainActivity, 16), dp(this@MainActivity, 16), dp(this@MainActivity, 16), dp(this@MainActivity, 4)) }
        roadsSet.addView(text(this, 15f, 600, s = "Map and My Roads"), lp(this, -2, -2).apply { bottomMargin = dp(this@MainActivity, 8) })
        if (LinkService.prefs(this).getBoolean(LinkService.K_ROADS_CAR, false)) row(roadsSet, "roads", R.drawable.ic_map, "My Roads") { flip(LinkService.K_ROADS, false) }
        row(roadsSet, "mapdark", R.drawable.ic_map, "Dark map at night") { flip(LinkService.K_MAP_DARK, false) }
        col.addView(roadsSet, lp(this, -1, -2, top = 14))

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
        rowState("cal", "Optional: the next event's place for the car, and Leave-by", granted(Manifest.permission.READ_CALENDAR), "Optional")
        rowState("cam", "Optional: Guardian Eye and Pixel Vision", granted(Manifest.permission.CAMERA), "Optional")
        aiRefresh()
        val plate = str(snap, "p")
        rowState("pair", if (!paired) "Not paired" else "Aqua One" + (plate?.let { " · $it" } ?: ""), false, "Pair again ›")
        fun key(id: String, k: String, sub: String) = rowState(id, if (Vault.has(this, k)) sub else "Not set · by adb only", Vault.has(this, k), "")
        key("gemini", LinkService.K_GEMINI, "Saved in the Keystore")
        key("bot", LinkService.K_BOT, if (LinkService.prefs(this).getBoolean(LinkService.K_BOT_SENT, false)) "Sent to the car" else "Saved, goes to the car on the next link")
        val maps = hasMapsKey // a build input now (MAPS_SDK_KEY), not an adb extra
        rowState("maps", if (maps) "In this build, for the Map tab" else "Not in this build: MAPS_SDK_KEY", maps, "")
    }

    private fun aiRefresh() {
        val p = LinkService.prefs(this)
        val heat = getSystemService(PowerManager::class.java).currentThermalStatus
        val road = p.getBoolean(Ai.K_ROAD, false)
        rowState("full", when {
            Ai.state.isNotEmpty() -> Ai.state
            !granted(Manifest.permission.CAMERA) && !granted(Manifest.permission.RECORD_AUDIO) -> "Allow the camera or microphone above"
            !Ai.plugged(this) -> "Runs on the charger while the car is linked"
            !Thermal.fullPower(true, heat) -> "Paused: the Pixel is too hot"
            !LinkService.connected -> "Waits for the car"
            else -> "Open Aqua One Link to start Full Power"
        }, Ai.state.isNotEmpty(), "")
        fun on(k: String, def: Boolean) = if (p.getBoolean(k, def)) "On" else "Off"
        rowState("eye", "Front camera: eyes and head at speed. Never stored or sent", false, on(Ai.K_EYE, true))
        rowState("siren", "Hears sirens at speed. Never recorded", false, on(Ai.K_SIREN, true))
        rowState("vision", if (road) "Back camera: cars, bikes, people and lights, collision warning, speed signs" else "Do the camera check first", false,
            if (road) on(Ai.K_VISION, false) else "Check ›")
        rowState("objs", "What Pixel Vision sees, up to 15 times a second: kind, distance, side, closing speed", false, on(Ai.K_OBJS, true))
        rowState("live", "Parked only: the back camera on the car's screen when it asks. Never stored", false, on(LinkService.K_LIVE, true))
        rowState("check", if (road) "Road visible" else "Parked only: aim the back camera at the road", road, "Open ›")
        rowState("test", if (LinkService.testOn()) "On · ${LinkService.test.minutesLeft(SystemClock.elapsedRealtime())} min left · alerts say Test"
            else "Parked, car on: the AI runs as if driving, for 15 min", false, if (LinkService.testOn()) "Stop" else "Start ›")
        val msgs = getSystemService(android.app.NotificationManager::class.java)
            .isNotificationListenerAccessGranted(android.content.ComponentName(this, MsgListener::class.java))
        rowState("msgs", if (msgs) "WhatsApp, Messages, Telegram: the sender, the text only when the car asks" else "Allow notification access",
            msgs, "Open ›")
        rowState("fast", "A silent link drops after 6 s; taps are resent until the car has them", false, on(LinkService.K_FAST, true))
        rowState("stat", "Heat and vision rate to the car every 5 s while Full Power runs", false, on(LinkService.K_STAT, true))
        rowState("vlive", "30 detections a second to the car when it has Vision Live on too; else 15 as now", false, on(Ai.K_LIVE, false))
        fun m(k: String, def: Float) = String.format(Locale.US, "%.2f m", p.getFloat(k, def))
        rowState("vheight", "Lens above the road, to measure in the Aqua", false, m(Ai.K_HEIGHT, Ai.HEIGHT))
        rowState("vbumper", "Along the car, lens to the front bumper", false, m(Ai.K_BUMPER, Ai.BUMPER))
        rowState("voffset", "Lens right of the car's centre line", false, m(Ai.K_OFFSET, Ai.OFFSET))
        rowState("music", if (msgs) "The Drive tab's buttons and Telegram's play, pause, next on this phone's player"
            else "Needs notification access (Messages to the car)", false, on(LinkService.K_MUSIC, true))
        rowState("np", if (msgs) "What plays on this phone, with its cover, in the car; the car's buttons and voice control it"
            else "Needs notification access (Messages to the car)", false, on(LinkService.K_NP, false))
        rowState("roads", "Parked only, on the Map tab: your roads and their spots, from the car", false, on(LinkService.K_ROADS, false))
        rowState("mapdark", "The Map tab follows the phone's dark theme", false, on(LinkService.K_MAP_DARK, false))
        rowState("leave", if (granted(Manifest.permission.READ_CALENDAR)) "Telegram and a notification 60 and 20 min before an event with a place"
            else "Allow the calendar above", false, on(LeaveByReceiver.K_ON, true))
    }

    /** 0.10 test mode on or off (TestMode): refused while moving or with the car off. */
    private fun testMode() {
        // The speed is read per frame (Ai.kmh), so the running Full Power picks this up with no restart.
        val msg = if (LinkService.testOn()) { LinkService.test.stop(); "Test mode off" }
            else if (!LinkService.test.start(SystemClock.elapsedRealtime(), driving(), LinkService.carOn())) "Parked, with the car on, only"
            else "Test mode on for 15 min: alerts say Test"
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
    }

    /** A Settings › Vision distance in metres, [min] to [max]. Typing is parked only (rule 5). */
    private fun metres(k: String, def: Float, title: String, min: Float, max: Float) {
        if (driving()) { Toast.makeText(this, "Parked only", Toast.LENGTH_SHORT).show(); return }
        val p = LinkService.prefs(this)
        val f = field("Metres", 6).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or
                (if (min < 0f) android.text.InputType.TYPE_NUMBER_FLAG_SIGNED else 0)
            setText(String.format(Locale.US, "%.2f", p.getFloat(k, def)))
        }
        AlertDialog.Builder(this).setTitle(title).setView(FrameLayout(this).apply {
            setPadding(dp(this@MainActivity, 20), dp(this@MainActivity, 8), dp(this@MainActivity, 20), 0)
            addView(f, FrameLayout.LayoutParams(-1, dp(this@MainActivity, 56)))
        }).setPositiveButton("Save") { _, _ ->
            val v = f.text.toString().replace(',', '.').toFloatOrNull()
            if (v != null && v in min..max) p.edit().putFloat(k, v).apply()
            else Toast.makeText(this, String.format(Locale.US, "From %.1f to %.1f m", min, max), Toast.LENGTH_SHORT).show()
            refresh()
        }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun flip(k: String, def: Boolean) {
        val p = LinkService.prefs(this)
        p.edit().putBoolean(k, !p.getBoolean(k, def)).apply()
        refresh()
    }

    /** Parked only: the preview moves (rule 5). The check itself closes once the car drives. */
    private fun cameraCheck() {
        if (driving()) { Toast.makeText(this, "Parked only", Toast.LENGTH_SHORT).show(); return }
        open(Intent(this, CameraCheckActivity::class.java))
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

    private companion object { const val OK = 0; const val BAD = 1; const val OFF = 2; const val MAPS = "com.google.android.apps.maps" }
}
