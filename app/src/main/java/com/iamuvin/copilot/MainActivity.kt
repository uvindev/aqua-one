package com.iamuvin.copilot

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.database.ContentObserver
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.AudioManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.text.InputFilter
import android.text.InputType
import android.text.format.DateFormat
import android.util.Base64
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.ArrayAdapter
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.GoogleMapOptions
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.Polyline
import com.google.android.gms.maps.model.PolylineOptions
import io.nayuki.qrcodegen.QrCode
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    private lateinit var audio: AudioManager
    private lateinit var tts: TextToSpeech
    private var ttsReady = false
    // ---- Speech queue: one line at a time, by priority (see speak()) ----
    private class Line(val text: String, val id: String, val prio: Int, val at: Long, val uid: String, val again: Boolean = false) // again: put back after a cut
    private val lines = mutableListOf<Line>()
    private var speaking: Line? = null
    private var lineSeq = 0
    private var awaitingDest = false
    private val saidAt = HashMap<String, Long>() // non-safety lines spoken in the last 60 s, for the no-repeat rule
    private var replying = false // inside a command's dispatch: its reply always speaks, even a repeat
    private var lastTouchAt = 0L // elapsedRealtime of the last touch on the cockpit: a line within 2 s of it was asked for
    private var greetDoneAt = 0L // elapsedRealtime the start-up greeting was heard: chat queued behind it ages from here
    private var echo = false // inside a Pixel talk: every line spoken goes back as said
    private var ttsSi = false // the engine is on the Sinhala voice (set per line in say())
    private var focus: AudioFocusRequest? = null
    private var listening = false
    private var pulse: ValueAnimator? = null

    private lateinit var root: View
    private lateinit var greeting: TextView
    private lateinit var date: TextView
    private lateinit var caption: TextView
    private lateinit var stage: CarStage
    private lateinit var plate: TextView
    private lateinit var clock: TextView
    private lateinit var weather: TextView
    private lateinit var speed: TextView
    private lateinit var speedLabel: TextView
    private lateinit var gauge: SpeedGauge
    private lateinit var today: TextView
    private lateinit var gpsLine: TextView
    // 0.8.0 IAMUVIN Airlines cockpit (docs/design): looked up once, on first use after setContentView.
    private fun <T : View> lazyView(id: Int) = lazy(LazyThreadSafetyMode.NONE) { findViewById<T>(id) }
    private val boarding by lazyView<View>(R.id.boarding)
    private val crash by lazyView<View>(R.id.crash)
    private val crashCount by lazyView<TextView>(R.id.crashCount)
    private val crashText by lazyView<TextView>(R.id.crashText)
    private val crashCancel by lazyView<TextView>(R.id.crashCancel)
    private val flight by lazyView<View>(R.id.flight)
    private val gaugeBig by lazyView<SpeedGauge>(R.id.gaugeBig)
    private val speedBig by lazyView<TextView>(R.id.speedBig)
    private val unitBig by lazyView<TextView>(R.id.unitBig)
    private val limitSign by lazyView<TextView>(R.id.limitSign)
    private val roadBig by lazyView<TextView>(R.id.roadBig)
    private val ampm by lazyView<TextView>(R.id.ampm)
    private val cabinLights by lazyView<View>(R.id.cabinLights)
    private val nightBtn by lazyView<ImageButton>(R.id.nightBtn)
    private val dayBtn by lazyView<ImageButton>(R.id.dayBtn)
    private val bell by lazyView<View>(R.id.bell)
    private val bellDot by lazyView<View>(R.id.bellDot)
    private val avatar by lazyView<TextView>(R.id.avatar)
    private val flightBadge by lazyView<View>(R.id.flightBadge)
    private val flightPhase by lazyView<TextView>(R.id.flightPhase)
    private val railHome by lazyView<View>(R.id.railHome)
    private val railFlight by lazyView<View>(R.id.railFlight)
    private val statScore by lazyView<TextView>(R.id.statScore)
    private val statAlt by lazyView<TextView>(R.id.statAlt)
    private val tilePixel by lazyView<TextView>(R.id.tilePixel)
    private val tileGps by lazyView<TextView>(R.id.tileGps)
    private val tilePixelL by lazyView<TextView>(R.id.tilePixelL)
    private val connectPixel by lazyView<View>(R.id.connectPixel)
    private val tileNet by lazyView<TextView>(R.id.tileNet)
    private val tileNetL by lazyView<TextView>(R.id.tileNetL)
    private val tilePhone by lazyView<TextView>(R.id.tilePhone)
    private val tilePhoneL by lazyView<TextView>(R.id.tilePhoneL)
    private val phases by lazy(LazyThreadSafetyMode.NONE) { listOf("board" to R.id.phBoard, "taxi" to R.id.phTaxi, "flight" to R.id.phFlight, "arrive" to R.id.phArrive).map { (k, id) -> k to findViewById<TextView>(id) } }
    private val songSub by lazyView<TextView>(R.id.songSub)
    private val mediaBar by lazyView<View>(R.id.mediaBar)
    private val mediaFill by lazyView<View>(R.id.mediaFill)
    private val mediaTimes by lazyView<View>(R.id.mediaTimes)
    private val mediaPos by lazyView<TextView>(R.id.mediaPos)
    private val mediaDur by lazyView<TextView>(R.id.mediaDur)
    private val art2 by lazyView<ImageView>(R.id.art2)
    private val song2 by lazyView<TextView>(R.id.song2)
    private val songSub2 by lazyView<TextView>(R.id.songSub2)
    private val wxArt by lazyView<ImageView>(R.id.wxArt)
    private val wxWind by lazyView<TextView>(R.id.wxWind)
    private val wxHum by lazyView<TextView>(R.id.wxHum)
    private val wxCond by lazyView<TextView>(R.id.wxCond)
    private val wxUv by lazyView<TextView>(R.id.wxUv)
    private val annSwitch by lazyView<View>(R.id.annSwitch)
    private val annKnob by lazyView<View>(R.id.annKnob)
    private val etaMin by lazyView<TextView>(R.id.etaMin)
    private val etaTo by lazyView<TextView>(R.id.etaTo)
    // B3: two chips with the places most often reached around now (SmartDest); destNames is what each shows and plans.
    private val dests by lazy(LazyThreadSafetyMode.NONE) { listOf(findViewById<TextView>(R.id.destHome), findViewById<TextView>(R.id.destOffice)) }
    private val destNames = arrayOf("Home", "Office")
    private val bpDep by lazyView<TextView>(R.id.bpDep)
    private val bpDepName by lazyView<TextView>(R.id.bpDepName)
    private val bpArr by lazyView<TextView>(R.id.bpArr)
    private val bpArrName by lazyView<TextView>(R.id.bpArrName)
    private val bpDepart by lazyView<TextView>(R.id.bpDepart)
    private val bpFlight by lazyView<TextView>(R.id.bpFlight)
    private val bpArrive by lazyView<TextView>(R.id.bpArrive)
    private val bpRoute by lazyView<TextView>(R.id.bpRoute)
    private val mapNote by lazyView<TextView>(R.id.mapNote)
    private val mapSlot by lazyView<View>(R.id.mapSlot)
    private val mapSlotFlight by lazyView<View>(R.id.mapSlotFlight)
    private val mapBox by lazyView<TapFrame>(R.id.mapBox)
    private val mapFullUi by lazyView<View>(R.id.mapFullUi)
    private val mapRecentre by lazyView<View>(R.id.mapRecentre)
    private val mapScrim by lazyView<View>(R.id.mapScrim)
    private val mapSpeed by lazyView<TextView>(R.id.mapSpeed)
    private val mapType by lazyView<TextView>(R.id.mapType)
    private val mapSheet by lazyView<View>(R.id.mapSheet)
    private val mapSheetText by lazyView<TextView>(R.id.mapSheetText)
    private val pinSheet by lazyView<View>(R.id.pinSheet)
    private val appCinema by lazyView<View>(R.id.appCinema)
    private val moreCinema by lazyView<View>(R.id.moreCinema)
    private val fpDep by lazyView<TextView>(R.id.fpDep)
    private val fpArr by lazyView<TextView>(R.id.fpArr)
    private val endTripBtn by lazyView<View>(R.id.endTrip)
    private val endTripPassBtn by lazyView<View>(R.id.endTripPass)
    private val passLabel by lazyView<View>(R.id.passLabel)
    private val fpTrack by lazyView<View>(R.id.fpTrack)
    private val fpFill by lazyView<View>(R.id.fpFill)
    private val fpPlane by lazyView<View>(R.id.fpPlane)
    private val fpArrive by lazyView<TextView>(R.id.fpArrive)
    private val fpLeft by lazyView<TextView>(R.id.fpLeft)
    private val fpDist by lazyView<TextView>(R.id.fpDist)
    private val cabAlt by lazyView<TextView>(R.id.cabAlt)
    private val cabScore by lazyView<TextView>(R.id.cabScore)
    private val cabAir by lazyView<TextView>(R.id.cabAir)
    private val announce by lazyView<View>(R.id.announce)
    private val annHead by lazyView<TextView>(R.id.annHead)
    private val annCaptain by lazyView<TextView>(R.id.annCaptain)
    private val annText by lazyView<TextView>(R.id.annText)
    private val annBars by lazyView<ViewGroup>(R.id.annBars)
    private lateinit var turn: TextView
    private lateinit var song: TextView
    private lateinit var art: ImageView
    private lateinit var playPause: ImageButton
    private lateinit var more: View
    private lateinit var chips: List<Pair<Int, TextView>>
    private lateinit var dot: View
    private lateinit var hint: TextView
    private lateinit var startup: View
    private lateinit var mark: TextView
    private lateinit var markLine: View

    private var gpsOn = false
    private val bubble: Bubble get() = pill(this)
    private var lastLoc: Location? = null
    private var fixAt = 0L
    private var heading = ""
    private var bearing = -1 // degrees, once the car has moved
    private var weatherLine: String? = null
    private var weatherAt = -WEATHER_EVERY
    private var glance = false
    private var previewFlight = false // In flight picked on the rail while parked
    private var nightOverride: Boolean? = null // the cabin-lights toggle, until the next start
    private var msgCount = 0 // Telegram and HQ messages since Messages was last opened: the bell's dot
    private var flightTo: String? = null // the planned destination, "lat,lng" (from the route's end for a spoken place)
    private var flightQ: String? = null // what Google Maps opens: "lat,lng" or the place as said; non-null = a flight is set
    private var flightLine: String? = null // the route's encoded polyline, for the live map
    private var flightLabel = ""
    private var flightSecs = 0 // Google's traffic-aware duration for the planned route, at flightAt
    private var flightMeters = 0
    private var flightTotal = 0 // route length when the flight was planned: progress = 1 - left / total
    private var flightAt = 0L
    private var moveStartAt = 0L // when the car began moving after boarding: TAXI for its first 2 min
    private var arrivedAt = 0L
    private var annAnim: List<ValueAnimator> = emptyList()
    private var mediaState: PlaybackState? = null
    private var mediaDurMs = 0L
    // 1.1 H: the Pixel's own player (np from Link), shown and controlled through the link while pixel_music is on.
    private var np: NowPlaying.Np? = null
    private var npArt: android.graphics.Bitmap? = null
    private val npCover = NowPlaying.Cover()
    private var npPanel: View? = null
    private var slowSince = 0L
    private var night: Boolean? = null
    private var lightsKey = -1 // Settings.System carletter_night_mode: 1 headlights on, 0 off, -1 not on this player
    private val lightsWatch = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { readLights(); nightOverride = null; applyNight() } // the headlights take back control
    }
    private var phoneLink: ComponentName? = null
    private var setupDialog: AlertDialog? = null
    private var mediaWatching = false
    private var media: MediaController? = null

    private val speechAttrs = AudioAttributes.Builder()
        // Media, not ASSISTANT: on this head unit only the media path reaches the external amplifier. The player's
        // log showed the voice playing as usage 16 (assistant) and Uvin heard nothing; music (usage 1) is heard.
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        // One cockpit only. Android keeps a Home instance and starts a second, non-home one for an explicit launch
        // (BootReceiver, screen-on, the pill), even with singleTask; two showed two pills on the player. Newest wins.
        val replaced = current?.get()?.takeIf { it !== this && !it.isFinishing }
        replaced?.finish()
        current = java.lang.ref.WeakReference(this)
        signature()
        recordCrashes()
        prefs = prefs(this)
        Thread { Vault.migrate(applicationContext) }.start() // wraps plain secrets (first 0.8.2 start, QA seeds) off the main thread
        if (BuildConfig.DEBUG) prefs.getString("tg_api", null)?.let { Telegram.api = it }
        audio = getSystemService(AudioManager::class.java)

        root = findViewById(R.id.root)
        greeting = findViewById(R.id.greeting)
        date = findViewById(R.id.date)
        caption = findViewById(R.id.caption)
        stage = findViewById(R.id.stage)
        stage.onHold = { markHazard() }
        plate = findViewById(R.id.plate)
        clock = findViewById(R.id.clock)
        weather = findViewById(R.id.weather)
        speed = findViewById(R.id.speed)
        speedLabel = findViewById(R.id.speedLabel)
        gauge = findViewById(R.id.gauge)
        today = findViewById(R.id.today)
        gpsLine = findViewById(R.id.gpsLine)
        turn = findViewById(R.id.turn)
        song = findViewById(R.id.song)
        art = findViewById(R.id.art)
        art.clipToOutline = true // album art takes the card's rounded corners
        art2.clipToOutline = true
        playPause = findViewById(R.id.playPause)
        more = findViewById(R.id.more)
        chips = listOf(50 to findViewById(R.id.limit50), 70 to findViewById(R.id.limit70), 120 to findViewById(R.id.limit120), 150 to findViewById(R.id.limit150))
        dot = findViewById(R.id.dot)
        hint = findViewById(R.id.hint)
        startup = findViewById(R.id.startup)
        mark = findViewById(R.id.mark)
        markLine = findViewById(R.id.markLine)
        gaugeBig.big = true

        initTts(1)

        clock.setOnLongClickListener { openSystem(); true }
        turn.setOnClickListener { pendingDest?.let { navigate(it, if (pendingLabel == FASTER) null else pendingLabel); pendingDest = null; showTurn() } ?: run { if (msgChip && CarListener.turn == null) readMsg() } } // only when the card shows it
        listOf(R.id.voice, R.id.railHome, R.id.railFlight, R.id.railNav, R.id.railTrips, R.id.railMsg, R.id.railWeather, R.id.railSettings,
            R.id.appNav, R.id.appMusic, R.id.appRadio, R.id.appPhone, R.id.appTelegram, R.id.appTrips, R.id.appFuel, R.id.appRemind,
            R.id.destHome, R.id.destOffice, R.id.destFuel, R.id.destParked, R.id.pass, R.id.playPause, R.id.next, R.id.turn, R.id.bell,
            R.id.mapOpen, R.id.mapCentre, R.id.nightBtn, R.id.dayBtn, R.id.annSwitch, R.id.annSkip, R.id.annGo,
            R.id.limit50, R.id.limit70, R.id.limit120, R.id.limit150, R.id.moreClose, R.id.moreSystem, R.id.moreApps, R.id.moreCarPlay, R.id.moreParked,
            R.id.appCinema, R.id.moreCinema, R.id.mapRecentre, R.id.mapBack, R.id.mapZoomIn, R.id.mapZoomOut, R.id.mapCentreFull, R.id.mapType,
            R.id.mapClear, R.id.mapGo, R.id.pinSave, R.id.pinGo, R.id.endTrip, R.id.endTripPass)
            .forEach { press(findViewById(it)) }
        findViewById<View>(R.id.voice).setOnClickListener { if (!askCaptain()) listen() }
        // Rail: Home and In flight switch screens while parked (driving always shows In flight); the rest open sheets.
        railHome.setOnClickListener { previewFlight = false; showScreen(glance) }
        railFlight.setOnClickListener { previewFlight = true; showScreen(true) }
        findViewById<View>(R.id.railNav).setOnClickListener { showPlaces() }
        findViewById<View>(R.id.railTrips).setOnClickListener { info("Trips", tripsText()) }
        findViewById<View>(R.id.railMsg).setOnClickListener { readMessages() }
        findViewById<View>(R.id.railWeather).setOnClickListener { info("Weather", weatherText()) }
        findViewById<View>(R.id.railSettings).setOnClickListener { more.visibility = View.VISIBLE }
        bell.setOnClickListener { readMessages() }
        // App grid
        findViewById<View>(R.id.appNav).setOnClickListener { showPlaces() }
        appTile(R.id.appMusic, MUSIC_APPS)
        if (prefs.getBoolean("pixel_music", false)) findViewById<View>(R.id.appMusic).apply { visibility = View.VISIBLE; setOnClickListener { openNpPanel() } } // 1.1 H: the panel; its Player app button opens the app
        appTile(R.id.appRadio, RADIO_APPS)
        appTile(R.id.appPhone, PHONE_APPS)
        findViewById<View>(R.id.appTelegram).setOnClickListener { readMessages() }
        findViewById<View>(R.id.appTrips).setOnClickListener { info("Trips", tripsText()) }
        findViewById<View>(R.id.appFuel).setOnClickListener { info("Fuel", Logbook.fuelLine(this)?.let { "$it\n\nLog a fill in Telegram › Fuel & Costs: /fuel 5000 16.4" }
            ?: "No fills logged yet.\n\nAfter filling up, send /fuel 5000 in Telegram › Fuel & Costs. Add the litres for km/l: /fuel 5000 16.4") }
        findViewById<View>(R.id.appRemind).setOnClickListener {
            val list = Logbook.remind(this, "")
            info("Reminders", if (list.startsWith("No reminders")) "No reminders yet.\n\nAdd one in Telegram › Service & Reminders: /remind oil 5000km"
                else "$list\n\nAdd one in Telegram › Service & Reminders: /remind oil 5000km")
        }
        // Captain Aqua: destinations plan the flight (Google ETA); the boarding pass starts it.
        dests.forEachIndexed { i, b -> b.setOnClickListener { planFlight(destNames[i]) }; b.setOnLongClickListener { askRemove(destNames[i]); true } }
        root.post { refreshDests() } // after the first frame: its trip-history read and ranking stay off cold start
        appCinema.setOnClickListener { openCinema() }
        findViewById<View>(R.id.etaRing).setOnClickListener { calNext?.let { (place, at, _) -> planFlight(place, at) } }
        findViewById<View>(R.id.destFuel).setOnClickListener { searchMaps("petrol station") }
        findViewById<View>(R.id.destParked).setOnClickListener { parkedCar() }
        findViewById<View>(R.id.pass).setOnClickListener { startFlight() }
        annSwitch.setOnClickListener { prefs.edit().putBoolean("announce", !announceOn()).apply(); showAnnounceSwitch() }
        findViewById<View>(R.id.annSkip).setOnClickListener { // skip the announcement: its voice stops too
            hideAnnounce()
            lines.removeAll { it.id == GREET || it.id == ASK || it.id == FLIGHT || it.id == WELCOME }
            if (speaking?.id in setOf(GREET, ASK, FLIGHT, WELCOME)) tts.stop()
        }
        findViewById<View>(R.id.annGo).setOnClickListener { hideAnnounce(); flightQ?.let { navigate(it, flightLabel) } }
        crashCancel.setOnClickListener { cancelCrash(fromPixel = false) }
        nightBtn.setOnClickListener { nightOverride = true; applyNight() }
        dayBtn.setOnClickListener { nightOverride = false; applyNight() }
        // Live map (B1): the card's buttons and the full-screen controls; the MapView itself comes after the greeting (makeMap).
        findViewById<View>(R.id.mapOpen).setOnClickListener { openMap() }
        listOf(R.id.mapCentre, R.id.mapRecentre, R.id.mapCentreFull).forEach { findViewById<View>(it).setOnClickListener { recentre() } }
        findViewById<View>(R.id.mapBack).setOnClickListener { closeMap() }
        findViewById<View>(R.id.mapZoomIn).setOnClickListener { zoomMap(1f) }
        findViewById<View>(R.id.mapZoomOut).setOnClickListener { zoomMap(-1f) }
        mapType.setOnClickListener {
            if (gmap == null) return@setOnClickListener
            nightMap.tap(night == true, prefs.getBoolean("night_map", false)) // the choice for this period (one choice with the switch off)
            if (prefs.getBoolean("map_memory", false)) prefs.edit().putInt("map_type_day", nightMap.day).putInt("map_type_night", nightMap.night).apply()
            applyMap()
        }
        findViewById<View>(R.id.mapGo).setOnClickListener { flightQ?.let { navigate(it, flightLabel) } }
        listOf(R.id.mapClear, R.id.endTrip, R.id.endTripPass).forEach { findViewById<View>(it).setOnClickListener { if (!endNav()) speak(MAPS_ON) } } // one tap, parked or moving
        findViewById<View>(R.id.pinGo).setOnClickListener { pinAt?.let { p -> hidePin(); navigate(String.format(Locale.US, "%.6f,%.6f", p.latitude, p.longitude), "Dropped pin") } }
        findViewById<View>(R.id.pinSave).setOnClickListener { pinAt?.let { p -> savePlace(p.latitude, p.longitude, "Save this place") } }
        mapState = savedInstanceState?.getBundle("map")
        // The box follows its slot: a slot's layout (screen swap, first draw) re-places it, posted out of the layout pass.
        listOf(mapSlot, mapSlotFlight).forEach { it.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> ui.post { placeMap() } } }
        // The Maps Static quota counters (gone in 1.0), and guest names the unreleased 1.0 build kept for "welcome back"
        // (Uvin, 2026-12-22: no guest is stored).
        prefs.edit().remove("map_day").remove("map_n").remove("guests").apply()
        connectPixel.setOnClickListener { start(Intent(Settings.Panel.ACTION_WIFI)) } // join the Pixel's hotspot
        findViewById<View>(R.id.tilePixelBox).setOnClickListener { if (liveOffer) openLive() } // the live camera offer (Uvin, 2026-12-23: on the Pixel tile)
        startup.setOnClickListener { ui.removeCallbacks(revealCar); startup.animate().cancel(); startup.visibility = View.GONE } // a tap skips the logo
        // Settings sheet
        findViewById<View>(R.id.moreClose).setOnClickListener { more.visibility = View.GONE }
        moreItem(R.id.moreParked) { parkedCar() }
        moreItem(R.id.moreCinema) { openCinema() }
        moreItem(R.id.moreCarPlay) { openPhoneLink() }
        moreItem(R.id.moreApps) { openApps() }
        moreItem(R.id.moreSystem) { openSystem() }
        val turb = findViewById<TextView>(R.id.moreTurb)
        fun turbLabel() { turb.text = if (prefs.getBoolean("turbulence", true)) "Turbulence call: on" else "Turbulence call: off" }
        turbLabel()
        press(turb)
        turb.setOnClickListener { prefs.edit().putBoolean("turbulence", !prefs.getBoolean("turbulence", true)).apply(); turbLabel() }
        chips.forEach { (v, chip) -> chip.setOnClickListener { setLimit(v, spoken = false) } }
        showLimit()
        showAnnounceSwitch()
        playPause.setOnClickListener {
            if (pixelMc(if (np?.playing == true) "pause" else "play")) return@setOnClickListener
            val c = media
            if (c == null) mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            else if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
        }
        findViewById<View>(R.id.next).setOnClickListener { if (!pixelMc("next")) media?.transportControls?.skipToNext() ?: mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) }
        restoreWeather()
        loadRoadIdx() // My Roads cell history, off the main thread

        registerReceiver(power, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        })
        watchPhone()
        carSpeed.start()
        link.onObjs = ::captainLive
        link.start()
        // The head unit's navigation speed broadcast (what the stock launcher shows during navigation). Last fallback:
        // used only when no GPS, NMEA, CAN or head-unit reading is fresh, and clamped to 0-250 (it can't be authenticated).
        @android.annotation.SuppressLint("InlinedApi") registerReceiver(naviSpeed, IntentFilter(NAVI_SPEED), RECEIVER_EXPORTED)
        CarListener.onChange = { runOnUiThread { if (CarListener.turn == null) routeTo = null; showTurn(); guide(); backCheck.run() } } // Maps stopped: no more route checks
        contentResolver.registerContentObserver(Settings.System.getUriFor(LIGHTS_KEY), false, lightsWatch)
        readLights()

        val missing = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.RECORD_AUDIO)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)

        Telegram.snapshotUrl = { snapUrl }
        soundCheck() // before the start-up lines: in silent mode they'd play to nobody
        if (!started) { started = true; openStart(Process.getStartElapsedRealtime(), "cold boot"); runStartup(); if (Build.VERSION.SDK_INT >= 30) exitReasons() } // t0 = process start
        else if (replaced != null && SystemClock.elapsedRealtime() < greetBy) {
            // The player swapped in a second cockpit (boot or wake) before the greeting was heard: this one says it.
            startedAt = greetBy - 60_000
            ui.postDelayed({ if (!needsSetup()) greetAndAsk() }, 3000)
        }
        if (replaced != null && startT0 != 0L) { watchDraw(); ui.post(startWatch) } // a replacement cockpit carries on with the open start
        getSystemService(ConnectivityManager::class.java).run {
            registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), wifiWatch, ui)
            registerDefaultNetworkCallback(netWatch, ui)
        }
        // Cold start (tasks/coldstart.md 1): behind the logo the first tick waits for the first frame; otherwise at once.
        if (startup.visibility == View.VISIBLE) root.post(tick) else ui.post(tick)
        // Live map (lessons.md 2026-12-22): never inflated. Made once the start-up greeting ends (finished) or 8 s after the
        // first frame, whichever comes first, so Play services start neither in cold start nor over the greeting.
        root.post { ui.postDelayed(makeMap, 8000) }
        // The speech model loads after the greeting or at 8 s, whichever comes first (first run: unpacked to filesDir once, about 70 MB).
        ui.postDelayed(loadEars, 8000)
    }

    /**
     * Why the last processes ended (Part 8b): a crash, native crash, ANR or low-memory kill since the last start, one plain
     * line each to HQ › System (never the description or trace: they can hold app text). The first start only sets the mark.
     */
    @android.annotation.TargetApi(30)
    private fun exitReasons() {
        if (!prefs.getBoolean("exit_reasons", true)) return
        val app = applicationContext
        Thread {
            val list = try { app.getSystemService(android.app.ActivityManager::class.java).getHistoricalProcessExitReasons(app.packageName, 0, 16) } catch (e: Exception) { emptyList() }
            val since = prefs.getLong("exit_at", -1L)
            val f = SimpleDateFormat("d MMM HH:mm", Locale.UK)
            if (since >= 0) list.filter { it.timestamp > since }.sortedBy { it.timestamp }.forEach { e ->
                Exits.what(e.reason)?.let { Telegram.send(app, "${callSign(app)} stopped with $it at ${f.format(Date(e.timestamp))}.", "System"); Log.i(TAG, "exit: $it") }
            }
            prefs.edit().putLong("exit_at", maxOf(since, list.maxOfOrNull { it.timestamp } ?: 0L)).apply()
        }.start()
    }

    /** Loads the offline voice if it isn't resident yet (Ears.load is a no-op then), on a background-priority thread. */
    private val loadEars = Runnable { Ears.load(this) { runOnUiThread { startMark("voice"); refreshIdentity(); voiceLoaded() } } }

    override fun onResume() {
        super.onResume()
        // Started while visible (Android 11 rule) so GPS and the mic keep working under CarPlay.
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
            try { startForegroundService(Intent(this, CopilotService::class.java)) } catch (e: Exception) { Log.w(TAG, "service: $e") }
        resumed = true; mapView?.onResume()
        applyMap() // a night_map switch flipped in System takes effect on return
        bringBack.cancel() // the driver came back himself
        if (prefs.getBoolean("jank_watch", true)) { frameAt = 0L; android.view.Choreographer.getInstance().run { removeFrameCallback(frames); postFrameCallback(frames) } }
        lockWifi()
        phoneLinkAt = 0L
        if (ttsReady) applyVoice(tts, this) // picked in System › Co-pilot voice
        refreshIdentity()
        startGps()
        watchMedia()
        showTurn()
        Thread {
            val link = findPhoneLink(packageManager)
            runOnUiThread {
                phoneLink = link?.let { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
            }
        }.start()
    }

    // The co-pilot pill shows whenever no Aqua One screen is visible (CarPlay, Maps, any app); see tick.
    override fun onStart() { super.onStart(); ownScreens++; mapStarted = true; mapView?.onStart() }
    override fun onStop() { ownScreens--; mapStarted = false; mapView?.onStop(); super.onStop() }
    override fun onPause() { closeLive("left the cockpit"); resumed = false; mapView?.onPause(); android.view.Choreographer.getInstance().removeFrameCallback(frames); super.onPause() }

    /** Part 3 jank meter (System › Features › Jank meter): every frame callback while resumed; no allocation per frame. */
    private val jank = Jank()
    private var frameAt = 0L
    private val frames = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(t: Long) {
            if (frameAt > 0) jank.frame((t - frameAt) / 1_000_000, kmh >= MOVING_KMH, SystemClock.elapsedRealtime())
            // While Road View draws, the speed number's thread has its own guard too (the Road View jank guard).
            val rv = roadView
            if (frameAt > 0 && rv != null && roadBox?.visibility == View.VISIBLE && SystemClock.elapsedRealtime() - rv.drewAt < 100 &&
                mainGuard.frame((t - frameAt) / 1e6)) roadJank("main", mainGuard.pct)
            frameAt = t
            android.view.Choreographer.getInstance().postFrameCallback(this)
        }
    }

    /** Every touch on the cockpit is stamped: a line that comes within 2 s was asked for (the 60 s no-repeat rule spares it). */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) lastTouchAt = SystemClock.elapsedRealtime()
        return super.dispatchTouchEvent(ev)
    }

    private var wifiLocks = emptyList<WifiManager.WifiLock>()
    private var wifiMode = "none" // what the platform last let us hold: "low latency + high perf"

    /**
     * Part 1: Wi-Fi locks taken when the cockpit resumes or the car comes on with the screen on, kept while Maps or CarPlay is in front (the
     * link runs while driving), released at ACC off and onDestroy. Both are
     * taken: low latency (API 29+) and high perf (the fallback). Logged: which the platform let us hold; isHeld is all the
     * API tells, so whether the radio really runs in low-latency mode is [UNVERIFIED] on the player.
     */
    private fun lockWifi() {
        if (wifiLocks.isNotEmpty() || !prefs.getBoolean("wifi_lock", true) || !getSystemService(PowerManager::class.java).isInteractive) return
        val wm = applicationContext.getSystemService(WifiManager::class.java) ?: return
        @Suppress("DEPRECATION") // HIGH_PERF: deprecated from API 34, the fallback below API 29 and beside low latency
        val modes = listOfNotNull(if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY to "low latency" else null,
            WifiManager.WIFI_MODE_FULL_HIGH_PERF to "high perf")
        wifiLocks = modes.mapNotNull { (m, n) ->
            try { wm.createWifiLock(m, "AquaOne:$n").apply { setReferenceCounted(false); acquire() } } catch (e: Exception) { Log.i(TAG, "wifi lock $n refused: ${e.javaClass.simpleName}"); null }
        }
        wifiMode = modes.zip(wifiLocks).filter { it.second.isHeld }.joinToString(" + ") { it.first.second }.ifEmpty { "none" }
        wifiLock = "$wifiMode, held"
        Log.i(TAG, "wifi lock: $wifiMode (API ${Build.VERSION.SDK_INT})")
    }

    private fun unlockWifi() {
        if (wifiLocks.isEmpty()) return
        wifiLocks.forEach { try { it.release() } catch (e: Exception) { } }
        wifiLocks = emptyList(); wifiLock = "$wifiMode, released (ACC off)" // the accepted mode stays readable from System
        Log.i(TAG, "wifi lock: released")
    }

    // The MapView's lifecycle by hand (no AndroidX lifecycle owner here); it exists only after the greeting or 8 s after the first frame.
    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        mapView?.let { v -> out.putBundle("map", Bundle().also { v.onSaveInstanceState(it) }) }
    }
    @Deprecated("Activity.onLowMemory") override fun onLowMemory() { super.onLowMemory(); mapView?.onLowMemory() }

    override fun onDestroy() {
        hideAnnounce() // its bar animators repeat forever otherwise
        roadView?.release()
        if (current?.get() === this) { // a newer cockpit owns the shared pill and hooks otherwise
            current = null
            bubble.hide()
            CarListener.onChange = null
            Telegram.snapshotUrl = { null }
        }
        ui.removeCallbacksAndMessages(null)
        focus?.let { audio.abandonAudioFocusRequest(it) }; focus = null // the 400 ms abandon was just removed
        unregisterReceiver(power)
        getSystemService(ConnectivityManager::class.java).run { unregisterNetworkCallback(wifiWatch); unregisterNetworkCallback(netWatch) }
        contentResolver.unregisterContentObserver(lightsWatch)
        media?.unregisterCallback(mediaCallback)
        getSystemService(LocationManager::class.java).run {
            if (gpsOn) { removeUpdates(gps); unregisterGnssStatusCallback(gnss) }
            removeUpdates(net); removeUpdates(passive); removeUpdates(fused); removeNmeaListener(nmea)
        }
        getSystemService(BluetoothManager::class.java)?.adapter?.let { bt -> btProxies.forEach { (p, proxy) -> bt.closeProfileProxy(p, proxy) } }
        Ears.stop()
        carSpeed.stop()
        link.stop(); pixelDown(); unlockWifi(); probeThread.quitSafely()
        unregisterReceiver(naviSpeed)
        mapView?.onDestroy()
        tts.shutdown()
        super.onDestroy()
    }

    // A launcher's root must not finish on Back, or the start-up sequence would replay.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && mapFull) { closeMap(); return true } // Back leaves the full-screen map first
        return keyCode == KeyEvent.KEYCODE_BACK || super.onKeyDown(keyCode, event)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        startGps()
    }

    /**
     * Starts TTS. At boot the engine can still be starting, so a failed init retries every 3 s (10 tries); before,
     * the welcome briefing then waited forever. en-GB falls back to en-US, then the player's language, when its data is missing.
     */
    private fun initTts(attempt: Int) {
        voiceState = "starting (try $attempt)"
        tts = TextToSpeech(this, { status ->
            if (status == TextToSpeech.SUCCESS) {
                val lang = listOf(Locale.UK, Locale.US, Locale.getDefault()).firstOrNull { tts.setLanguage(it) >= TextToSpeech.LANG_AVAILABLE }
                applyVoice(tts, this)
                tts.setAudioAttributes(speechAttrs)
                ttsReady = true
                voiceState = "ready, ${tts.defaultEngine}, ${lang?.toLanguageTag() ?: "no language data"}"
                startMark("tts")
                if (!listening && speaking == null) setDot(Dot.IDLE) // the voice dot may turn green
                pump() // anything queued while the engine started
            } else {
                Log.w(TAG, "TTS init failed: $status (try $attempt)")
                voiceState = "failed to start ($status), try $attempt of 10"
                tts.shutdown()
                if (attempt < 10 && !isDestroyed) ui.postDelayed({ initTts(attempt + 1) }, 3000)
            }
        }, GOOGLE_TTS) // Google's engine carries the female en-GB voices; falls back to the default engine
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = runOnUiThread { setDot(Dot.SPEAKING) }
            override fun onDone(id: String?) = runOnUiThread { finished(id, completed = true) }
            // tts.stop() and a QUEUE_FLUSH land here; a replaced line's uid no longer matches, so it changes nothing.
            override fun onStop(id: String?, interrupted: Boolean) = runOnUiThread { finished(id, completed = false) }
            override fun onError(id: String?, code: Int) = runOnUiThread { voiceState = "speak error $code"; Log.w(TAG, "TTS error $code"); finished(id, completed = false) }
            @Deprecated("Required by the abstract class")
            override fun onError(id: String?) = runOnUiThread { finished(id, completed = false) }
        })
    }

    // ---- Start-up sequence ------------------------------------------------------------------

    private fun runStartup() {
        Log.i(TAG, "start-up sequence")
        startedAt = SystemClock.elapsedRealtime()
        nightOverride = null // the cabin-lights toggle lasts until the next start
        moveStartAt = 0L
        greetBy = startedAt + 60_000 // owed until heard (finished) or a minute has passed
        gpsWarned = false
        Telegram.send(this, "${callSign(this)} is on." + (lastLoc?.let { " " + mapLink(it) } ?: ""))
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (h >= 23 || h < 5) Telegram.send(this, "Started at night, ${timeNow()}." + (lastLoc?.let { " " + mapLink(it) } ?: ""), "Alerts")
        reportVersionAndCrash()
        ui.removeCallbacks(revealCar)
        if (kmh >= MOVING_KMH) { // never animate while moving
            startup.visibility = View.GONE
            if (!needsSetup()) greetAndAsk()
            return
        }
        startup.animate().cancel()
        startup.visibility = View.VISIBLE
        startup.alpha = 1f
        mark.alpha = 0f
        markLine.scaleX = 0f
        startMark("logo")
        // 1.2 s in all (0.8.3): 0.7 s in, held to 0.9 s, 0.3 s out. A tap skips it.
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 700
            addUpdateListener {
                val f = it.animatedValue as Float
                mark.alpha = f
                mark.letterSpacing = 0.9f - 0.5f * f
                markLine.scaleX = f
            }
            start()
        }
        ui.postDelayed({ if (!needsSetup()) greetAndAsk() }, 3000) // TTS is up by then; waits up to 15 s more for the iPhone
        ui.postDelayed(revealCar, 900)
    }

    private val revealCar = Runnable {
        startup.animate().alpha(0f).setDuration(300).withEndAction {
            startup.visibility = View.GONE
            stage.spin()
        }.start()
    }

    /** "status" and the Mini App's Read the briefing: time, weather, GPS, Telegram, today, the next reminder. */
    private fun preflight(): String {
        val lines = mutableListOf("${greetWord()}. It's ${timeNow()}.")
        weatherLine?.let { lines += it }
        lines += gpsWords().replaceFirstChar { it.uppercase() } + "."
        if (Telegram.linked(this)) lines += "Telegram is connected."
        if (todayMetres >= 500) lines += "You've driven ${String.format(Locale.UK, "%.0f", todayMetres / 1000f)} kilometres today."
        Logbook.nextReminder(this, withinDays = 14, withinKm = 500)?.let { lines += "Reminder: $it." }
        lines += "All systems go."
        return lines.joinToString(" ")
    }

    /**
     * Start-up voice, under 8 s: the greeting, at most one useful line, then "Where to?" only when the offline
     * voice can hear the answer. The name is used only when the owner's phone is the connected Bluetooth device.
     */
    /**
     * The iPhone takes 5 to 20 s to reconnect over Bluetooth after the car starts, so the greeting waits up to 15 s
     * for it (so the systems check can report the phone; the name is always said), then gives the pilot-style briefing.
     */
    private fun greetAndAsk() {
        val deadline = SystemClock.elapsedRealtime() + 20_000 // the iPhone reconnects 5-20 s after ACC on
        fun go() {
            if (isDestroyed) return
            if (!phoneUp && kmh < MOVING_KMH && SystemClock.elapsedRealtime() < deadline) { ui.postDelayed({ go() }, 500); return }
            val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val ask = Ears.ready && mic && kmh < MOVING_KMH // never open the mic for a question while moving
            askWhenReady = !ask && mic && !Ears.state.startsWith("failed") // the model is still loading: ask once it's in
            if (sinhala()) speak(Sinhala.SEAT_BELT, safety = true) // a whole line, so the Sinhala voice says it (first: safety)
            speak(briefing(ask), id = if (ask) ASK else GREET)
        }
        go()
    }

    /**
     * Pilot-style start-up briefing, real values only: greeting and time, a systems check (GPS, voice, Telegram,
     * phone), any problem, Uvin's voice notes, the weather, today and the last trip, the next reminder, all systems go.
     */
    private fun briefing(ask: Boolean): String {
        val name = prefs.getString("name", "").orEmpty()
        val phone = phoneUp // the probe's last read: no binder call on the main thread
        val lines = mutableListOf(
            // Uvin's rule (2026-12-02): the greeting always says the owner's name, phone connected or not.
            (if (name.isNotBlank()) "${greetWord()}, $name." else "${greetWord()}.") + " Welcome aboard IAMUVIN Airlines, flight ${spokenFlight()}. It's ${timeNow()}.",
            "${callSign(this)} systems check. " + listOfNotNull(
                gpsWords(),
                if (Ears.ready) "voice control online" else if (Ears.state.startsWith("failed")) null else "voice control starting",
                if (!Telegram.linked(this)) null else if (online) "Telegram connected" else "Telegram offline, messages will wait",
                if (phone) "your iPhone is connected" else null,
            ).joinToString(", ") + ".")
        usefulLine()?.let { lines += it } // a real problem first, then any voice notes (cleared once spoken)
        weatherLine?.takeIf { System.currentTimeMillis() - prefs.getLong("wx_at", 0L) < 2 * 3600_000L } // never old weather as current
            ?.let { w -> if (lines.none { it == w }) lines += w }
        if (todayMetres >= 500) (todayMetres / 1000f).roundToInt().coerceAtLeast(1).let { k -> lines += "Today: $k kilometre${if (k == 1) "" else "s"} so far." }
        Logbook.nextReminder(this, withinDays = 14, withinKm = 500)?.let { r -> if (lines.none { it.contains(r) }) lines += "Reminder: $r." }
        if (!sinhala()) lines += Sinhala.SEAT_BELT // every start, as on a flight (Uvin, 2026-12-21); in Sinhala it's its own line (greetAndAsk)
        lines += if (!ask) "All systems go." else guessDest()?.let { "All systems go. ${it.replaceFirstChar { c -> c.titlecase(Locale.UK) }}?" } ?: "All systems go. Where to?"
        return lines.joinToString(" ")
    }

    /** The greeting went out before the model loaded: ask now, unless the car is already moving or something else spoke. */
    private fun voiceLoaded() {
        if (!askWhenReady || isDestroyed || !Ears.ready) return
        if (speaking?.id == GREET || lines.any { it.id == GREET }) return // the briefing is playing or queued: finished() asks
        askWhenReady = false
        if (kmh < MOVING_KMH && !listening && SystemClock.elapsedRealtime() - startedAt < 90_000) speak("Where to?", id = ASK)
    }

    /** One line: a real problem first, then a Telegram voice note, a due reminder, or the weather. */
    private fun usefulLine(): String? {
        val problem = when {
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED -> "Location is off, so speed can't show."
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> "The microphone is off."
            Ears.state.startsWith("failed") -> "Voice commands aren't available."
            else -> null
        }
        // A voice note is Uvin's own message: always read, after a problem line if there is one. Cleared in onDone.
        val notes = Logbook.peekNotes(this)
        notesRead = notes.size
        val note = notes.takeIf { it.isNotEmpty() }?.let { n -> "Voice note: " + n.joinToString(" ") { it.trimEnd('.', '!', '?') + "." }.take(160) }
        if (problem != null || note != null) return listOfNotNull(problem, note).joinToString(" ")
        Logbook.nextReminder(this, withinDays = 14, withinKm = 500)?.let { return "Reminder: $it." }
        return weatherLine
    }

    private fun greetWord(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return if (h < 12) "Good morning" else if (h < 17) "Good afternoon" else "Good evening"
    }

    private fun timeNow(): String =
        SimpleDateFormat(if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm a", Locale.US).format(Date())

    // ---- Tick: clock, glance, night, setup ------------------------------------------------

    private val dateFmt = SimpleDateFormat("EEEE | d MMMM yyyy", Locale.UK) // made once: the tick runs every second
    private val tick = object : Runnable {
        override fun run() {
            val now = Date()
            // The design's clock: "5:45" large with a small "pm"; 24-hour players show "17:45" alone.
            val t = timeNow()
            val hhmm = t.substringBefore(' ')
            if (clock.text.toString() != hhmm) clock.text = proportionalColon(hhmm)
            setText(ampm, t.substringAfter(' ', "").lowercase(Locale.UK))
            val d = dateFmt.format(now)
            if (date.text.toString() != d) date.text = d
            refreshGreeting()
            val el = SystemClock.elapsedRealtime()
            // No fresh reading: "—", never a made-up 0. Fused (Wi-Fi positioning on this player, whose GPS chip reports
            // nothing) arrives about every 10 s, so its reading holds 12 s; GPS, NMEA and the car hold 3 s.
            // The iPhone's points (Telegram live location) come every few seconds: 15 s.
            if (speedKnown && el - speedAt > when (speedSource) { "fused" -> 20_000; "iPhone" -> 15_000; else -> 3000 }) speedUnknown()
            // A long gap is a stop only if the last real reading was slow; a fast car losing its source stays moving (fails closed).
            // ...but never for more than 5 minutes: a parked phone sends nothing, and the car must not stay "moving" overnight.
            if (!speedKnown && kmh > 0f && el - speedAt > (if (kmh < 20f) 60_000L else 300_000L)) { kmh = 0f; stage.moving = false; gauge.setSpeed(0f); gaugeBig.setSpeed(0f); updateGlance() }
            if (zeroUntil != 0L && !speedKnown && el > zeroUntil) { zeroUntil = 0L; speedUnknown() } // the wake's cached 0: "—" without a reading
            if (clockFix != 0L && System.currentTimeMillis() >= BuildConfig.BUILD_TIME) clockFix = 0L // network time set the clock
            if (naviShownAt > 0 && !speedKnown && el - naviShownAt > 3000) { naviShownAt = 0; speedUnknown(); gauge.setSpeed(0f); gaugeBig.setSpeed(0f) } // broadcast stopped: back to "—", display-only, no held needle
            driveSecond(el)
            // The chip itself, not "any speed": a Wi-Fi or iPhone speed must not hide a dead GPS from the owner.
            if (!gpsWarned && gpsChipAt < startedAt && startedAt > 0 && el - startedAt >= 120_000 && !needsSetup()) {
                gpsWarned = true
                Logbook.gpsLog(this@MainActivity, "no fix after 2 min: ${MainActivity.gpsSignal}")
                // 2026-12-02: after days of sleep-only uptime the GNSS driver can wedge (no status at all); a restart wakes it.
                val days = SystemClock.elapsedRealtime() / 86_400_000L
                val stuck = gnssSeenAt == 0L && days >= 1
                if (stuck && System.currentTimeMillis() - prefs.getLong("gps_note_at", 0L) > 7 * 86_400_000L) { // the HQ note: once a week
                    prefs.edit().putLong("gps_note_at", System.currentTimeMillis()).apply()
                    Telegram.send(this@MainActivity, "The GPS hasn't reported once since start, after $days days without a restart. Restart the player (power › Restart) to wake it.", "System")
                }
                // The Pixel is the primary fix source: while it gives fixes, the player's own GPS is never spoken about.
                if (el - pixelAt > 10_000) speak(when {
                    stuck -> "The GPS isn't responding. Restart the player to wake it."
                    speedKnown -> "The car's GPS has no fix. ${gpsWords().replaceFirstChar { it.uppercase() }}." // speed is showing from another source
                    satsInView == 0 || cn0 in 1f..25f -> "The GPS signal is very weak. The GPS antenna may be loose or covered."
                    else -> "No GPS fix yet. Speed shows once the sky is clear."
                })
            }
            breakCheck(el)
            val px = btProxies.toList(); val dot = prefs.getBoolean("conn_dot", true)
            probe.removeCallbacksAndMessages(null); probe.post { probeNow(px, dot) } // binder reads off the main thread (one waiting at most); the tick reads the last results
            updateGlance()
            applyNight()
            updateStatus()
            // Channel and key: in the fragment only. Rebuilt for each 10 s Telegram round (its only reader), not every second.
            if (snapUrl == null || ticks % 10 == 9) snapUrl = MINI_APP + snapshot() + Live.fragment(this@MainActivity)
            if (clockOk()) Live.tick(this@MainActivity, kmh >= MOVING_KMH, online) { snapJson().toString() } // never a snapshot stamped 1970
            pixelSync(el)
            if (ownScreens == 0) { bubble.setSpeed(if (speedKnown) kmh else null); bubble.show() } else bubble.hide() // any Aqua One screen hides it
            if (kmh < MOVING_KMH) {
                if (stoppedSince == 0L) stoppedSince = SystemClock.elapsedRealtime()
                else if (Logbook.tripRunning(this@MainActivity) && SystemClock.elapsedRealtime() - stoppedSince >= 10 * 60_000) endTrip()
            } else stoppedSince = 0L
            // Cinema (B2): YouTube opened parked, then 8 km/h for 3 s → pause it and bring the cockpit back. kmh fails closed.
            if (cinemaGuard.feed(kmh, el)) cinemaStop()
            if (speaking == null && lines.isNotEmpty()) pump() // what waited (a call, the mic): chat still waiting at 8 s is dropped, so a long call drops it
            if (ticks % 60 == 59) refreshDests() // the ranking moves with the time of day
            if (++ticks % 10 == 0) {
                updateHq(); pollTelegram(); saveToday(); soundCheck()
                jankLine = if (jank.pct < 0) "measuring (a minute)" else String.format(Locale.UK, "%.1f%% of frames over 34 ms in the last minute, %s while moving (target under 1%%)",
                    jank.pct, if (jank.movingPct < 0) "none" else String.format(Locale.UK, "%.1f%%", jank.movingPct))
                if (prefs.getBoolean("vision_live", false)) Log.i(TAG, "vision: $visionLine") // rates and drops only, never an object
                if (prefs.getBoolean("road_view", false) || roadState.startsWith("switched off")) Log.i(TAG, "road view: state $roadState")
                // Drive diagnosis over adb (no location): which source carries the speed, and the signal.
                Log.i(TAG, "speed ${speed.text} from $speedSource, known $speedKnown, sats $satsUsed/$satsInView, ${cn0.toInt()} dB-Hz · $speedSeen")
            }
            if (needsSetup() && setupDialog == null && startup.visibility == View.GONE && kmh < MOVING_KMH) {
                setupDialog = showSetup(this@MainActivity, first = true) {
                    setupDialog = null
                    refreshIdentity()
                    greetAndAsk()
                }
            }
            ui.postDelayed(this, 1000)
        }
    }

    /** Tabular digits keep the clock still, but a tabular colon reads "10 : 18"; set the colon proportional. */
    private fun proportionalColon(t: String): CharSequence = android.text.SpannableString(t).apply {
        val i = t.indexOf(':')
        if (i >= 0) setSpan(object : android.text.style.MetricAffectingSpan() {
            override fun updateMeasureState(p: android.text.TextPaint) { p.fontFeatureSettings = null }
            override fun updateDrawState(p: android.text.TextPaint) { p.fontFeatureSettings = null }
        }, i, i + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun needsSetup() = !prefs.contains("name")

    private fun refreshIdentity() {
        val p = prefs.getString("plate", "").orEmpty()
        plate.text = listOf("Aqua", p, "Hybrid").filter { it.isNotBlank() }.joinToString(" · ")
        val name = prefs.getString("name", "").orEmpty().trim()
        avatar.text = name.filter { it.isLetter() }.take(2).uppercase(Locale.UK).ifEmpty { "UV" }
        avatar.contentDescription = name.ifEmpty { "Owner" }
        // The flight number comes from the plate set up on this car (CLAUDE.md rule 8: no personal data in the APK).
        findViewById<TextView>(R.id.flightNo).text = flightNo()
        listOf(R.id.passHead, R.id.progressHead).forEach { findViewById<TextView>(it).text = "IAMUVIN AIRLINES · ${flightNo()}" }
        hint.text = when {
            listening -> "Listening…"
            soundState.startsWith("muted") -> "Sound off: press volume up"
            Ears.ready -> "Ask Captain Aqua"
            Ears.state.startsWith("failed") -> "Voice off"
            else -> "Loading…"
        }
        if (!listening && speaking == null) setDot(Dot.IDLE) // the voice dot: grey until ready, then green
        refreshGreeting()
    }

    private fun refreshGreeting() {
        val name = prefs.getString("name", "").orEmpty()
        val g = if (name.isBlank()) greetWord() else "${greetWord()}, $name"
        if (greeting.text.toString() != g) greeting.text = g
    }

    private fun updateGlance() {
        val now = SystemClock.elapsedRealtime()
        if (kmh >= 10) {
            slowSince = 0
            setGlance(true)
        } else if (kmh < MOVING_KMH) {
            if (slowSince == 0L) slowSince = now
            if (now - slowSince >= 5000) setGlance(false)
        } else slowSince = 0
    }

    private fun setGlance(on: Boolean) {
        if (glance == on) return
        glance = on
        if (!on) previewFlight = false
        showScreen(on || previewFlight)
    }

    /** Boarding (parked) or In flight (moving, or picked on the rail): swapped instantly, never animated (rule 5). */
    private fun showScreen(flying: Boolean) {
        val f = flying || glance
        boarding.visibility = if (f) View.GONE else View.VISIBLE
        flight.visibility = if (f) View.VISIBLE else View.GONE
        date.visibility = if (f) View.GONE else View.VISIBLE
        listOf(cabinLights, bell, avatar).forEach { it.visibility = if (f) View.GONE else View.VISIBLE }
        flightBadge.visibility = if (f) View.VISIBLE else View.GONE
        railHome.background = if (f) null else getDrawable(R.drawable.bg_rail_sel)
        railFlight.background = if (f) getDrawable(R.drawable.bg_rail_sel) else null
        if (glance) hideAnnounce()
        ui.post { placeMap(); placeRoad() }
    }

    private fun readLights() { lightsKey = Settings.System.getInt(contentResolver, LIGHTS_KEY, -1) }

    /** Headlights (HARDWARE.md › Results) drive night; the 18:15 to 06:15 clock rule only when the key is missing. */
    private fun applyNight() {
        val c = Calendar.getInstance()
        val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        // Auto from the headlights (else the clock); the cabin-lights toggle overrides it until the next start.
        val n = nightOverride ?: if (lightsKey == -1) m >= 18 * 60 + 15 || m < 6 * 60 + 15 else lightsKey == 1
        if (n == night) return
        night = n
        val hi = getColor(if (n) R.color.amber else R.color.text)
        listOf(greeting, clock, ampm).forEach { it.setTextColor(hi) }
        nightBtn.setBackgroundResource(if (n) R.drawable.bg_toggle_on else R.drawable.bg_toggle_off)
        dayBtn.setBackgroundResource(if (n) R.drawable.bg_toggle_off else R.drawable.bg_toggle_on)
        nightBtn.imageTintList = ColorStateList.valueOf(if (n) 0xFF13254F.toInt() else 0xFFFFFFFF.toInt())
        dayBtn.imageTintList = ColorStateList.valueOf(if (n) 0xFFFFFFFF.toInt() else 0xFF13254F.toInt())
        nightBtn.isSelected = n
        dayBtn.isSelected = !n
        stage.lights = n
        applyMap()
    }

    // ---- GPS and weather ----------------------------------------------------------------------

    /** Satellite-grade fixes from any source: the GPS chip itself, or Play services' fused fix when it's sharp. */
    /** The iPhone's GPS through Telegram live location: (server time s, lat, lon), the last 30 s. */
    private val phonePts = ArrayDeque<Triple<Long, Double, Double>>()
    @Volatile private var phoneAt = 0L // elapsedRealtime of the last iPhone point
    private var phoneSeenAt = 0L // wall clock, for the car-off reminder

    private fun onPhoneFix(loc: JSONObject, sec: Long) {
        val la = loc.optDouble("latitude", Double.NaN)
        val lo = loc.optDouble("longitude", Double.NaN)
        if (la.isNaN() || lo.isNaN()) return
        // A backlog replayed after a restart is not where the car is now (2 min: the clock syncs only online).
        if (kotlin.math.abs(System.currentTimeMillis() / 1000 - sec) > 120) return
        if (phonePts.lastOrNull()?.let { it.first >= sec && it.second == la && it.third == lo } == true) return // a repeat
        if (System.currentTimeMillis() - phoneSeenAt > 30 * 60_000L) {
            Log.i(TAG, "iPhone live location started")
            Telegram.send(this, "Using your iPhone's GPS for speed and distance. Tap Stop Sharing when you park.")
        }
        phonePts.addLast(Triple(sec, la, lo))
        while (phonePts.size > 1 && sec - phonePts.first().first > 30) phonePts.removeFirst()
        phoneAt = SystemClock.elapsedRealtime()
        phoneSeenAt = System.currentTimeMillis()
        val l = Location(IPHONE).apply {
            latitude = la
            longitude = lo
            time = sec * 1000
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            accuracy = loc.optDouble("horizontal_accuracy", 10.0).toFloat()
            if (loc.has("heading")) bearing = loc.optInt("heading").toFloat()
            phoneSpeed(phonePts)?.let { speed = it }
        }
        onFix(l)
    }

    /** What the GPS really is, for the briefing, status and /status: the chip, else which other source carries speed. */
    private fun gpsWords(): String {
        val el = SystemClock.elapsedRealtime()
        return when {
            el - gpsChipAt < 5000 -> "GPS locked"
            speedKnown && speedSource == "iPhone" -> "speed from your iPhone's GPS"
            speedKnown && speedSource == "Pixel" -> "speed from the Pixel's GPS"
            speedKnown && speedSource == "headunit" -> "speed from the head unit's GPS"
            speedKnown && speedSource in CAR_ORDER -> "speed from the car"
            speedKnown && speedSource == "fused" -> "no GPS, speed is a Wi-Fi estimate"
            satsInView == 0 && el - startedAt > 120_000 -> "no GPS satellites, check the antenna"
            satsInView == 0 -> "GPS searching"
            else -> "GPS acquiring, $satsInView satellites"
        }
    }
    private var gpsChipAt = -1L // elapsedRealtime of the last fix from the GPS chip itself

    private fun satFix(l: Location) = l.provider == LocationManager.GPS_PROVIDER ||
        (l.provider == FUSED && l.hasAccuracy() && l.accuracy <= 25f) ||
        (l.provider == IPHONE && l.hasAccuracy() && l.accuracy <= 50f) ||
        (l.provider == PIXEL && l.hasAccuracy() && l.accuracy <= 50f)

    /**
     * Every satellite fix, whichever listener delivered it (gps, passive or fused), lands here once. Speed is the
     * fix's own Doppler speed, else derived from the last fix (distance / time) when the chip leaves it out.
     */
    private fun onFix(l: Location) {
        if (!satFix(l)) {
            if (!sourceSeen.containsKey("${l.provider}-rejected")) Log.i(TAG, "gps: first ${l.provider} fix rejected, ±${l.accuracy.roundToInt()} m")
            seen("${l.provider}-rejected", null) // diagnostics: silent and rejected differ
            // A coarse Pixel fix is still where the car is, as net's are: a position only (the snap, the map), never speed,
            // distance, trips or a saved place, and only while no accepted fix came for 10 s. Without it a Pixel indoors or
            // just woken left the car with no position until the player's own GPS chip got a fix (minutes, HARDWARE.md).
            if (l.provider == PIXEL && SystemClock.elapsedRealtime() - fixAt >= 10_000) lastLoc = l
            return
        }
        val prev = lastLoc
        // The iPhone's GPS beats Wi-Fi positioning: while its points arrive, fused fixes are only counted, never shown.
        @Suppress("DEPRECATION") // isMock() is API 31; the player is API 30
        if (l.isFromMockProvider) return // our own Pixel fixes, fed back to Android for Google Maps: already counted
        // A Pixel fix under 3 s old beats every other position (docs/LINK.md); the rest are only counted meanwhile.
        if (l.provider != PIXEL && SystemClock.elapsedRealtime() - pixelAt < 3000) return
        if (l.provider == FUSED && SystemClock.elapsedRealtime() - phoneAt < 15_000) return
        if (l.provider == FUSED && SystemClock.elapsedRealtime() - gpsChipAt < 3000) return // the GPS chip beats Wi-Fi too
        // The same fix from two listeners (gps + passive): compare Android's arrival clock, never the chip's timestamp,
        // which some head-unit GPS chips repeat on every fix (that dropped every fix after the first).
        // Pixel fixes can arrive in a burst after a Wi-Fi stall: by arrival time the oldest would win and the newer be
        // dropped (speed seconds old under braking, review 2026-12-21), so they go by the Pixel's own fix time instead.
        if (prev != null && prev.provider == l.provider && l.provider != IPHONE &&
            (if (l.provider == PIXEL) l.time <= prev.time && prev.time - l.time < 10_000 else kotlin.math.abs(l.elapsedRealtimeNanos - prev.elapsedRealtimeNanos) < 100_000_000L)) return
        seen(l.provider ?: "?", if (l.hasSpeed()) l.speed * 3.6f else null)
        if (l.provider == LocationManager.GPS_PROVIDER) gpsChipAt = SystemClock.elapsedRealtime()
        val prevSat = prev != null && satFix(prev)
        val dt = if (prevSat) secsBetween(prev!!, l) else 0f
        val mps = when {
            l.hasSpeed() -> l.speed
            // Derived only between two fixes of the same provider; iPhone speed comes only from phoneSpeed (server times).
            // Not for the Pixel either: its fixes carry GNSS speed, and one without it (Wi-Fi/cell position) over arrival
            // times turned 10–40 m jumps into 36–144 km/h. No spd shows "—" instead.
            prevSat && prev!!.provider == l.provider && l.provider != IPHONE && l.provider != PIXEL && dt in 0.5f..3f -> prev.distanceTo(l) / dt
            else -> null
        }
        if (mps != null && mps * 3.6f > 3f) Logbook.track(this, l, mps * 3.6f, satsUsed) // the GPX route (distance: driveSecond)
        // Not for iPhone points: several arrive in one Telegram round, so arrival times can't give acceleration.
        if (prevSat && prev!!.hasSpeed() && l.hasSpeed() && l.provider != IPHONE && l.provider != PIXEL) tripEvents(prev, l) // the Pixel reports braking itself (imu)
        lastLoc = l
        fixAt = SystemClock.elapsedRealtime()
        startMark("fix")
        // The wall clock is before the build (RTC lost): a GNSS time (the Pixel's or the chip's) stands in until network time.
        if (System.currentTimeMillis() < BuildConfig.BUILD_TIME && l.time >= BuildConfig.BUILD_TIME && l.provider != FUSED) clockFix = l.time - System.currentTimeMillis()
        if (gpsFirstAt == 0L) { gpsFirstAt = fixAt; Logbook.gpsLog(this, "first fix from ${l.provider} after ${(fixAt - startedAt) / 1000} s, ${satsUsed}/${satsInView} sats, ±${l.accuracy.roundToInt()} m") }
        // The stock launcher's rule (HARDWARE.md › Speed): under 1 m/s is standing still, not GPS drift.
        val v = if (mps == null || mps <= 1f) 0f else mps * 3.6f
        if (l.hasBearing() && v > 3) {
            heading = COMPASS[(((l.bearing + 22.5f) / 45f).toInt()) % 8]
            bearing = l.bearing.roundToInt() % 360
        }
        if (mps != null && SystemClock.elapsedRealtime() - carSpeedAt > 2000) { speedSource = when (l.provider) { FUSED -> "fused"; IPHONE -> "iPhone"; PIXEL -> "Pixel"; else -> "GPS" }; onSpeed(v) } // the car's own speed wins while fresh
        watchHazards(l, v)
        watchPotholes(l, v)
        watchUsual(l, v)
        roadCells(l, v)
        watchFloods(l)
        Roads.check(this, l.latitude, l.longitude, kmh >= MOVING_KMH, online) { runOnUiThread { if (!isDestroyed) onRoad() } }
        if (kmh >= MOVING_KMH) Roads.traffic(this, l.latitude, l.longitude, bearing, online) { runOnUiThread { if (!isDestroyed) onRoad() } }
        routeCheck(l)
        offRouteCheck(l)
        if (fixAt - weatherAt > (if (kmh >= MOVING_KMH) WEATHER_DRIVING else WEATHER_EVERY)) fetchWeather()
        followMap(l)
    }

    /** Seconds between two fixes by Android's monotonic arrival clock (the chip's own time can repeat or jump). */
    private fun secsBetween(a: Location, b: Location) = (b.elapsedRealtimeNanos - a.elapsedRealtimeNanos) / 1e9f

    /** Diagnostics: readings per speed source and the last value, so one look while driving shows which source works. */
    private fun seen(src: String, kmh: Float?) {
        val e = sourceSeen.getOrPut(src) { intArrayOf(0, -1) }
        e[0]++
        if (kmh != null) e[1] = kmh.roundToInt()
        speedSeen = sourceSeen.entries.joinToString(" · ") { (k, v) -> "$k ${v[0]}" + (if (v[1] >= 0) " (${v[1]} km/h)" else "") }
    }
    private val sourceSeen = linkedMapOf<String, IntArray>()

    private fun listener(onLoc: (Location) -> Unit) = object : LocationListener {
        override fun onLocationChanged(l: Location) = onLoc(l)
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Required on API < 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private val gps = listener { onFix(it) }
    private val passive = listener { onFix(it) } // fixes other apps asked for (Google Maps navigating), at no cost
    private val fused = listener { onFix(it) }

    /**
     * Speed over ground straight from the GPS chip's NMEA ($xxRMC, knots), used when no Location has arrived for
     * 1.5 s: some head-unit GPS stacks print valid RMC sentences before Android hands out a fix.
     */
    private val nmea = android.location.OnNmeaMessageListener { msg, _ ->
        val k = rmcKmh(msg) ?: return@OnNmeaMessageListener
        nmeaAt = SystemClock.elapsedRealtime()
        ui.post { seen("nmea", k) }
        if (nmeaAt - fixAt > 1500 && nmeaAt - carSpeedAt > 2000 && nmeaAt - pixelAt > 3000) ui.post { speedSource = "GPS"; gpsChipAt = SystemClock.elapsedRealtime(); onSpeed(if (k <= 3.6f) 0f else k) }
    }

    /** Wi-Fi/cell position, used only after 10 s without a GPS fix. Never speed, distance or trips. */
    private val net = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            if (SystemClock.elapsedRealtime() - fixAt < 10_000) return
            lastLoc = l
            if (SystemClock.elapsedRealtime() - weatherAt > WEATHER_EVERY) fetchWeather()
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Required on API < 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    /** A real speed reading: a GPS fix with speed. */
    private fun onSpeed(v: Float) {
        speedKnown = true
        gauge.alpha = 1f
        speedAt = SystemClock.elapsedRealtime()
        kmh = v
        speed.text = v.roundToInt().toString()
        speedBig.text = speed.text
        bubble.setSpeed(v)
        gauge.setSpeed(v)
        gaugeBig.alpha = 1f
        gaugeBig.setSpeed(v)
        val tag = when {
            speedSource == "fused" -> "ESTIMATE" // Wi-Fi positioning, not GPS: say so (data must be honest)
            speedSource == "iPhone" -> "IPHONE GPS"
            speedSource == "Pixel" -> "PIXEL GPS"
            heading.isNotEmpty() -> heading
            else -> null
        }
        unitBig.text = listOfNotNull("KM/H", tag).joinToString(" · ")
        speedLabel.text = listOfNotNull("km/h", if (v < MOVING_KMH) "parked" else tag?.lowercase(Locale.UK)).joinToString(" · ")
        stage.moving = v >= MOVING_KMH
        if (stage.moving) { pulse?.cancel(); keyDialog?.dismiss(); keyDialog = null; hideAnnounce(); hidePin() } // the overlay never covers a moving car's speed // no keyboard while moving (rule 5); a pin is parked only
        mapSpeed.text = speed.text
        colourSpeed(v)
        watchSpeeding(v)
        gauge.setLimit(limit())
        gaugeBig.setLimit(limit())
        updateGlance()
        // The moment the speed shown goes above 0. Posted: the views above have scheduled a frame (its sync barrier holds this
        // message), so the moving number draws before closeLive waits for the decoder (LiveCam.stop, up to 500 ms).
        if (v.roundToInt() > 0 && liveBox != null) ui.post { closeLive("moving") }
    }

    /** No fresh reading for 3 s: show "—", never 0 when the speed isn't known. */
    private fun speedUnknown() {
        speedKnown = false
        closeLive("speed unknown") // the view is parked only, and parked needs a known 0 (LINK.md › Live camera view)
        // kmh and stage.moving keep the last real reading: a GPS dropout under a flyover is not a stop (rule 5 fails closed)
        speed.text = "—" // one dash: unknown, never a made-up 0
        speedBig.text = "—"
        mapSpeed.text = "—"
        bubble.setSpeed(null)
        gauge.alpha = 0.4f // the needle stays where it was, dimmed: a dropout is not a stop
        gaugeBig.alpha = 0.4f
        overSince = 0L
        speedLabel.text = "km/h"
        unitBig.text = "KM/H"
        colourSpeed(null)
    }

    /** The road's legal limit from OpenStreetMap while it's fresh (2 min), else a sign the Pixel read on this road, else the chip. */
    private fun limit() = SpeedLimit.of(chosen, Roads.road?.id, roadLimit(), sign, prefs.getInt("speed_limit", 70))
    private var chosen: Pair<Int, Long?>? = null // a limit Uvin set (chip, voice, Pixel, Telegram) and the OSM way it was set on
    private var sign: Pair<Int, Long?>? = null // a Pixel sign limit (0.10) and the OSM way it was read on

    private fun roadLimit() = Roads.road?.takeIf { System.currentTimeMillis() - it.at < 120_000 }?.limit

    /** A new road answer: the limit and its chips, the road line, and traffic callouts (each said once). */
    private fun onRoad() {
        if (sign != null && sign?.second != Roads.road?.id) sign = null // a new road: the sign was for the last one
        showLimit()
        if (speedKnown) colourSpeed(kmh)
        val now = SystemClock.elapsedRealtime()
        Roads.incident?.takeIf { kmh >= MOVING_KMH && it.metres <= 3000 && saidIncidents.add(it.id) }?.let { inc ->
            val where = if (inc.metres < 1000) "${(inc.metres + 50) / 100 * 100} metres" else "${String.format(Locale.UK, "%.1f", inc.metres / 1000f)} kilometres"
            val delay = if (inc.delaySec >= 120) ", about ${inc.delaySec / 60} minutes of delay" else ""
            speak("${inc.text} ahead in $where${inc.road?.let { " on $it" }.orEmpty()}$delay.")
            trafficSaidAt = now
            return
        }
        val t = Roads.traffic?.takeIf { System.currentTimeMillis() - it.at < 120_000 } ?: return
        if (kmh < MOVING_KMH || now - trafficSaidAt < 5 * 60_000) return
        when {
            t.closed -> { trafficSaidAt = now; speak("The road ahead is reported closed.") }
            t.freeKmh >= 30 && t.kmh < t.freeKmh * 0.6 -> {
                trafficSaidAt = now
                speak("Slow traffic here: ${t.kmh} kilometres an hour, usually ${t.freeKmh}.")
            }
        }
    }

    /** On demand: the OpenStreetMap road when it has a name (better than TomTom in Sri Lanka), else TomTom Reverse Geocoding. */
    private fun whatRoad() {
        val l = lastLoc
        val osm = Roads.road?.takeIf { System.currentTimeMillis() - it.at < 120_000 && (it.name != null || it.ref != null) }
        if (osm == null) pixelRoad?.takeIf { SystemClock.elapsedRealtime() - pixelRoadAt < 60_000 }?.let { speak("This is $it."); return }
        if (osm != null || l == null || !online || !Vault.has(this, "tomtom_key")) { speak(osmRoadLine()); return }
        Thread {
            val r = try { Roads.reverse(this, l.latitude, l.longitude) } catch (e: Exception) { null }
            runOnUiThread {
                if (r == null || (r.name == null && r.ref == null)) speak(osmRoadLine())
                else speak(listOfNotNull(r.name?.let { "This is $it" } ?: "This is the ${r.ref}", r.limit?.let { "the limit is $it" }).joinToString(", ") + ".")
            }
        }.start()
    }

    /** The road as OpenStreetMap has it, for "what road is this" when TomTom can't answer. */
    private fun osmRoadLine(): String = Roads.road?.let { r ->
        listOfNotNull(r.name?.let { "This is $it" } ?: r.ref?.let { "This is the $it" } ?: "This road has no name on the map",
            r.limit?.let { "the limit is $it" } ?: "no speed limit is mapped").joinToString(", ") + "."
    } ?: "I haven't read the road yet. It needs a GPS fix and internet."

    private fun roadLine(): String? = Roads.road?.takeIf { System.currentTimeMillis() - it.at < 300_000 }.let { r ->
        listOfNotNull(roadName(), r?.limit?.let { "limit $it" }).joinToString(" · ").ifEmpty { null }
    }

    /** Champagne under the limit, amber from limit+1, red from limit+10, 3 km/h hysteresis. Red chimes once a minute. */
    private fun colourSpeed(v: Float?) {
        level = if (v == null) 0 else speedLevel(level, v.roundToInt(), limit())
        val c = getColor(when (level) { 2 -> R.color.alert; 1 -> R.color.amber; else -> R.color.text })
        speed.setTextColor(c)
        speedBig.setTextColor(c)
        val now = SystemClock.elapsedRealtime()
        // A Wi-Fi estimate (fused, ~10 s apart, tens of metres) is too rough to accuse the driver of speeding.
        if (level == 2 && v != null && speedSource != "fused" && now - chimedAt >= 60_000) {
            chimedAt = now
            chime()
            ui.postDelayed({ speak("Speed.", safety = true) }, 450)
        }
    }

    private fun setLimit(v: Int, spoken: Boolean) {
        prefs.edit().putInt("speed_limit", v).apply()
        chosen = v to Roads.road?.id // wins over the mapped limit on this road, so a change from the Pixel shows at once
        showLimit()
        if (speedKnown) colourSpeed(kmh)
        if (spoken) speak("Limit $v.")
    }

    private fun showLimit() { val l = limit(); chips.forEach { (v, chip) -> chip.isSelected = v == l }; gauge.setLimit(l) } // a road limit like 60 lights none

    /** A soft two-note chime (sine, rounded envelope) on the speech usage, generated: no sound file. */
    private fun chime() = Thread {
        val rate = 22050
        val n = rate * 16 / 100
        val pcm = ShortArray(n * 2)
        for ((k, f) in floatArrayOf(880f, 1318.5f).withIndex()) for (i in 0 until n) {
            val env = Math.sin(Math.PI * i / n)
            pcm[k * n + i] = (Math.sin(2 * Math.PI * f * i / rate) * env * 0.3 * Short.MAX_VALUE).toInt().toShort()
        }
        try {
            val t = AudioTrack.Builder().setAudioAttributes(speechAttrs)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
            t.write(pcm, 0, pcm.size)
            t.play()
            Thread.sleep(600)
            t.release()
        } catch (e: Exception) { Log.w(TAG, "chime: $e") }
    }.start()

    /** Minutes over the limit and harsh brakes/accelerations (over 3.5 m/s² down, 3 m/s² up, one per 3 s), from GPS speed. */
    private fun tripEvents(prev: Location, l: Location) {
        val dt = secsBetween(prev, l)
        if (dt <= 0f || dt > 5f) return
        if (dt > 2.5f) return // a gap in fixes isn't an acceleration
        val a = (l.speed - prev.speed) / dt
        val now = SystemClock.elapsedRealtime()
        if ((a <= -3.5f || a >= 3f) && now - harshAt >= 3000) { harshAt = now; Logbook.onHarsh(this, brake = a < 0) }
    }

    /**
     * Distance, drive time and the trip, once a second from the speed on screen, whatever its source (GPS, CAN, OBD,
     * head unit). Before, only Android GPS fixes counted, so a drive on car speed logged no kilometres.
     */
    private fun driveSecond(now: Long) {
        val dt = ((now - lastDriveTick) / 1000f).coerceIn(0f, 2f)
        lastDriveTick = now
        if (!speedKnown || kmh < 3.6f || dt <= 0f) return // the stock launcher's rule: under 1 m/s is standing still
        val m = kmh / 3.6f * dt
        if (speedSource != "fused" && kmh > limit()) Logbook.addOver(this, dt) // any real source, not only 1 Hz GPS
        todayMetres += m
        todaySeconds += 1
        if (Monsoon.raining(rainRate())) Logbook.addRain(this, dt)
        val pos = lastLoc?.takeIf { satFix(it) && now - fixAt < 10_000 }
        if (clockOk()) Logbook.onMove(this, m, kmh, pos?.latitude, pos?.longitude) // a wall clock before the build: wait for fix or network time
    }
    private var lastDriveTick = 0L

    /** Two hours of driving without a stop of 10 minutes or more: spoken once, and posted to Alerts. */
    private fun breakCheck(now: Long) {
        if (kmh >= MOVING_KMH) {
            if (stintFrom == 0L) stintFrom = now
            if (!breakSaid && now - stintFrom >= 2 * 3600_000L) {
                breakSaid = true
                speak("You've been driving for two hours. Time for a break.")
                Telegram.send(this, "Break reminder: 2 hours of driving without a 10-minute stop." + (lastLoc?.let { " " + mapLink(it) } ?: ""), "Alerts")
            }
        } else if (stoppedSince > 0 && now - stoppedSince >= 10 * 60_000) { stintFrom = 0L; breakSaid = false }
    }

    private fun startGps() {
        if (gpsOn || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val lm = getSystemService(LocationManager::class.java)
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, gps, Looper.getMainLooper())
            lm.registerGnssStatusCallback(gnss, ui)
            gpsOn = true
            assistGps(lm)
            // Null right after a reboot: keep the parked spot openStart restored.
            (lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER))?.let { lastLoc = it }
            fetchWeather()
        } catch (e: Exception) {
            Log.w(TAG, "GPS unavailable: $e")
        }
        // Each extra source on its own: one the player refuses must not stop the others.
        speedSources = listOf("gps")
        fun extra(name: String, start: () -> Unit) = try { start(); speedSources = speedSources + name } catch (e: Exception) { Log.i(TAG, "$name: $e") }
        extra("network") { lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 0f, net, Looper.getMainLooper()) }
        extra("passive") { lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 1000L, 0f, passive, Looper.getMainLooper()) }
        extra("fused") { lm.requestLocationUpdates(FUSED, 1000L, 0f, fused, Looper.getMainLooper()) }
        extra("nmea") { if (Build.VERSION.SDK_INT >= 30) lm.addNmeaListener(mainExecutor, nmea) else @Suppress("DEPRECATION") lm.addNmeaListener(nmea, ui) }
        Logbook.gpsLog(this, "sources: ${speedSources.joinToString()}")
    }

    /**
     * Assisted GPS: injects network time and the satellite almanac (XTRA, called PSDS from Android 11) when online,
     * so a cold start needs minutes less sky time. The player's mean time to first fix was 175 s (dumpsys GNSS KPI).
     */
    private fun assistGps(lm: LocationManager) {
        val now = SystemClock.elapsedRealtime()
        if (now - assistAt < 30 * 60_000L && assistAt > 0) return
        assistAt = now
        Thread {
            val done = listOf("force_time_injection", "force_psds_injection", "force_xtra_injection").filter {
                try { lm.sendExtraCommand(LocationManager.GPS_PROVIDER, it, null) } catch (e: Exception) { false }
            }
            Logbook.gpsLog(this, "assist: ${done.ifEmpty { listOf("none accepted") }.joinToString()}")
        }.start()
    }

    private fun fetchWeather() {
        val l = lastLoc ?: return
        weatherAt = SystemClock.elapsedRealtime()
        Thread {
            try {
                // Rounded to ~100 m: the weather service never sees the exact position.
                val url = URL(String.format(Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f" +
                        "&current=temperature_2m,weather_code,wind_speed_10m,relative_humidity_2m,uv_index,is_day,precipitation&hourly=precipitation_probability&forecast_hours=4" +
                        "&minutely_15=precipitation&forecast_minutely_15=4&timezone=auto",
                    l.latitude, l.longitude))
                val c = url.openConnection() as HttpURLConnection
                c.connectTimeout = 3000
                c.readTimeout = 3000
                val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                val cur = j.getJSONObject("current")
                val t = cur.getDouble("temperature_2m").roundToInt()
                val sky = sky(cur.getInt("weather_code"))
                val probs = j.getJSONObject("hourly").getJSONArray("precipitation_probability")
                val rain = (0 until probs.length()).maxOfOrNull { probs.optInt(it) } ?: 0
                val mm = j.optJSONObject("minutely_15")?.optJSONArray("precipitation")
                val rainHour = mm != null && (0 until mm.length()).any { mm.optDouble(it, 0.0) >= 0.1 }
                // Monsoon Mode: current precipitation is mm over the last `interval` s (900), so a rate needs the interval.
                val mmh = Monsoon.mmPerHour(cur.optDouble("precipitation", 0.0), cur.optInt("interval", 900))
                runOnUiThread {
                    val line = "Outside it's $t degrees and $sky." + if (rain >= 60) " Rain is likely in the next few hours." else ""
                    prefs.edit().putString("wx_text", "$t° · $sky").putString("wx_line", line).putLong("wx_at", System.currentTimeMillis())
                        .putString("wx_sky", sky).putInt("wx_code", cur.optInt("weather_code")).putInt("wx_day", cur.optInt("is_day", 1))
                        .putInt("wx_wind", cur.optDouble("wind_speed_10m", -1.0).roundToInt()).putInt("wx_hum", cur.optInt("relative_humidity_2m", -1))
                        .putInt("wx_uv", cur.optDouble("uv_index", -1.0).roundToInt())
                        .putFloat("wx_mmh", mmh.toFloat()).putLong("wx_mmh_at", System.currentTimeMillis()).apply()
                    restoreWeather()
                    rainCheck(rainHour)
                }
            } catch (e: Exception) {
                Log.i(TAG, "weather skipped: $e") // offline is normal; the last value stays on screen with its age
                runOnUiThread { weatherAt = SystemClock.elapsedRealtime() - WEATHER_EVERY + 60_000 } // retry in a minute, not 30
            }
        }.start()
    }

    /** The last weather, kept across restarts, with its age once it's over 30 minutes old (offline). */
    private fun restoreWeather() {
        val text = prefs.getString("wx_text", null) ?: return
        weatherLine = prefs.getString("wx_line", null)
        val shown = text + age(prefs.getLong("wx_at", 0L))?.let { " · $it" }.orEmpty()
        if (weather.text.toString() != shown) weather.text = shown
        fun n(k: String) = prefs.getInt(k, -1).takeIf { it >= 0 }
        setText(wxWind, n("wx_wind")?.let { "$it km/h" } ?: "—")
        setText(wxHum, n("wx_hum")?.let { "$it%" } ?: "—")
        setText(wxCond, prefs.getString("wx_sky", null)?.replaceFirstChar { it.uppercase() } ?: "—")
        setText(wxUv, n("wx_uv")?.let { "UV $it" } ?: "—")
        wxArt.visibility = if (prefs.contains("wx_code")) View.VISIBLE else View.INVISIBLE // no invented sky before the first forecast
        // WMO code: 0-1 clear, 51 and up rain, drizzle, showers or storms, the rest cloud or fog; sun by day, moon by night.
        val code = prefs.getInt("wx_code", 3)
        val day = prefs.getInt("wx_day", 1) == 1
        val art = when {
            code <= 1 -> if (day) R.drawable.ic_wx_day_clear else R.drawable.ic_wx_night_clear
            code >= 51 -> if (day) R.drawable.ic_wx_day_rain else R.drawable.ic_wx_night_rain
            else -> if (day) R.drawable.ic_wx_day_cloud else R.drawable.ic_wx_night_cloud
        }
        if (wxArt.tag != art) { wxArt.setImageResource(art); wxArt.tag = art }
    }

    private fun age(at: Long): String? {
        val min = (System.currentTimeMillis() - at) / 60_000
        return when { at == 0L || min < 30 -> null; min < 120 -> "$min min ago"; min < 48 * 60 -> "${min / 60} h ago"; else -> "${min / 1440} days ago" }
    }

    /** Online and driving, rain in the next hour (Open-Meteo minutely_15): said at most once an hour. */
    private fun rainCheck(rainHour: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!rainHour || kmh < MOVING_KMH || now - rainSaidAt < 3600_000L) return
        rainSaidAt = now
        speak("Rain is expected within the hour.")
    }

    // ---- Voice out --------------------------------------------------------------------------

    /**
     * Speech, one line at a time, in three levels (1.0.0 final, SpeechRules): safety (3) cuts any other line; navigation,
     * a turn instruction (4), cuts chat, waits for safety or another turn, and is never dropped by age (a cut one is said
     * again) but goes once a newer turn instruction waits; chat, the
     * greeting and "Where to?" (2) before updates and replies (1), is dropped after 8 s in the queue (not while the
     * start-up greeting is owed) and never starts in a phone call. A cut greeting is said again in full. While the mic is
     * open only turn instructions speak; other lines wait 3 s after Google Maps changes its instruction. Speech levels off:
     * the 0.7.9 order (turn > safety > greeting > updates). [guidance] is a turn instruction; [safety] a safety callout.
     */
    private fun speak(text: String, guidance: Boolean = false, id: String = "aqua", safety: Boolean = false) {
        // A Pixel talk: the reply goes to its screen first, so a line muted or dropped below is never silence there.
        if (echo) link.send(JSONObject().put("t", "said").put("text", text.take(400)))
        val prio = when { guidance -> P_TURN; safety -> P_SAFETY; id == GREET || id == ASK -> P_GREET; else -> P_INFO }
        val now = SystemClock.elapsedRealtime()
        if (prio < P_SAFETY) {
            // Captain muted: his own lines stop (arrivals, cabin calls, notices); safety, turns and what the driver asks still speak.
            if (muted() && !replying) return
            // The same line again within 60 s is noise, unless the driver just asked for it (a command, or a touch 2 s ago).
            if (SpeechRules.repeatDrops(saidAt[text], now, replying, lastTouchAt, prefs.getBoolean("touch_asks", true))) return
        }
        if (lines.any { it.text == text } || speaking?.text == text) return // already queued or playing
        if (id == GREET) lines.removeAll { it.id == GREET } // a newer greeting replaces one still waiting
        lines += Line(text, id, prio, now, "$id#${++lineSeq}")
        if (BuildConfig.DEBUG) Log.d(TAG, "say: ${if (id in PRIVATE) "[$id]" else spoken(text)}")
        pump()
    }
    private fun muted() = prefs.getBoolean("mute", false)
    private fun sinhala() = prefs.getString("lang", "en") == "si"

    private fun pump() {
        if (isDestroyed) return
        val now = SystemClock.elapsedRealtime()
        val on = prefs.getBoolean("speech_levels", true)
        // Chat ages from the end of the start-up greeting at the earliest: what queued behind the briefing still speaks.
        lines.removeAll { SpeechRules.stale(it.prio, now - maxOf(it.at, greetDoneAt), now < greetBy, on) }
        // A newer turn instruction supersedes an older one still waiting (queued, cut and said again, or put back after the mic).
        val newestTurn = lines.filter { it.prio == P_TURN }.maxOfOrNull { it.at }
        lines.removeAll { SpeechRules.superseded(it.prio, it.at, newestTurn) }
        if (!ttsReady || lines.isEmpty()) return
        val wait = CarListener.mapsChangedAt + 3000 - now
        val call = on && lines.any { it.prio < P_SAFETY } && callNow // chat waits out a call (the probe's last read); the 1 s tick pumps again
        // Most important first, then the oldest. stopListening() and the tick pump again for what waits.
        val next = lines.filter { SpeechRules.may(it.prio, listening, wait > 0, call, on) }
            .maxWithOrNull(compareBy<Line>({ SpeechRules.rank(it.prio, on) }, { -it.at }))
        if (next == null) { if (wait > 0) { ui.removeCallbacks(pumpLater); ui.postDelayed(pumpLater, wait) }; return }
        val cur = speaking
        if (cur != null) {
            if (!SpeechRules.interrupts(next.prio, cur.prio, on)) return // finished() pumps again
            if (SpeechRules.requeue(cur.prio, on, cur.again)) lines += Line(cur.text, cur.id, cur.prio, cur.at, "${cur.id}#${++lineSeq}", again = true) // said again in full
        }
        lines.remove(next)
        play(next)
    }

    private var callHfp: java.lang.reflect.Method? = null
    private var callSource: String? = null // which call source answers, logged once

    /**
     * A phone call is up (chat waits): the hands-free client's current calls when readable (a hidden API, read by
     * reflection; [UNVERIFIED] on the player), and the audio mode either way. The probe thread only ([probeNow]).
     */
    private fun inCall(proxies: List<Pair<Int, BluetoothProfile>>): Boolean {
        var calls = 0
        val hfp = proxies.firstOrNull { it.first == 16 }?.second
        if (hfp != null && callSource != "audio mode") try {
            val devices = hfp.connectedDevices
            if (devices.isNotEmpty()) {
                val m = callHfp ?: hfp.javaClass.getMethod("getCurrentCalls", android.bluetooth.BluetoothDevice::class.java).also { callHfp = it }
                for (d in devices) calls += (m.invoke(hfp, d) as? List<*>)?.size ?: 0
                if (callSource == null) { callSource = "HFP client"; Log.i(TAG, "in call: read from the HFP client's calls and the audio mode") }
            }
        } catch (e: Exception) {
            callSource = "audio mode"; Log.i(TAG, "in call: HFP client calls not readable (${e.javaClass.simpleName}); the audio mode only")
        }
        return SpeechRules.inCall(calls, audio.mode)
    }
    private val pumpLater = Runnable { pump() }

    private fun play(l: Line) {
        speaking = l
        val now = SystemClock.elapsedRealtime()
        if (l.prio < P_SAFETY) { saidAt.values.removeAll { now - it >= 60_000 }; saidAt[l.text] = now }
        // What was spoken and when. Release builds log no text: greetings and voice notes carry the name and Telegram notes.
        Log.i(TAG, if (BuildConfig.DEBUG && l.id !in PRIVATE) "say [${l.id}]: ${l.text}" else "say [${l.id}] ${l.text.length} chars")
        caption.text = l.text
        bubble.say(l.text)
        if (l.id == FLIGHT || l.id == WELCOME) showAnnounce(l.text) else if (announce.visibility == View.VISIBLE) annText.text = l.text
        ui.removeCallbacks(abandonFocus) // the same burst: focus is kept
        if (focus == null && !blending) {
            if (prefs.getBoolean("duck_watch", true)) duck.start(media?.playbackState?.state == PlaybackState.STATE_PLAYING)
            // 1.1.5 blend: this head unit answers any focus request with a permanent LOSS for Bluetooth (AudioConflictManager,
            // 2026-12-24), which pauses the phone and never resumes. With music playing, Captain speaks over it without focus
            // and the Pixel fades its own music down and back (duck on/off, LINK.md › 1.1.5).
            // Not only while it plays: a focus grab while the music is paused is just as permanent, and the Bluetooth sink
            // then pauses every later play itself (A2dpSinkStreamHandler mAudioFocus 0, seen 2026-12-24).
            if (prefs.getBoolean("blend", true) && (media?.packageName == BT_SINK || npNow() != null)) {
                blending = true
                val playing = npNow()?.playing == true || media?.playbackState?.state == PlaybackState.STATE_PLAYING
                if (playing && prefs.getBoolean("blend_duck", true)) link.send(JSONObject().put("t", "duck").put("on", true))
            } else focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(speechAttrs).build().also { focusGranted = audio.requestAudioFocus(it) }
        }
        // A captain's announcement opens with the cabin bell, then the voice once the strike has rung (Uvin, 1.0).
        // Only at the start (Uvin, 2026-12-24): greeting, boarding, a guest welcome; cabin calls and warnings ring no bell.
        // Said again after a cut (a turn in the first minute): no second bell.
        if (!l.again && (l.id == GREET || l.id == FLIGHT || l.id == WELCOME)) { bell(); ui.postDelayed({ say(l) }, BELL_LEAD_MS) } else say(l)
    }

    private fun say(l: Line) {
        if (speaking !== l) return // replaced while the bell rang
        // Sinhala (0.11): the fixed safety lines only, in the Sinhala voice; the caption stays English. No voice: English.
        val (si, hasSi) = Sinhala.pick(l.text, sinhala()) // no Sinhala line (or no Sinhala voice): English, never silence
        val useSi = hasSi && tts.setLanguage(SI_LK) >= TextToSpeech.LANG_AVAILABLE
        if (useSi) ttsSi = true else if (ttsSi) { ttsSi = false; tts.setLanguage(Locale.UK); applyVoice(tts, this) } // back to en-GB
        if (tts.speak(if (useSi) si else spoken(l.text), TextToSpeech.QUEUE_FLUSH, null, l.uid) != TextToSpeech.SUCCESS) {
            voiceState = "speak refused"; Log.w(TAG, "TTS speak refused")
            finished(l.uid, completed = false)
        }
    }

    /**
     * The cabin bell: one soft struck "bing", as an aircraft cabin before an announcement. Synthesised here, so it's
     * our own sound (CLAUDE.md rule 6): a 932 Hz fundamental and three inharmonic partials, each with its own decay.
     */
    private fun bell() = Thread {
        val pcm = BELL_PCM // made once per process, on the first bell's thread
        try {
            val tr = AudioTrack.Builder().setAudioAttributes(speechAttrs)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(BELL_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
            tr.write(pcm, 0, pcm.size)
            tr.play()
            Thread.sleep(1500)
            tr.release()
        } catch (e: Exception) { Log.w(TAG, "bell: $e") }
    }.start()

    /** An utterance ended. Only the current line's uid counts: a replaced line's onStop must not touch the new one. */
    private fun finished(uid: String?, completed: Boolean) {
        val l = speaking?.takeIf { it.uid == uid } ?: return
        speaking = null
        Log.i(TAG, "said [${l.id}] ${if (completed) "done" else "cut"}")
        if (l.id == GREET || l.id == ASK) { ui.post(loadEars); ui.post(makeMap) } // after the greeting (or at 8 s): the voice model, if not resident, and the map (once)
        if (completed && (l.id == GREET || l.id == ASK)) {
            startMark("greeting")
            greetBy = 0L // the briefing was heard: a replacement cockpit doesn't say it again
            greetDoneAt = SystemClock.elapsedRealtime() // chat that waited behind it ages from now
            if (notesRead > 0) { Logbook.clearNotes(this, notesRead); notesRead = 0 } // voice notes count as read only now
        }
        if (completed && l.id == ASK && !listening && kmh < MOVING_KMH) listen(destination = true)
        if (l.id == CRASH && crashLeft > 0) ui.post(crashListenNext) // after the line: Vosk must not hear "cancel" in it
        if (completed && l.id == GREET && askWhenReady && Ears.ready) voiceLoaded()
        // Whatever line ended (a turn or safety line can cut the announcement), the overlay goes once none is left to say.
        if (announce.visibility == View.VISIBLE && lines.none { it.id == GREET || it.id == ASK || it.id == FLIGHT || it.id == WELCOME })
            ui.postDelayed({ if (speaking == null || speaking?.id !in setOf(GREET, ASK, FLIGHT, WELCOME)) hideAnnounce() }, 1500)
        pump()
        // Focus once per burst: given up 400 ms after the last line (Speech focus once per burst off: when none is left).
        if (speaking == null && (lines.isEmpty() || prefs.getBoolean("focus_burst", true))) doneSpeaking()
    }

    /** Caption text → what the voice says: the brand as words, the plate letter by letter. */
    private fun spoken(text: String): String {
        var say = text.replace("IAMUVIN", "I am Oovin") // උවින්: "oo", not "you"
        val name = prefs.getString("name", "").orEmpty().trim()
        if (name.isNotEmpty()) say = say.replace(Regex("\\b" + Regex.escape(name) + "\\b"), sayName(this))
        val plate = prefs.getString("plate", "").orEmpty()
        if (plate.isNotBlank()) say = say.replace(plate, plate.map { if (it.isWhitespace()) "," else it.toString() }.joinToString(" "))
        return say
    }

    private fun doneSpeaking() {
        ui.removeCallbacks(abandonFocus)
        if (prefs.getBoolean("focus_burst", true)) ui.postDelayed(abandonFocus, 400) else abandonFocus.run()
        if (!listening) setDot(Dot.IDLE)
    }

    /** The burst is over: focus goes, and the duck watch judges the music a few seconds later (an AVRCP resume lands after it). */
    private var blending = false // this burst speaks over the music with no focus (1.1.5 blend)

    private val abandonFocus = Runnable {
        focus?.let { audio.abandonAudioFocusRequest(it) }
        focus = null
        if (blending) { blending = false; link.send(JSONObject().put("t", "duck").put("on", false)) } // the Pixel's music back up
        duck.end()
        ui.removeCallbacks(duckJudge); ui.postDelayed(duckJudge, 4000)
    }
    private val duck = DuckWatch()
    private val duckJudge = Runnable {
        val v = duck.verdict() ?: return@Runnable
        if (v != musicDuck.substringBefore(" (")) Log.i(TAG, "music: $v (session ${media?.packageName})") // the package, never the track
        musicDuck = "$v (${SimpleDateFormat("HH:mm", Locale.UK).format(Date())})"
    }

    private enum class Dot { IDLE, SPEAKING, LISTENING }

    private fun setDot(state: Dot) {
        pulse?.cancel()
        dot.alpha = 1f
        dot.scaleX = 1f
        dot.scaleY = 1f
        // Orange only while speaking or listening; idle, the voice dot is grey until the voice is ready, then green.
        val color = if (state != Dot.IDLE) R.color.signal else if (ttsReady && Ears.ready) R.color.grad_a else R.color.text2
        (dot.background.mutate() as GradientDrawable).setColor(getColor(color))
        bubble.setDot(color)
        if (state == Dot.SPEAKING && !stage.moving) {
            pulse = ValueAnimator.ofFloat(1f, 0.35f).apply {
                duration = 520
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener { dot.alpha = it.animatedValue as Float }
                start()
            }
        }
    }

    // ---- Voice in ---------------------------------------------------------------------------

    private fun listen(destination: Boolean = false) {
        if (listening) { Ears.stop(); stopListening(); return }
        awaitingDest = destination
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
            return
        }
        if (!Ears.ready) { refreshIdentity(); return } // the tile reads Loading… or Voice off
        speaking?.let { if (it.prio == P_TURN) lines += it } // a turn instruction is said again after the answer
        speaking = null
        tts.stop()
        hideAnnounce()
        val ok = Ears.listen(phrases(), 7000) { text ->
            stopListening()
            when {
                text == null -> if (BuildConfig.DEBUG) Log.d(TAG, "heard nothing")
                text.isEmpty() -> notUnderstood()
                else -> handle(text)
            }
        }
        if (!ok) { hint.text = "Voice off"; return }
        listening = true
        if (BuildConfig.DEBUG) Log.d(TAG, "listening (destination=$destination)")
        setDot(Dot.LISTENING)
        hint.text = if (destination) "Where to?" else "Listening…"
    }

    private fun stopListening() {
        listening = false
        if (crashLeft > 0) { ui.removeCallbacks(crashListenNext); ui.postDelayed(crashListenNext, 300) } // the mic back to "cancel"
        if (awaitingDest) ui.postDelayed({ awaitingDest = false }, 500) // let the result read it first
        setDot(Dot.IDLE)
        refreshIdentity()
        pump() // lines held back while the mic was open
        if (speaking == null && focus != null) doneSpeaking() // the line the mic cut never finished: the burst ends here
    }

    /** Something outside the grammar. A destination can only be a saved place offline, so Maps does the search. */
    private fun notUnderstood() {
        // Replies to the driver's own words: they speak even when Captain is muted (SPEC › Mute).
        if (awaitingDest) { awaitingDest = false; answering(false) { speak("Open Google Maps to search.") }; openMaps() }
        else answering(false) { speak(NO_MATCH) }
    }

    /** Everything the offline voice can hear: the intent table's fixed phrases and every saved place (grammar mode, plus [unk]). */
    private fun phrases(): List<String> = Intents.grammar(places().keys().asSequence().toList())

    /** Saved place names as stored (lower case), plus home: what Intents.match and Acts.allowed treat as places. */
    private fun placeNames(): Set<String> = places().keys().asSequence().toSet() + "home"

    /**
     * Words said in the car (Vosk, its closed grammar) or on the Pixel ([open]: its recogniser hears anything): the intent
     * table first (Intents.kt); from the Pixel with no match, Gemini picks an intent or answers (askGemini).
     */
    private fun handle(said: String, open: Boolean = false) {
        val m = Intents.match(said, placeNames())
        if (BuildConfig.DEBUG) Log.d(TAG, "heard: ${m?.id ?: "no match"}") // never the words: a reply text or a guest's name
        if (m?.id == "cancel" && crashLeft > 0) { cancelCrash(fromPixel = false); return } // Crash Call, from any listen
        val dest = awaitingDest // the answer to "Where to?"
        awaitingDest = false
        val guess = destGuess?.takeIf { dest && SystemClock.elapsedRealtime() - destGuessAt < 90_000 } // the answer to "Office?"
        if (dest) destGuess = null
        when {
            // A message reply waiting keeps its "yes" (confirmReply): never a course set by mistake.
            guess != null && m?.id == "yes" && (replyText == null || SystemClock.elapsedRealtime() - replyAt > 30_000) -> answering(echo) { goTo(guess) }
            // Replies to what the driver said (answering keeps a talk's echo): they speak even muted or repeated.
            dest && (m?.id == "cancel" || m?.id == "not_now") -> answering(echo) { speak("Okay. I'm here when you need me.") }
            m != null -> doIntent(m.id, m.arg)
            open && online && link.connected -> ask(said)
            else -> answering(echo) { speak(NO_MATCH) }
        }
    }

    /** One intent by id, from the table or from Gemini. Parked intents are refused while moving; every path speaks. */
    private fun doIntent(id: String, arg: String?) {
        val i = Intents.ALL.firstOrNull { it.id == id } ?: run { speak(NO_MATCH); return }
        if (i.parked && kmh >= MOVING_KMH) { answering(echo) { speak(Intents.STOPPED) }; return } // a reply: speaks when muted
        val r = replying
        replying = true // a reply the driver asked for speaks even if it was said a moment ago
        try { intentAction(id, arg) } finally { replying = r }
    }

    private fun intentAction(id: String, arg: String?) {
        when (id) {
            "eta" -> speak(Offline.answer("eta", null, etaMinutes(), flightQ?.let { flightLabel }, null, null, null))
            "home" -> goTo("home")
            "go" -> arg?.takeIf { it.isNotBlank() }?.let { goTo(it) } ?: speak("Where to?")
            "save_home" -> {
                val l = lastLoc?.takeIf { satFix(it) } // a network fix can be far off
                if (l == null) speak("I don't have a satellite fix yet, so Home isn't saved. Say it again once the speed shows on the gauge.")
                else { val had = prefs.contains("home"); prefs.edit().putString("home", "${l.latitude},${l.longitude}").apply(); refreshDests(); speak(if (had) "Home updated." else "Home saved.") }
            }
            "phone_link" -> openPhoneLink(asked = true)
            "play" -> { if (!pixelMc("play")) media?.transportControls?.play() ?: mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY); speak("Playing.") }
            "pause" -> { if (!pixelMc("pause")) media?.transportControls?.pause() ?: mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE); speak("Paused.") }
            "next" -> { if (!pixelMc("next")) media?.transportControls?.skipToNext() ?: mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT); speak("Next track.") }
            "previous" -> { if (!pixelMc("previous")) media?.transportControls?.skipToPrevious() ?: mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS); speak("Previous track.") }
            "time" -> speak("It's ${timeNow()}.")
            "speed" -> speak(if (speedKnown) "We're doing ${kmh.roundToInt()} kilometres an hour." else "I don't have a speed yet. GPS has no fix.")
            "weather" -> speak(weatherLine ?: "I don't have the weather right now.")
            "status", "briefing" -> speak(preflight())
            "who" -> speak("I'm ${callSign(this)}, your co-pilot. Designed by IAMUVIN.")
            "settings" -> { speak("Opening System."); openSystem() }
            "spin" -> { speak("Here's the car."); stage.spin() }
            "hazard" -> markHazard()
            "bump" -> relabelBump()
            "flood" -> markFlood()
            "pothole_here", "bump_here", "rough_here", "dog_here" -> markSpot(id.removeSuffix("_here"))
            "remove_spot" -> removeSpot()
            "road" -> whatRoad()
            "limit_50" -> setLimit(50, spoken = true)
            "limit_70" -> setLimit(70, spoken = true)
            "limit_120" -> setLimit(120, spoken = true)
            "limit_150" -> setLimit(150, spoken = true)
            "hello" -> speak("Welcome aboard. Good to have you with us.")
            "cancel", "not_now" -> if (replyText != null) { replyText = null; speak("Okay, not sent.") } else speak("Okay. I'm here when you need me.")
            "yes" -> confirmReply()
            "map" -> if (openMap()) speak("Here's the map.")
            "map_close" -> { closeMap(); speak("Map closed.") }
            "end_trip" -> speak(if (endNav()) "Trip ended." else MAPS_ON)
            "cinema" -> if (openCinema()) speak("Opening YouTube.")
            "parked" -> speak(Offline.answer("parked", null, null, null, parkedPlace(), parkedMinutes(), null))
            "where_am_i" -> speak(hereName()?.let { "We're near $it." } ?: Roads.road?.ref?.let { "We're on the $it." } ?: "I don't know where we are yet.")
            "trip" -> speak(Logbook.currentTripLine(this)?.let { "This trip so far: $it." } ?: Logbook.lastTripLine(this)?.let { "Last trip: $it." } ?: "No trip yet.")
            "mute" -> setMute(true)
            "unmute" -> setMute(false)
            "messages", "read_it" -> readMsg()
            "reply" -> replyMsg(arg.orEmpty())
            "sign" -> look()
            "sinhala" -> setLang("si")
            "english" -> setLang("en")
            else -> speak(NO_MATCH) // an id in the table with no action here: never silence
        }
    }

    // ---- Cinema (1.0 B2): YouTube in the YouTube app, parked only -------------------------------------------------

    private val cinemaGuard = CinemaGuard()
    private var cinemaSaid = false // "Video paused…" once per flight
    private var cinemaAt = 0L // elapsedRealtime of the last opening

    /** The Cinema tile, More › Cinema, "open cinema", or a Pixel yt [id] (already checked by Acts.ytId). False when nothing opened. */
    private fun openCinema(id: String? = null): Boolean {
        if (kmh >= MOVING_KMH) { speak("That's available when we're stopped."); return false }
        // Never a raw URL from outside: only the 11-character id, into YouTube's own scheme, else its watch page.
        val ok = if (id != null) start(Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:$id")).setPackage(YOUTUBE)) ||
                start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$id")))
            else packageManager.getLaunchIntentForPackage(YOUTUBE)?.let { start(it) } == true ||
                start(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$YOUTUBE"))) // not installed: its Play Store page
        if (ok) { cinemaGuard.opened(); cinemaAt = SystemClock.elapsedRealtime() } else speak("YouTube isn't available on this player.")
        return ok
    }

    /**
     * The car held 8 km/h for 3 s with Cinema open. Only when YouTube still has a video (a media session): pause it and
     * bring the cockpit back, and say why once a flight if it was playing. No YouTube session right now (Google Maps in
     * front, say): the guard re-arms, so a video started again later is still caught. Without notification access we
     * can't tell: a pause media key, then the cockpit comes back anyway.
     */
    private fun cinemaStop() {
        val yt = try {
            getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(this, CarListener::class.java))
                .firstOrNull { it.packageName == YOUTUBE } ?: run { cinemaGuard.opened(); return } // feed() disarmed it: watch on
        } catch (e: SecurityException) {
            // No session to pause: the key goes to whichever app holds the media buttons (YouTube in front, most likely).
            Log.i(TAG, "cinema: no notification access, pause key sent"); mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE); null
        }
        val playing = yt?.playbackState?.state == PlaybackState.STATE_PLAYING
        yt?.transportControls?.pause()
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        if ((playing || yt == null) && !cinemaSaid) { cinemaSaid = true; speak("Video paused while we're moving.") }
    }


    /** Captain's mute (prefs 'mute'): the reply is queued before the flag is set and spoken after it is cleared. */
    private fun setMute(on: Boolean) {
        if (on) { speak("Captain muted. Safety calls still speak."); prefs.edit().putBoolean("mute", true).apply() }
        else { prefs.edit().putBoolean("mute", false).apply(); speak("Captain is back.") }
        syncKey = null // the snap's mu at once
    }

    /** Captain language: Sinhala for the fixed safety lines (Sinhala.kt), only when the player has a Sinhala voice. */
    private fun setLang(lang: String) {
        if (lang == "si" && (!ttsReady || tts.isLanguageAvailable(SI_LK) < TextToSpeech.LANG_AVAILABLE)) {
            prefs.edit().putString("lang", "en").apply(); speak("Sinhala voice not installed on the player."); return
        }
        prefs.edit().putString("lang", lang).apply()
        speak(if (lang == "si") "Safety calls in Sinhala." else "Captain speaks English.")
    }

    /** Minutes left on the planned route from Google's traffic-aware time, as the cockpit shows it; null without one. */
    private fun etaMinutes(): Int? = flightLeft().takeIf { it >= 0 }?.let { ((it + 59) / 60).toInt() }

    /** Seconds left on the planned route by Google's traffic-aware time, or -1: no route, or its answer is stale. */
    private fun flightLeft(): Long {
        val age = SystemClock.elapsedRealtime() - flightAt
        // routeCheck refreshes it every 5 min on the way; older than 10 min (15 parked) it is no answer.
        if (flightQ == null || flightSecs <= 0 || age >= (if (kmh >= MOVING_KMH) 10 else 15) * 60_000L) return -1
        return (flightSecs - age / 1000).takeIf { it > 0 } ?: -1
    }

    /** Metres left: Google's route length scaled by the time left ([left] from flightLeft); the full length when just fetched. */
    private fun metresLeft(left: Long): Long = flightMeters.toLong() * left / flightSecs.coerceAtLeast(1)

    /** The parked spot's saved-place name (within 300 m), and its age in minutes; null when there is no spot. */
    private fun parkedPlace(): String? = prefs.getString("parked", null)?.split(',')
        ?.let { p -> placeNear(p.getOrNull(0)?.toDoubleOrNull() ?: return null, p.getOrNull(1)?.toDoubleOrNull() ?: return null) }
    private fun parkedMinutes(): Int? = prefs.getLong("parked_at", 0L).takeIf { it > 0 && prefs.contains("parked") }
        ?.let { ((wallNow() - it) / 60_000).toInt().coerceAtLeast(0) }

    /** Home or a saved place. Anything else: Google Maps searches for it. */
    private fun goTo(name: String) {
        val at = placeAt(name) // any case: Gemini says "Office" for the saved "office"
        when {
            at != null -> { speak("Setting a course for $name."); navigate(at, name.replaceFirstChar { it.titlecase(Locale.UK) }) }
            name.equals("home", true) -> speak("Home isn't saved yet. Say save this as home when you're there.")
            // Any road or place (Uvin, 1.0): Google finds it for the route, Google Maps for the directions.
            else -> { val label = name.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.UK) } }
                speak("Setting a course for $label."); navigate(name, label) }
        }
    }

    private fun places() = JSONObject(prefs.getString("places", null) ?: "{}")

    // ---- Actions ----------------------------------------------------------------------------

    private fun start(i: Intent): Boolean = try {
        bringBack.cancel() // an app the driver opens (YouTube, CarPlay, Maps) stays in front; navigate() goes again after its start
        startActivity(i); true
    } catch (e: ActivityNotFoundException) {
        false
    }

    /** Opens Google Maps directions to [q] ("lat,lng" or a place as said), after setting the flight so our screens follow. */
    private fun navigate(q: String, label: String? = null) {
        setFlight(label ?: if (q == flightQ) flightLabel else if (COORDS.matches(q)) "Destination" else q, q)
        // Exact coordinates (Home, a saved place, a pinned spot) get Google's traffic check on the way (routeCheck).
        routeTo = q.takeIf { Regex("^-?\\d+(\\.\\d+)?,-?\\d+(\\.\\d+)?$").matches(it) }
        routeDelaySaid = -1
        routeAt = -300_000L // the first traffic check as soon as the car moves, not 5 min later
        routeSetAt = SystemClock.elapsedRealtime()
        routeMaps = false
        val other = ownScreens > 0 && !resumed // System or Apps in front (a Pixel go): the singleTask cockpit's return would close it
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(q)))
        if (!start(Intent(i).setPackage(MAPS)) && !start(i)) { speak("Google Maps isn't available."); return }
        // Maps routes behind the cockpit (1.0.4, option A): back to the front at 3 s with its navigation up, else at 8 s
        // (exact coordinates only: a place as said may leave Maps asking which one).
        if (!other) bringBack.go(SystemClock.elapsedRealtime(), fallback = routeTo != null)
        ui.removeCallbacks(backCheck); ui.postDelayed(backCheck, 3000); ui.postDelayed(backCheck, 8000)
    }

    private val bringBack = BringBack()
    private val backCheck = Runnable {
        // Never over a call, and never with an Aqua One screen started (the cockpit, System, Apps): the singleTask start
        // would finish System or Apps. Checked before due(), so the 8 s check still runs after a busy 3 s one.
        if (callNow || ownScreens > 0) return@Runnable
        if (!bringBack.due(SystemClock.elapsedRealtime(), CarListener.turn != null)) return@Runnable
        // Android 11 lets this background start through only with "display over other apps" (lessons.md 2026-12-23): logged.
        Log.i(TAG, "maps: cockpit back to the front (maps nav ${CarListener.turn != null}, overlay ${Settings.canDrawOverlays(this)})")
        // No window animation (rule 5), and no user-leave hint: Maps would take it as the cue for picture-in-picture.
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_NO_USER_ACTION))
    }

    /**
     * End trip (1.0.4): the End trip buttons, the full-screen map's Clear, "end trip" and the Pixel's act end. No flight,
     * no waiting route card, and Google Maps' navigation ended through its own Exit action (none: Maps is left alone).
     * False when Maps was navigating and its Exit couldn't be sent: the caller says so instead of "Trip ended."
     */
    private fun endNav(): Boolean {
        bringBack.cancel()
        routeTo = null; pendingDest = null; clearFlight(); showTurn(); cockpit(); syncKey = null
        val ended = CarListener.turn == null || CarListener.exitMaps()
        Log.i(TAG, "end trip: maps ${if (ended) "ended or not navigating" else "still navigating (no Exit action)"}")
        return ended
    }

    private fun openMaps() {
        bringBack.cancel() // the driver opened Maps himself: it stays in front
        val i = packageManager.getLaunchIntentForPackage(MAPS) ?: Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0"))
        start(i)
    }

    /**
     * Wireless CarPlay turns the player's only Wi-Fi radio into a hotspot for the iPhone (HARDWARE.md › Internet), so
     * the player is offline until CarPlay ends. Said once before it opens; a tap asks first, the voice command just goes.
     */
    private fun openPhoneLink(asked: Boolean = false) {
        val c = phoneLink ?: run { speak("I can't find a phone link app on this player."); return }
        val go = { phoneLinkAt = SystemClock.elapsedRealtime(); start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        if (!online || asked) { if (asked) speak(if (online) "CarPlay takes the Wi-Fi. I'll be offline until it ends." else "Opening CarPlay."); go(); return }
        info("CarPlay", "CarPlay uses the player's Wi-Fi for your iPhone, so Aqua One goes offline until CarPlay ends: no Telegram, live traffic or weather updates. Messages wait and send afterwards.\n\nMusic and calls work over Bluetooth without CarPlay.",
            "Open CarPlay" to { go(); Unit })
    }

    private var offRouteN = 0
    private var rerouteAt = -LiveMapRules.REROUTE_MS
    private var routePts: Pair<String, List<Pair<Double, Double>>>? = null // the drawn line, decoded once

    /**
     * 1.1.7: the map's route line follows the road taken. Off the drawn line (100 m, 3 fixes in a row, moving), ask Google
     * for the route from here and draw that; Google Maps reroutes its own guidance by itself.
     */
    private fun offRouteCheck(l: Location) {
        val line = flightLine ?: run { offRouteN = 0; return }
        val q = flightQ ?: return
        if (kmh < MOVING_KMH || !satFix(l) || !online || !Vault.has(this, "google_key")) return
        val pts = routePts?.takeIf { it.first == line }?.second ?: LiveMapRules.decode(line).also { routePts = line to it }
        offRouteN = LiveMapRules.offCount(offRouteN, Roads.distanceToLine(l.latitude, l.longitude, pts))
        val now = SystemClock.elapsedRealtime()
        if (!LiveMapRules.reroute(offRouteN, now - rerouteAt)) return
        rerouteAt = now; offRouteN = 0
        val to = flightTo ?: q
        Log.i(TAG, "route: off the line, asking for a new one")
        Thread {
            val r = try { Roads.routeDelay(this, l.latitude, l.longitude, to) } catch (e: Exception) { null }
            runOnUiThread {
                if (r?.polyline == null || flightQ != q || isDestroyed) return@runOnUiThread
                flightLine = r.polyline; flightSecs = r.secs; flightMeters = r.metres; flightAt = SystemClock.elapsedRealtime()
                cockpit(); syncKey = null
            }
        }.start()
    }

    /** Traffic on the way (Google Routes), every 5 minutes while driving to exact coordinates. Speaks a delay of 5+ minutes, again when it moves by 3. */
    private fun routeCheck(l: Location) {
        val to = routeTo ?: return
        val now = SystemClock.elapsedRealtime()
        if (CarListener.turn != null) routeMaps = true
        if (!routeMaps && now - routeSetAt > 180_000) { routeTo = null; return } // Maps never started this route
        if (kmh < MOVING_KMH || !online || routeBusy || now - routeAt < 5 * 60_000 || !Vault.has(this, "google_key")) return
        val arrived = FloatArray(1).also { to.split(',').let { p -> Location.distanceBetween(l.latitude, l.longitude, p[0].toDouble(), p[1].toDouble(), it) } }[0] < 300
        if (arrived) { routeTo = null; return }
        routeAt = now
        routeBusy = true
        Thread {
            val r = try { Roads.routeDelay(this, l.latitude, l.longitude, to) } catch (e: Exception) { Log.i(TAG, "route traffic skipped: ${e.javaClass.simpleName}"); null }
            runOnUiThread {
                routeBusy = false
                if (r == null || isDestroyed) return@runOnUiThread
                val delayMin = (r.secs - r.staticSecs) / 60
                trafficMin = delayMin.coerceAtLeast(0) // the Mini App shows it with the route
                if (to == flightTo) { flightSecs = r.secs; flightMeters = r.metres; flightAt = SystemClock.elapsedRealtime(); r.polyline?.let { flightLine = it } } // the line from here, too
                trafficAt = SystemClock.elapsedRealtime()
                val eta = SimpleDateFormat(if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm a", Locale.US).format(Date(System.currentTimeMillis() + r.secs * 1000L))
                if (delayMin >= 5 && (routeDelaySaid < 0 || kotlin.math.abs(delayMin - routeDelaySaid) >= 3)) {
                    routeDelaySaid = delayMin
                    // Only traffic is announced, never every road: heavy traffic points at a better option.
                    if (delayMin >= 10) {
                        if (pendingDest == null) { pendingDest = to; pendingLabel = FASTER; showTurn() } // a tap reopens Maps, which reroutes
                        speak("Heavy traffic: $delayMin minutes slower, arriving $eta. Tap the route card for a faster way.")
                    } else speak("Traffic adds $delayMin minutes on the way. Arriving about $eta.")
                } else if (delayMin < 3 && routeDelaySaid >= 5) {
                    routeDelaySaid = delayMin
                    speak("Traffic has cleared. Arriving about $eta.")
                }
            }
        }.start()
    }

    private fun openApps() = startActivity(Intent(this, AppsActivity::class.java))
    private fun openSystem() = startActivity(Intent(this, SystemActivity::class.java))

    private fun mediaKey(code: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    // ---- Media and next turn ----------------------------------------------------------------

    private val mediaCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = showMedia()
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            duck.state(state?.state == PlaybackState.STATE_PLAYING, state?.state == PlaybackState.STATE_PAUSED)
            showMedia()
        }
    }

    private fun watchMedia() {
        if (!mediaWatching) {
            val msm = getSystemService(MediaSessionManager::class.java)
            val cn = ComponentName(this, CarListener::class.java)
            try {
                msm.addOnActiveSessionsChangedListener({ bindMedia(it?.firstOrNull()) }, cn)
                bindMedia(msm.getActiveSessions(cn).firstOrNull())
                mediaWatching = true
            } catch (e: SecurityException) {
                // Notification access not granted yet; System › Allow music and next-turn access.
            }
        }
        showMedia()
    }

    private var artKey: String? = null // the track the art shows: title, artist, album, whether it has a cover
    private var artCover = false // the art shows a cover (not the icon): a new one crossfades over it

    private fun bindMedia(c: MediaController?) {
        // Which app holds the session the car's buttons and voice control (the Bluetooth sink's, as expected [UNVERIFIED]).
        if (c?.packageName != media?.packageName) Log.i(TAG, "media session: ${c?.packageName ?: "none"}")
        media?.unregisterCallback(mediaCallback)
        media = c
        c?.registerCallback(mediaCallback, ui)
        showMedia()
    }

    /** The Pixel's np when the car's music goes there (1.1 H), else null: the Bluetooth session as before. */
    private fun npNow() = np?.takeIf { prefs.getBoolean("pixel_music", false) && NowPlaying.viaPixel(link.connected, it) }

    private fun showMedia() {
        val p = npNow()
        val m = if (p != null) null else media?.metadata
        val title = p?.ti ?: m?.getString(MediaMetadata.METADATA_KEY_TITLE)
        val artist = p?.ar ?: m?.getString(MediaMetadata.METADATA_KEY_ARTIST)
        // Boarding music is YouTube Music on the Pixel (or the iPhone) over Bluetooth: its session shows here like any other.
        val t = if (title.isNullOrBlank()) "Nothing playing" else title
        val sub = artist?.takeIf { it.isNotBlank() && !title.isNullOrBlank() } ?: p?.app ?: media?.packageName?.let { appLabel(it) }.orEmpty()
        song.text = t; song2.text = t
        songSub.text = sub; songSub2.text = sub
        val cover = if (p != null) npArt else m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        // The art changes only with the track (every playback change brings a new copy of the same bitmap): set once, and
        // a new cover crossfades over the last one in 200 ms, at any speed (Uvin, 2026-12-23: the rule 5 exception for cover art).
        val key = "$title|$artist|${m?.getString(MediaMetadata.METADATA_KEY_ALBUM)}|${cover != null}"
        if (key != artKey) {
            val fade = cover != null && artCover && prefs.getBoolean("art_fade", false) // off until checked on the player (no media session on the emulator)
            artKey = key; artCover = cover != null
            // Once per track, at display size: the shorter side to the bigger box's 120 dp (centerCrop), never larger than it came.
            // ponytail: scaled on the main thread, a few ms once per track; move to a worker if Diagnostics › Jank shows it.
            val px = 120 * resources.displayMetrics.density
            val shown = cover?.let { b -> (px / minOf(b.width, b.height)).takeIf { it < 1f }?.let { k ->
                android.graphics.Bitmap.createScaledBitmap(b, (b.width * k).roundToInt().coerceAtLeast(1), (b.height * k).roundToInt().coerceAtLeast(1), true) } ?: b }
            listOf(art to R.drawable.ic_plane, art2 to R.drawable.ic_music_note).forEach { (v, icon) ->
                if (cover == null) { v.setImageResource(icon); val p = (22 * resources.displayMetrics.density).toInt(); v.setPadding(p, p, p, p); return@forEach }
                val new = android.graphics.drawable.BitmapDrawable(resources, shown)
                val old = v.drawable.let { (it as? android.graphics.drawable.TransitionDrawable)?.getDrawable(1) ?: it }
                v.setPadding(0, 0, 0, 0)
                if (fade && old != null) android.graphics.drawable.TransitionDrawable(arrayOf(old, new)).also { it.isCrossFadeEnabled = true; v.setImageDrawable(it); it.startTransition(200) }
                else v.setImageDrawable(new)
            }
        }
        mediaState = if (p != null) null else media?.playbackState // cached here (session callbacks), read every second by mediaProgress()
        mediaDurMs = p?.dur ?: m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val playing = p?.playing ?: (mediaState?.state == PlaybackState.STATE_PLAYING)
        playPause.setImageResource(if (playing) R.drawable.ic_pause2 else R.drawable.ic_play)
        playPause.contentDescription = if (playing) "Pause" else "Play"
        mediaProgress()
        showNpPanel()
    }

    /** 1.1 H: [a] to the Pixel's player as mc (cid, resends) when the music goes there; false: the caller uses Bluetooth. */
    private fun pixelMc(a: String, ms: Long = 0): Boolean {
        if (npNow() == null || a !in NowPlaying.MC) return false
        // The head unit plays the phone only while its Bluetooth sink holds audio focus; a play through the sink's own session
        // makes it take focus back (and sends AVRCP play), so the Pixel's play isn't paused again at once.
        if (a == "play") btPlay()
        return link.command(JSONObject().put("t", "mc").put("a", a).apply { if (a == "seek") put("ms", ms) })
    }

    private var btPlayAt = 0L

    /** AVRCP play on the Bluetooth sink session: the sink requests audio focus, then tells the phone to play. At most every 3 s. */
    private fun btPlay() {
        val c = media?.takeIf { it.packageName == BT_SINK } ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - btPlayAt < 3000) return
        btPlayAt = now
        c.transportControls.play()
    }

    private var npViews: Array<View>? = null // cover, title, artist, app, bar, fill, times, play

    /**
     * The Now Playing panel (1.1 H), full screen over the cockpit, made on first use. Nothing in it animates: the bar and
     * times step once a second with mediaProgress, titles cut with an ellipsis, never a marquee (rule 5).
     */
    private fun openNpPanel() {
        val d = resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        fun label(size: Float, weight: Int, color: Int) = TextView(this).apply {
            textSize = size; setTextColor(color); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            typeface = resources.getFont(if (weight >= 600) R.font.exo2_600 else R.font.exo2_400)
        }
        fun btn(icon: Int, desc: String, size: Int, go: () -> Unit) = ImageButton(this).apply {
            setImageResource(icon); contentDescription = desc; setBackgroundResource(R.drawable.bg_glass); scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(px(14), px(14), px(14), px(14)); setOnClickListener { go() }
            layoutParams = LinearLayout.LayoutParams(px(size), px(size)).apply { marginEnd = px(20) }
        }
        val root = npPanel ?: FrameLayout(this).apply {
            setBackgroundColor(0xF20B1630.toInt()); isClickable = true // over the cockpit, takes every touch
            val cover = ImageView(this@MainActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundResource(R.drawable.bg_glass) }
            val title = label(34f, 700, 0xFFFFFFFF.toInt())
            val artist = label(24f, 400, getColor(R.color.text))
            val app = label(18f, 400, 0xFF45C8F5.toInt())
            val bar = FrameLayout(this@MainActivity).apply { setBackgroundColor(0x33FFFFFF) }
            val fill = View(this@MainActivity).apply { setBackgroundColor(0xFF45C8F5.toInt()) }
            bar.addView(fill, FrameLayout.LayoutParams(0, -1))
            bar.setOnTouchListener { v, e -> // a tap on the bar seeks the Pixel's player
                if (e.action == android.view.MotionEvent.ACTION_UP && mediaDurMs > 0 && v.width > 0) pixelMc("seek", (mediaDurMs * e.x / v.width).toLong().coerceIn(0, mediaDurMs))
                true
            }
            val times = label(18f, 500, getColor(R.color.text)).apply { fontFeatureSettings = "'tnum'" }
            val play = btn(R.drawable.ic_play, "Play", 88) { pixelMc(if (np?.playing == true) "pause" else "play") }
            val col = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(title); addView(artist); addView(app)
                addView(bar, LinearLayout.LayoutParams(-1, px(10)).apply { topMargin = px(36) })
                addView(times, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(8) })
                addView(LinearLayout(this@MainActivity).apply {
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    addView(btn(R.drawable.ic_prev, "Previous", 72) { pixelMc("previous") })
                    addView(play)
                    addView(btn(R.drawable.ic_next, "Next", 72) { pixelMc("next") })
                }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(28) })
                addView(TextView(this@MainActivity).apply { // the player's own music app, what the Music tile opened before 1.1
                    text = "Player app"; textSize = 18f; setTextColor(0xFFFFFFFF.toInt()); setBackgroundResource(R.drawable.bg_glass_pill)
                    gravity = android.view.Gravity.CENTER; minHeight = px(48); setPadding(px(22), 0, px(22), 0)
                    setOnClickListener { MUSIC_APPS.firstNotNullOfOrNull { packageManager.getLaunchIntentForPackage(it) }?.let { start(it) } }
                }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(28) })
            }
            addView(cover, FrameLayout.LayoutParams(px(400), px(400)).apply { gravity = android.view.Gravity.CENTER_VERTICAL; marginStart = px(64) })
            addView(col, FrameLayout.LayoutParams(-1, -2).apply { gravity = android.view.Gravity.CENTER_VERTICAL; marginStart = px(520); marginEnd = px(64) })
            addView(btn(R.drawable.ic_close, "Close", 64) { npPanel?.visibility = View.GONE }.apply { layoutParams = FrameLayout.LayoutParams(px(64), px(64)).apply { gravity = android.view.Gravity.END; topMargin = px(24); marginEnd = px(24) } })
            npViews = arrayOf(cover, title, artist, app, bar, fill, times, play)
            findViewById<FrameLayout>(android.R.id.content).addView(this, FrameLayout.LayoutParams(-1, -1))
            npPanel = this
        }
        root.visibility = View.VISIBLE
        root.bringToFront()
        showNpPanel()
    }

    /** The panel's words and cover, from the Pixel's np (or "Connect the Pixel" with the link down). */
    private fun showNpPanel() {
        val v = npViews ?: return
        if (npPanel?.visibility != View.VISIBLE) return
        val p = npNow()
        (v[1] as TextView).text = p?.ti?.ifBlank { null } ?: if (p == null) "Connect the Pixel" else "Nothing playing"
        (v[2] as TextView).text = p?.ar.orEmpty()
        (v[3] as TextView).text = p?.app.orEmpty()
        val art = npArt.takeIf { p != null }
        (v[0] as ImageView).apply { if (art != null) setImageBitmap(art) else setImageResource(R.drawable.ic_music_note) }
        (v[7] as ImageButton).apply { setImageResource(if (p?.playing == true) R.drawable.ic_pause2 else R.drawable.ic_play); contentDescription = if (p?.playing == true) "Pause" else "Play" }
        npProgress(p)
    }

    /** The panel's bar and times, once a second (mediaProgress's tick): a step, never a smooth move. */
    private fun npProgress(p: NowPlaying.Np?) {
        val v = npViews ?: return
        if (npPanel?.visibility != View.VISIBLE) return
        val dur = p?.dur ?: 0L
        val pos = p?.posAt(SystemClock.elapsedRealtime()) ?: 0L
        val w = v[4].width
        val nw = if (w > 0 && dur > 0) (w * pos / dur).toInt() else 0
        if (v[5].layoutParams.width != nw) v[5].layoutParams = v[5].layoutParams.apply { width = nw }
        fun mmss(ms: Long) = String.format(Locale.UK, "%d:%02d", ms / 60000, ms / 1000 % 60)
        (v[6] as TextView).text = if (dur > 0) "${mmss(pos)} / ${mmss(dur)}" else ""
    }

    private fun appLabel(pkg: String): String? = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { null }

    /** The playing track's position, when the session reports a duration; hidden otherwise. */
    private fun mediaProgress() {
        val st = mediaState
        val dur = mediaDurMs
        val p = npNow()
        npProgress(p)
        if ((st == null && p == null) || dur <= 0) { mediaBar.visibility = View.INVISIBLE; mediaTimes.visibility = View.INVISIBLE; return }
        var pos = p?.posAt(SystemClock.elapsedRealtime()) ?: st!!.position
        if (p == null && st!!.state == PlaybackState.STATE_PLAYING) pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        pos = pos.coerceIn(0, dur)
        mediaBar.visibility = View.VISIBLE; mediaTimes.visibility = View.VISIBLE
        val w = mediaBar.width
        val nw = if (w > 0) (w * pos / dur).toInt() else 0
        if (w > 0 && mediaFill.layoutParams.width != nw) mediaFill.layoutParams = mediaFill.layoutParams.apply { width = nw }
        fun mmss(ms: Long) = String.format(Locale.UK, "%d:%02d", ms / 60000, ms / 1000 % 60)
        setText(mediaPos, mmss(pos)); setText(mediaDur, mmss(dur))
    }

    private fun showTurn() {
        val t = CarListener.turn ?: pendingDest?.let { if (pendingLabel == FASTER) "Heavy traffic on the way. Tap for a faster route." else "From $pendingFrom: $pendingLabel. Tap to go." }
            ?: if (msgChip) "Message from $msgFrom. Tap to read." else null
        turn.text = t.orEmpty()
        turn.visibility = if (t == null) View.INVISIBLE else View.VISIBLE // keeps its slot in the top bar
    }

    // ---- Driving guidance: Aqua One speaks Google Maps' next manoeuvre --------------------------
    // Announce each new manoeuvre once, then "now" as it arrives. Mute Maps' own voice to avoid doubling.

    private var announced: String? = null
    private var calledNow: String? = null

    private fun guide() {
        val raw = CarListener.turn
        if (raw == null) { announced = null; calledNow = null; return }
        val (metres, step) = CarListener.split(raw)
        if (step.isEmpty()) return
        if ("arrived" in step.lowercase(Locale.UK)) {
            if (announced != step) { announced = step; speak("You've arrived.", guidance = true) }
            return
        }
        if (step != announced) {
            announced = step
            calledNow = null
            speak(if (metres == null || metres <= NOW_METRES) "$step." else "${inDistance(metres)}, ${step.replaceFirstChar { it.lowercase() }}.", guidance = true)
        } else if (metres != null && metres <= NOW_METRES && calledNow != step) {
            calledNow = step
            speak(step.substringBefore(" onto ").substringBefore(" toward ").substringBefore(" on ") + " now.", guidance = true)
        }
    }

    private fun inDistance(m: Int) =
        if (m < 1000) "In ${(m + 5) / 10 * 10} metres"
        else "In ${String.format(Locale.UK, "%.1f", m / 1000f).removeSuffix(".0")} kilometres"

    // ---- Today, status line, press feedback -------------------------------------------------

    private var todayMetres = 0f
    private var todaySeconds = 0L
    private var todayKey = ""
    private var ticks = 0

    private fun saveToday() {
        val key = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        if (todayKey != key) { // first run or a new day: load, or start from zero
            val same = prefs.getString("today_date", null) == key
            todayMetres = if (same) prefs.getFloat("today_m", 0f) else 0f
            todaySeconds = if (same) prefs.getLong("today_s", 0L) else 0L
            todayKey = key
        }
        prefs.edit().putString("today_date", key).putFloat("today_m", todayMetres).putLong("today_s", todaySeconds).apply()
    }

    private fun todayText(): String {
        val km = String.format(Locale.UK, "%.1f", todayMetres / 1000f)
        return "Today $km km · ${todaySeconds / 3600}:${String.format(Locale.US, "%02d", todaySeconds / 60 % 60)}"
    }

    private fun updateStatus() {
        if (todayKey.isEmpty()) saveToday()
        val cm = getSystemService(ConnectivityManager::class.java)
        val was = online
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        // VALIDATED: the network really reaches the internet (an iPhone hotspot with mobile data off doesn't).
        online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        netRoute = when {
            caps == null || !online -> "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "Bluetooth"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "other"
        }
        if (was && !online && Telegram.offlineSince == 0L) Telegram.offlineSince = System.currentTimeMillis()
        if (!was && online) { Telegram.freshNow = true; updateHq(); pollTelegram() } // back online: card, menu, keyboard now
        restoreWeather()
        cockpit()
    }

    /** Big number, small unit, as the design's stats row: "18.4 km today". */
    private fun stat(v: String, unit: String) = android.text.SpannableString("$v $unit").apply {
        setSpan(android.text.style.AbsoluteSizeSpan(11, true), v.length, length, 0)
        setSpan(android.text.style.ForegroundColorSpan(getColor(R.color.text2)), v.length, length, 0)
    }
    private fun setText(v: TextView, t: CharSequence) { if (v.text.toString() != t.toString()) v.text = t }
    /** The link tile's dot as the Connections dot: grey (no Pixel paired), green, amber, red (the Pixel down). */
    private fun connDot(v: TextView, level: Int) {
        if (v.tag != level) { v.tag = level; v.setCompoundDrawablesRelativeWithIntrinsicBounds(when (level) { 0 -> R.drawable.bg_dot_green; 1 -> R.drawable.bg_dot_amber; 2 -> R.drawable.bg_dot_red; else -> R.drawable.bg_dot_grey }, 0, 0, 0) }
    }

    @Volatile private var btAudioWas: Int? = null // the profile that listed the A2DP device, logged when it changes (never the name)
    @Volatile private var btName: String? = null // the A2DP device's name (shown, never logged), null: none
    @Volatile private var wifiBand: String? = null
    @Volatile private var wifiSpeed = -1
    @Volatile private var phoneUp = false // ownerPhone() from the probe, for the cockpit's Phone tile

    // Binder calls into system_server (Bluetooth, Wi-Fi, the call state) run here, never on the main thread (16 ms).
    private val probeThread = HandlerThread("aqua-probe").apply { start() }
    private val probe = Handler(probeThread.looper)

    /**
     * Once a second from the tick, on the probe thread: the call state ([callNow]), the owner's phone ([phoneUp], the
     * Phone tile), Bluetooth audio, and with the Connections dot on (its only reader) the Wi-Fi band for [connectionsNow].
     * Bluetooth audio is the A2DP sink (profile 11, the player's) or A2DP (2), whichever lists a device. [proxies] is the
     * tick's copy of [btProxies].
     */
    @android.annotation.SuppressLint("MissingPermission") // BLUETOOTH is granted at install on the player's Android 11
    private fun probeNow(proxies: List<Pair<Int, BluetoothProfile>>, dot: Boolean) {
        if (isDestroyed) return
        callNow = inCall(proxies)
        phoneUp = ownerPhone(proxies)
        val audio = try { proxies.filter { it.first == 11 || it.first == BluetoothProfile.A2DP }.firstNotNullOfOrNull { (p, x) -> x.connectedDevices.firstOrNull()?.let { p to it } } }
            catch (e: SecurityException) { null }
        if (audio?.first != btAudioWas) { btAudioWas = audio?.first; Log.i(TAG, "bluetooth audio: " + (audio?.let { "connected, profile ${it.first}" } ?: "none")) }
        btName = audio?.let { (try { it.second.name } catch (e: SecurityException) { null }) ?: "connected" } // the self-test reads btAudioWas too
        if (!dot) return
        @Suppress("DEPRECATION") // getConnectionInfo: the player is API 30, where NetworkCapabilities carries no WifiInfo
        val wi = try { applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo } catch (e: Exception) { null }
        wifiBand = wi?.frequency?.let(Connections::band); wifiSpeed = wi?.linkSpeed ?: -1
    }

    /** Part 1: System › Diagnostics › Connections and the cockpit's one dot, from [cockpit] with the dot on; no binder call here. */
    private fun connectionsNow(): Int {
        val wall = System.currentTimeMillis()
        val tg = Telegram.linked(this)
        val tgAge = Telegram.lastContactAt.takeIf { it > 0 }?.let { (wall - it) / 1000 }
        val liveAge = Live.sentWall.takeIf { it > 0 }?.let { (wall - it) / 1000 }
        val btName = btName
        val band = wifiBand
        val rtt = link.clock.rttMs
        connections = listOf(
            "Pixel " + if (!link.connected) "down" else if (rtt >= 0) "$rtt ms" else "up",
            "Internet " + if (online) "validated ($netRoute)" else "offline",
            "Telegram " + if (!tg) "not linked" else tgAge?.let { "reached $it s ago" } ?: "not reached yet",
            "Live " + (liveAge?.let { "sent $it s ago" } ?: "not sent yet") + ", last ${Live.lastResult}",
            "Bluetooth audio " + (btName ?: "none"),
            "Wi-Fi " + (if (band != null) "$band, $wifiSpeed Mbps" else "not joined") + ", lock $wifiLock",
        ).joinToString(" · ")
        val ok = listOf(online, !tg || (tgAge != null && tgAge < 60), !tg || (liveAge != null && liveAge < 120 && Live.lastOk), btName != null, band != null)
        return Connections.level(prefs.getBoolean("link_paired", false), link.connected, ok)
    }

    /** A pre-flight light: the tile's dot, green when its system is up, grey until then. Changed only when it flips. */
    private fun light(v: TextView, on: Boolean) { if (v.tag != on) { v.tag = on; v.setCompoundDrawablesRelativeWithIntrinsicBounds(if (on) R.drawable.bg_dot_green else R.drawable.bg_dot_grey, 0, 0, 0) } }

    /** Altitude from a fresh GNSS fix only: Wi-Fi fixes carry made-up altitudes (-86 m was seen). */
    private fun altitude(): Int? = baroAlt?.takeIf { SystemClock.elapsedRealtime() - baroAt < 15_000 }?.roundToInt()
        ?: lastLoc?.takeIf { (it.provider == LocationManager.GPS_PROVIDER || it.provider == PIXEL) && it.hasAltitude() && SystemClock.elapsedRealtime() - fixAt < 10_000 }
            ?.altitude?.roundToInt()

    /** Arrival at the planned destination: flight time and score aloud, the boarding pass to Trips. */
    private fun land() {
        val mins = if (moveStartAt > 0) ((SystemClock.elapsedRealtime() - moveStartAt) / 60_000).toInt() else 0
        val score = Logbook.score(this)
        if (announceOn()) speak(listOfNotNull("Welcome to $flightLabel.", if (mins > 0) "Flight time $mins minutes." else null,
            score?.let { "Flight score $it." }, "Thank you for flying IAMUVIN Airlines.").joinToString(" "), id = CABIN)
        val now = System.currentTimeMillis()
        Telegram.send(this, listOfNotNull("Boarding pass · IAMUVIN Airlines ${flightNo()}", "${bpDep.text} → ${code(flightLabel)} ($flightLabel)",
            "Arrived ${hm(now)}" + if (mins > 0) " · $mins min" else "", score?.let { "Flight score $it" }).joinToString("\n"), "Trips")
        turbulenceSaid = false; altSaid.clear()
    }

    /** board, taxi (under 15 km/h in the first 2 min of moving), flight, arrive (stopped near the destination, or a trip just ended). */
    private fun phase(): String {
        val now = SystemClock.elapsedRealtime()
        if (kmh >= MOVING_KMH) {
            if (moveStartAt == 0L) { moveStartAt = now; arrivedAt = 0L }
            return if (now - moveStartAt < 120_000 && kmh < 15f) "taxi" else "flight"
        }
        val near = flightTo?.let { to -> lastLoc?.let { l -> to.split(',').let { p -> distanceM(l.latitude, l.longitude, p[0].toDouble(), p[1].toDouble()) } } }
        if (moveStartAt > 0 && stoppedSince > 0 && now - stoppedSince > 60_000) {
            if (near != null && near < 150) { arrivedAt = now; land(); clearFlight() } // landed
            moveStartAt = 0L // a stop over a minute ends the taxi window; the next movement starts a new one
        }
        return if (arrivedAt > 0 && now - arrivedAt < 10 * 60_000) "arrive" else "board"
    }
    private fun distanceM(a: Double, b: Double, c: Double, d: Double) = FloatArray(1).also { Location.distanceBetween(a, b, c, d, it) }[0]

    /** The saved place's coordinates: "home" from setup, the rest by lower-case name. */
    private fun placeAt(name: String): String? =
        if (name.equals("home", true)) prefs.getString("home", null) else places().optString(name.lowercase(Locale.UK)).ifEmpty { null }

    /** Where the car is, by name: a saved place within 300 m, else the road, else null. */
    private fun hereName(): String? {
        val l = lastLoc ?: return null
        return placeNear(l.latitude, l.longitude) ?: pixelPlace?.takeIf { SystemClock.elapsedRealtime() - pixelPlaceAt < 10 * 60_000 } ?: Roads.road?.name
    }

    /** The saved place (or Home) within 300 m of a point, title case; null when none. */
    private fun placeNear(la: Double, lo: Double): String? {
        val all = places().let { p -> p.keys().asSequence().map { it to p.getString(it) }.toList() } + listOfNotNull(prefs.getString("home", null)?.let { "home" to it })
        return all.firstOrNull { (_, at) -> at.split(',').let { p -> distanceM(la, lo, p[0].toDouble(), p[1].toDouble()) < 300 } }
            ?.first?.replaceFirstChar { c -> c.titlecase(Locale.UK) }
    }

    private fun hm(t: Long) = SimpleDateFormat(if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm", Locale.US).format(Date(t))

    /** Everything on both screens that isn't the speed: refreshed once a second, from real values or "—". */
    private fun cockpit() {
        val score = Logbook.score(this)
        val alt = altitude()
        setText(today, stat(String.format(Locale.UK, "%.1f", todayMetres / 1000f), "km today"))
        setText(statScore, stat(score?.toString() ?: "—", "score"))
        setText(statAlt, stat(alt?.toString() ?: "—", "m alt"))
        // GPS: the chip, the iPhone or a Wi-Fi estimate; hotspot; next service. The Pixel tile waits for Aqua One Link.
        val pb = pixelBat
        // Pre-flight lights (0.8.3): Link, GPS, Internet, Phone, each grey until its system is up, then green.
        setText(tilePixel, if (!link.connected) "—" else if (pb != null) "$pb%" else "Up")
        val dotOn = prefs.getBoolean("conn_dot", true)
        val vp = visionPaused()
        liveOffer = liveOk()
        setText(tilePixelL, when { vp -> "Link · Vision paused"; liveOffer -> "Live camera · tap"; link.connected -> if (pixelChg) "Link · Pixel charging" else "Link · Pixel battery"; dotOn && carPlayWifi -> "CarPlay has the Wi-Fi"
            prefs.getBoolean("link_paired", false) -> "Link down"; else -> "Pixel not linked" })
        if (dotOn) connDot(tilePixel, connectionsNow()) else { light(tilePixel, link.connected); connections = "not read (Connections dot off)" }
        // Linked and parked with Live view on, the Pixel tile offers the live camera (above); this card only ever joins the hotspot.
        val cp = if (prefs.getBoolean("link_paired", false) && !link.connected && !glance && startedAt > 0
            && SystemClock.elapsedRealtime() - startedAt > 20_000) View.VISIBLE else View.GONE
        if (connectPixel.visibility != cp) { connectPixel.visibility = cp; ui.post { placeMap() } } // the map box stops above it
        setText(tileGps, when { speedKnown && speedSource == "Pixel" -> "Pixel"; SystemClock.elapsedRealtime() - gpsChipAt < 5000 -> "$satsUsed sats"; speedKnown && speedSource == "iPhone" -> "iPhone"
            speedKnown && speedSource == "fused" -> "Wi-Fi"; satsInView > 0 -> "$satsInView seen"; else -> "No fix" })
        light(tileGps, SystemClock.elapsedRealtime() - fixAt < 5000)
        setText(gpsLine, if (speedKnown) roadLine() ?: gpsWords().replaceFirstChar { it.uppercase() } else gpsTrouble())
        setText(tileNet, if (online) "Online" else "Offline")
        setText(tileNetL, if (online) "Internet via $netRoute" else if (Telegram.linked(this)) "Messages wait" else "No internet")
        light(tileNet, online)
        val phone = phoneUp
        setText(tilePhone, if (phone) "iPhone" else "—")
        setText(tilePhoneL, if (phone) "Phone connected" else "No phone")
        light(tilePhone, phone)
        // Flight phase strip and badge
        val ph = phase()
        phases.forEach { (k, v) ->
            v.setBackgroundResource(if (k == ph) R.drawable.bg_phase_sel else 0)
            v.setTextColor(getColor(if (k == ph) R.color.text else R.color.text2))
        }
        setText(flightPhase, when (ph) { "taxi" -> "Taxiing"; "arrive" -> "Arrived"; else -> "In flight" })
        bellDot.visibility = if (msgCount > 0) View.VISIBLE else View.GONE
        bell.contentDescription = if (msgCount > 0) "Messages, $msgCount new" else "Messages"
        // Boarding pass, ETA ring, flight progress: only from a planned destination and Google's traffic-aware time.
        val now = System.currentTimeMillis()
        val here = hereName()
        val left = flightLeft()
        val fresh = left >= 0
        val dep = here?.let { code(it) } ?: "—"
        val arr = if (flightQ != null) code(flightLabel) else "—"
        setText(bpDep, dep); setText(bpDepName, here ?: "Here")
        setText(bpArr, arr); setText(bpArrName, if (flightQ != null) flightLabel else "Pick a destination")
        setText(bpDepart, hm(if (moveStartAt > 0) now - (SystemClock.elapsedRealtime() - moveStartAt) else now))
        setText(bpFlight, if (left >= 0) "${(flightSecs + 59) / 60} min" else "—")
        setText(bpArrive, if (left >= 0) hm(now + left * 1000) else "—")
        setText(bpRoute, Roads.road?.let { it.name ?: it.ref } ?: "—")
        setText(etaMin, if (left >= 0) "${(left + 59) / 60} min" else "—")
        val cal = calNext?.takeIf { it.third > now && it.third - now < 3 * 3600_000L }
        setText(etaTo, when { flightQ != null -> "to $flightLabel"; cal != null -> "${cal.first} ${hm(cal.third)}"; else -> "no route" })
        setText(fpDep, dep); setText(fpArr, arr)
        val end = if (flightQ != null || pendingDest != null || CarListener.turn != null) View.VISIBLE else View.GONE // End trip: something to end
        if (endTripBtn.visibility != end) { endTripBtn.visibility = end; endTripPassBtn.visibility = end; passLabel.visibility = if (end == View.VISIBLE) View.GONE else View.VISIBLE } // the pass's head stays one line
        setText(fpArrive, if (left >= 0) hm(now + left * 1000) else "—")
        setText(fpLeft, if (left >= 0) "${(left + 59) / 60} min" else "—")
        setText(fpDist, if (fresh && flightMeters > 0) String.format(Locale.UK, "%.1f km", metresLeft(left) / 1000f) else "—")
        val frac = if (flightTotal > 0 && flightMeters > 0) (1f - flightMeters.toFloat() / flightTotal).coerceIn(0f, 1f) else 0f
        val w = fpTrack.width
        if (w > 0) {
            val nw = (w * frac).roundToInt()
            if (fpFill.layoutParams.width != nw) fpFill.layoutParams = fpFill.layoutParams.apply { width = nw }
            fpPlane.translationX = (w - fpPlane.width) * frac
        }
        // In flight: the limit sign, the road, the cabin.
        setText(limitSign, limit().toString())
        limitSign.contentDescription = "Limit ${limit()}"
        setText(roadBig, (if (visionPaused()) "Vision paused · " else "") +
            (roadLine() ?: gpsWords().replaceFirstChar { it.uppercase() }))
        setText(cabAlt, stat(alt?.toString() ?: "—", "m"))
        setText(cabScore, score?.toString() ?: "—")
        setText(cabAir, if (SystemClock.elapsedRealtime() - harshAt < 60_000) "Turbulence" else "Smooth")
        mediaProgress()
        mapSecond()
        placeRoad()
        visionLine = visionDiag()
        roadState = when {
            !prefs.getBoolean("road_view", false) -> if (roadState.startsWith("switched off")) roadState else "off"
            !roadOk() -> prefs.getString("road_test", null)?.substringAfter(' ')?.let { "not drawing: $it" } ?: "self-test running"
            roadBox?.visibility == View.VISIBLE -> "drawing; render jank ${roadView?.guard?.pct?.takeIf { it >= 0 }?.let { String.format(Locale.UK, "%.1f%%", it) } ?: "measuring"}, main ${mainGuard.pct.takeIf { it >= 0 }?.let { String.format(Locale.UK, "%.1f%%", it) } ?: "measuring"} over the last minute"
            else -> "ready (${prefs.getString("road_test", "").orEmpty().substringAfter(' ')}); shown in flight while Vision Live runs"
        }
        val parked = kmh < MOVING_KMH // Cinema: under 5 km/h only (lessons.md 2026-12-22, video parked only)
        listOf(appCinema, moreCinema).forEach { if (it.isEnabled != parked) { it.isEnabled = parked; it.alpha = if (parked) 1f else 0.35f } }
    }

    /** No speed yet: say why, so a loose antenna reads as one ("Finding GPS" vs "GPS weak · 21 dB · check antenna"). */
    private fun gpsTrouble(): String = when {
        satsInView == 0 -> "No satellites · check GPS antenna"
        satsUsed == 0 && cn0 in 1f..25f -> "GPS weak · ${cn0.toInt()} dB · check antenna"
        else -> "Finding GPS · $satsInView sats"
    }

    private fun statusLine() = listOfNotNull(gpsWords().replaceFirstChar { it.uppercase() },
        if (online) "Online" else "Offline", if (Telegram.linked(this)) "Telegram" else null).joinToString(" · ")

    // ---- IAMUVIN Airlines: announcements, flights, map, messages ------------------------------------

    private fun announceOn() = prefs.getBoolean("announce", true)
    /** "UV" and the plate's digits (ABC 1234 → UV 1234); "UV" alone without a plate. */
    private fun flightNo() = ("UV " + prefs.getString("plate", "").orEmpty().filter { it.isDigit() }).trim()
    /** "U V seven zero one four": TTS would say "seven thousand and fourteen". */
    private fun spokenFlight() = "U V " + flightNo().filter { it.isDigit() }.map { DIGITS[it - '0'] }.joinToString(" ")
    private fun showAnnounceSwitch() {
        val on = announceOn()
        annSwitch.setBackgroundResource(if (on) R.drawable.bg_switch_on else R.drawable.bg_switch_off)
        (annKnob.layoutParams as FrameLayout.LayoutParams).gravity = (if (on) android.view.Gravity.END else android.view.Gravity.START) or android.view.Gravity.CENTER_VERTICAL
        annKnob.requestLayout()
        annSwitch.contentDescription = if (on) "Announcements on" else "Announcements off"
    }

    /** The captain's announcement over the cockpit: parked only (it covers the speed, and its voice bars move). */
    private fun showAnnounce(text: String) {
        if (glance || kmh >= MOVING_KMH || !announceOn()) return
        annHead.text = listOfNotNull("IAMUVIN AIRLINES", "FLIGHT ${flightNo()}",
            flightQ?.let { "${bpDep.text} → ${code(flightLabel)}" }).joinToString("  ·  ")
        annCaptain.text = "${greetWord()}, this is your captain speaking."
        annText.text = text
        if (announce.visibility != View.VISIBLE) {
            if (announce.background == null) announce.setBackgroundResource(R.drawable.bg_announce) // decoded at first use, not at cold start (coldstart.md 2)
            announce.visibility = View.VISIBLE
            annAnim = (0 until annBars.childCount).map { i ->
                val bar = annBars.getChildAt(i)
                ValueAnimator.ofFloat(0.35f, 1f).apply {
                    duration = 520; startDelay = i * 120L
                    repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE
                    addUpdateListener { bar.scaleY = it.animatedValue as Float }
                    start()
                }
            }
        }
    }
    private fun hideAnnounce() {
        if (announce.visibility != View.VISIBLE) return
        annAnim.forEach { it.cancel() }
        annAnim = emptyList()
        announce.visibility = View.GONE
    }

    /** A destination chip or the ETA ring: one tap sets the flight and shows the boarding briefing with Go (1.0: was three taps). */
    private fun planFlight(name: String, coords: String? = null) {
        val at = coords ?: placeAt(name) ?: run {
            info(name, "No ${name.lowercase(Locale.UK)} saved yet. Park there and pick Navigate › Save this spot, named ${name.lowercase(Locale.UK)}.")
            return
        }
        setFlight(name, at)
        startFlight()
    }

    /**
     * The one destination every path sets (A1, 1.0): chips, the Navigate list, voice, the route card, the Pixel, Telegram.
     * The boarding pass, ETA ring, flight progress, landing check, snap d and the map all read it. [q] is "lat,lng" or
     * a place as said; a spoken place gets its coordinates from the route's end, so the landing check still works.
     */
    private fun setFlight(label: String, q: String) {
        val now = SystemClock.elapsedRealtime()
        if (flightQ == q && flightSecs > 0 && now - flightAt < 5 * 60_000) return // fresh already: no second Google call
        flightQ = q; flightLabel = label.trim().take(40).ifEmpty { "Destination" }
        flightTo = q.takeIf { COORDS.matches(it) }; flightLine = null
        flightSecs = 0; flightMeters = 0; flightTotal = 0
        if (pendingDest == q) { pendingDest = null; showTurn() }
        showDestSel()
        cockpit()
        syncKey = null; pixelSync(now) // the Pixel and the Mini App see the new d at once
        val l = lastLoc ?: return
        if (!online || !Vault.has(this, "google_key")) return
        Thread {
            val r = try { Roads.routeDelay(this, l.latitude, l.longitude, q) } catch (e: Exception) { null }
            runOnUiThread {
                if (r == null || flightQ != q || isDestroyed) return@runOnUiThread
                flightSecs = r.secs; flightMeters = r.metres; flightTotal = flightMeters; flightAt = SystemClock.elapsedRealtime()
                if (flightTo == null && r.endLa != null && r.endLo != null) flightTo = String.format(Locale.US, "%.6f,%.6f", r.endLa, r.endLo)
                flightLine = r.polyline
                cockpit()
                syncKey = null
            }
        }.start()
    }

    /** The boarding pass: the captain's flight briefing, then "Cleared for take-off" opens Google Maps. */
    private fun startFlight() {
        if (flightQ == null) { info("Boarding pass", "Pick a destination on the Captain Aqua card first: Home or Office."); return }
        val mins = if (flightSecs > 0) (flightSecs + 59) / 60 else null
        val via = Roads.road?.name?.let { " via $it" }.orEmpty()
        val traffic = when { trafficMin >= 10 -> ", with heavy traffic"; trafficMin >= 5 -> ", with moderate traffic"; else -> "" }
        val wx = weatherLine?.takeIf { System.currentTimeMillis() - prefs.getLong("wx_at", 0L) < 2 * 3600_000L }
        // A tap (pass, chip, ETA ring) is the driver asking: without replying, the 60 s no-repeat rule dropped a second
        // briefing for the same place, so the pass did nothing at all (buttons_e2e A4, 2026-12-22).
        val r = replying
        replying = true
        if (sinhala()) speak(Sinhala.SEAT_BELT, id = FLIGHT) // its own line, so the Sinhala voice says it
        speak(listOfNotNull(Sinhala.SEAT_BELT.takeIf { !sinhala() },
            mins?.let { "Flight time to $flightLabel is $it minutes$via$traffic." } ?: "We're cleared for $flightLabel.",
            wx).joinToString(" "), id = FLIGHT)
        replying = r
    }

    private fun searchMaps(q: String) {
        bringBack.cancel()
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(q)))
        if (!start(Intent(i).setPackage(MAPS)) && !start(i)) speak("Google Maps isn't available.")
    }
    /** Messages: what came in from Telegram and HQ; opening it clears the bell. */
    private fun readMessages() { msgCount = 0; bellDot.visibility = View.GONE; info("Telegram", telegramText()) }

    // ---- Live map (1.0 B1): one Maps SDK MapView, made in code, laid over the active slot -----------------------------

    private var mapView: MapView? = null
    private var gmap: GoogleMap? = null
    private var mapState: Bundle? = null // the MapView's saved state, until it is created
    // Not "started": that name shadowed the companion's process-wide flag, so onCreate re-ran start-up on every new cockpit.
    private var mapStarted = false // the Activity's own start and resume, for a MapView made late
    private var resumed = false
    private var mapFull = false
    private var mapOpenedAt = 0L // the same tap's late Maps click must not clear a pin
    private var zoomAdj = 0f // full screen +/-: added to the speed zoom so the next fix keeps it
    private var mapMovedAt = 0L
    private val follow = LiveMapRules.Follow()
    private var carMarker: Marker? = null
    private var destMarker: Marker? = null
    private var destDrawn: String? = null
    private var routePoly: Polyline? = null
    private var routeDrawn: String? = null
    private var pinMarker: Marker? = null
    private var pinAt: LatLng? = null

    /** After the greeting or 8 s after the first frame; once. Without a Maps key in the build there is no map, only the card's note. */
    private val makeMap = Runnable {
        if (mapView != null || isDestroyed) return@Runnable
        if (!BuildConfig.HAS_MAPS_KEY) { setText(mapNote, "This build has no Maps key"); return@Runnable }
        val t0 = SystemClock.elapsedRealtime() // the main-thread cost of making it, for the player run (lessons.md gate)
        // Satellite with road names (Uvin, 2026-12-21); no toolbar or zoom buttons (ours are 64 dp), no compass over Back.
        val v = MapView(this, GoogleMapOptions().mapType(GoogleMap.MAP_TYPE_HYBRID).mapToolbarEnabled(false)
            .zoomControlsEnabled(false).compassEnabled(false))
        mapBox.addView(v, 0, FrameLayout.LayoutParams(-1, -1))
        mapBox.map = v; mapBox.scrim = mapScrim; mapBox.onTap = { if (!mapFull) openMap() } // the card opens on our own tap check, not the Maps SDK's click
        v.onCreate(mapState); mapState = null
        if (mapStarted) v.onStart()
        if (resumed) v.onResume()
        Log.i(TAG, "map: created in ${SystemClock.elapsedRealtime() - t0} ms"); startMark("map")
        mapView = v
        mapBox.visibility = View.VISIBLE
        placeMap()
        v.getMapAsync { g ->
            if (isDestroyed) return@getMapAsync
            gmap = g
            g.isTrafficEnabled = true
            g.isMyLocationEnabled = false // our own car marker only
            // POI and transit off, as the Static map had; whether a style applies over satellite imagery is [UNVERIFIED].
            g.setMapStyle(MapStyleOptions(DAY_STYLE)); mapStyle = NightMap.LIGHT
            g.setOnCameraMoveStartedListener { if (it == GoogleMap.OnCameraMoveStartedListener.REASON_GESTURE) { follow.dragged(SystemClock.elapsedRealtime()); showRecentre() } }
            g.setOnMarkerClickListener { true } // true: no info window and no animated camera move (rule 5 map exception)
            g.setOnMapClickListener { if (mapFull && SystemClock.uptimeMillis() - mapOpenedAt > 600) hidePin() } // the card's own tap opens it (TapFrame)
            g.setOnMapLongClickListener { p -> if (kmh < MOVING_KMH) dropPin(p) } // parked only
            applyMap()
            lastLoc?.let { mapMovedAt = 0L; followMap(it) }
            mapSecond()
        }
    }

    /** Lays the map box over the boarding slot, the in-flight slot, or the whole screen; the same MapView, never reparented. */
    private fun placeMap() {
        if (mapView == null) return
        val lp = mapBox.layoutParams as FrameLayout.LayoutParams
        val slot = when { mapFull -> null; flight.visibility == View.VISIBLE -> mapSlotFlight; else -> mapSlot }
        val r = Rect(0, 0, -1, -1) // -1: MATCH_PARENT
        if (slot != null) {
            if (slot.width == 0) return // not laid out yet: its layout listener comes back here
            r.set(0, 0, slot.width, slot.height)
            (root as ViewGroup).offsetDescendantRectToMyCoords(slot, r)
            // The "Connect the Pixel" card sits in the cockpit, under this box: the map ends above it so it stays tappable.
            if (connectPixel.visibility == View.VISIBLE && connectPixel.height > 0) {
                val c = Rect(0, 0, connectPixel.width, connectPixel.height)
                (root as ViewGroup).offsetDescendantRectToMyCoords(connectPixel, c)
                if (r.bottom > c.top) r.bottom = maxOf(r.top, c.top)
            }
        }
        val w = if (slot == null) -1 else r.width(); val h = if (slot == null) -1 else r.height()
        if (lp.width == w && lp.height == h && lp.leftMargin == r.left && lp.topMargin == r.top) return
        lp.width = w; lp.height = h; lp.leftMargin = r.left; lp.topMargin = r.top
        mapBox.layoutParams = lp
    }

    /** An accepted fix: the car marker moves, and the camera with it unless a finger moved the map. At most once a second. */
    private fun followMap(l: Location) {
        val g = gmap ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - mapMovedAt < 900) return // 1 Hz, the same rate as the speed number (lessons.md 2026-12-22)
        mapMovedAt = now
        val at = LatLng(l.latitude, l.longitude)
        val m = carMarker ?: g.addMarker(MarkerOptions().position(at).flat(true).anchor(0.5f, 0.5f).icon(carIcon()))?.also { carMarker = it } ?: return
        m.position = at
        if (bearing >= 0) m.rotation = bearing.toFloat() // flat: it turns with the map, so heading up points it up
        if (follow.following(now)) camera(g, at)
    }

    /** moveCamera only, never animateCamera: no motion between fixes (rule 5 map exception). */
    private fun camera(g: GoogleMap, at: LatLng) {
        val v = kmh
        val brg = if (LiveMapRules.headingUp(v) && bearing >= 0) bearing.toFloat() else 0f
        g.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition(at, (LiveMapRules.zoom(v) + zoomAdj).coerceIn(3f, 20f), LiveMapRules.tilt(v), brg)))
    }

    /** The car's arrow (ic_map_car) as a bitmap: the Maps SDK takes bitmaps, not vectors. */
    private fun carIcon(): com.google.android.gms.maps.model.BitmapDescriptor {
        val px = (40 * resources.displayMetrics.density).roundToInt()
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        getDrawable(R.drawable.ic_map_car)?.apply { setBounds(0, 0, px, px); draw(Canvas(b)) }
        return BitmapDescriptorFactory.fromBitmap(b)
    }

    private fun recentre() {
        follow.recentre(); showRecentre()
        val g = gmap ?: return
        lastLoc?.let { camera(g, LatLng(it.latitude, it.longitude)) }
    }

    /** Full screen +/-: an offset on the speed zoom while following; a plain step after a drag. Both moveCamera. */
    private fun zoomMap(d: Float) {
        val g = gmap ?: return
        zoomAdj = (zoomAdj + d).coerceIn(-6f, 3f)
        val l = lastLoc
        if (follow.following(SystemClock.elapsedRealtime()) && l != null) camera(g, LatLng(l.latitude, l.longitude))
        else g.moveCamera(CameraUpdateFactory.zoomBy(d))
    }

    /** Night map (1.1 F/G): the Road/Satellite choices for day and night, saved with map_memory on (keys new: map_day is deleted at start). */
    private val nightMap by lazy { NightMap.load(prefs.getBoolean("map_memory", false), prefs.getInt("map_type_day", 0), prefs.getInt("map_type_night", 0)) }

    private var mapStyle = -1 // the JSON style on the map now: NightMap.LIGHT (day) or DARK (map_night)

    /** The map type, day or night style and night shade for now; each set only on a change, the shade shown or hidden at once (no fade). */
    private fun applyMap() {
        val g = gmap ?: return
        val l = nightMap.look(night == true, prefs.getBoolean("night_map", false))
        val t = if (l.type == NightMap.ROAD) GoogleMap.MAP_TYPE_NORMAL else GoogleMap.MAP_TYPE_HYBRID
        if (g.mapType != t) g.mapType = t
        // Google's colour scheme does nothing on a JSON-styled map (Uvin, 2026-12-24), so night swaps the JSON style itself.
        l.style?.let { if (it != mapStyle) { mapStyle = it; g.setMapStyle(if (it == NightMap.DARK) MapStyleOptions.loadRawResourceStyle(this, R.raw.map_night) else MapStyleOptions(DAY_STYLE)) } }
        val v = if (l.scrim) View.VISIBLE else View.GONE
        if (mapScrim.visibility != v) mapScrim.visibility = v
        showMapType()
    }

    private fun showMapType() { mapType.text = if (gmap?.mapType == GoogleMap.MAP_TYPE_NORMAL) "Satellite" else "Road" } // what a tap gives

    /** The card's Re-centre shows while a drag holds the camera; full screen has its own, always there. */
    private fun showRecentre() {
        val v = if (!mapFull && gmap != null && !follow.following(SystemClock.elapsedRealtime())) View.VISIBLE else View.GONE
        if (mapRecentre.visibility != v) mapRecentre.visibility = v
    }

    /** "Show the map", a tap on the card or its open button: the same MapView, full screen. False when there is none yet. */
    private fun openMap(): Boolean {
        if (mapView == null) { speak(if (BuildConfig.HAS_MAPS_KEY) "The map is still loading." else "This build has no map."); return false }
        if (!mapFull) { mapFull = true; mapOpenedAt = SystemClock.uptimeMillis(); mapFullUi.visibility = View.VISIBLE; placeMap(); mapSecond() }
        return true
    }

    private fun closeMap() {
        if (!mapFull) return
        mapFull = false; zoomAdj = 0f
        mapFullUi.visibility = View.GONE
        hidePin()
        placeMap()
        recentreIfFollowing()
    }
    private fun recentreIfFollowing() {
        val g = gmap ?: return
        val l = lastLoc ?: return
        if (follow.following(SystemClock.elapsedRealtime())) camera(g, LatLng(l.latitude, l.longitude))
    }

    /** Long-press, parked: a pin with Go here and Save place. Opens full screen, where its sheet is. */
    private fun dropPin(p: LatLng) {
        if (!openMap()) return
        val g = gmap ?: return
        pinMarker?.remove()
        pinMarker = g.addMarker(MarkerOptions().position(p).title("Dropped pin"))
        pinAt = p
        pinSheet.visibility = View.VISIBLE; mapSheet.visibility = View.GONE
    }

    private fun hidePin() {
        if (pinAt == null) return
        pinMarker?.remove(); pinMarker = null; pinAt = null
        pinSheet.visibility = View.GONE
        mapSecond()
    }

    /** Once a second (cockpit): the route line and destination marker when the flight changes, the sheet, Re-centre. */
    private fun mapSecond() {
        showRecentre()
        val g = gmap ?: return
        // Moving: no pinch, twist or tilt, so the map doesn't change zoom or angle under a hand (rule 5). A drag still
        // works: it pauses following. Our +/- buttons use moveCamera and stay.
        val parked = kmh < MOVING_KMH
        g.uiSettings.isZoomGesturesEnabled = parked
        g.uiSettings.isRotateGesturesEnabled = parked
        g.uiSettings.isTiltGesturesEnabled = parked
        if (flightLine != routeDrawn) { // setFlight fills the line later, from Google's answer
            routeDrawn = flightLine
            routePoly?.remove(); routePoly = null
            val pts = flightLine?.let { LiveMapRules.decode(it) }.orEmpty()
            if (pts.size >= 2) routePoly = g.addPolyline(PolylineOptions().addAll(pts.map { LatLng(it.first, it.second) })
                .color(getColor(R.color.cyan)).width(10f * resources.displayMetrics.density / 2))
        }
        if (flightTo != destDrawn) {
            destDrawn = flightTo
            destMarker?.remove(); destMarker = null
            flightTo?.split(',')?.let { p -> p.getOrNull(0)?.toDoubleOrNull()?.let { a -> p.getOrNull(1)?.toDoubleOrNull()?.let { o ->
                destMarker = g.addMarker(MarkerOptions().position(LatLng(a, o)).title(flightLabel).icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_VIOLET)))
            } } }
        }
        val sheet = mapFull && pinAt == null && flightQ != null
        mapSheet.visibility = if (sheet) View.VISIBLE else View.GONE
        if (sheet) {
            val left = flightLeft()
            val tf = trafficMin.takeIf { routeTo != null && it >= 0 && SystemClock.elapsedRealtime() - trafficAt < 15 * 60_000 }
            setText(mapSheetText, listOfNotNull(flightLabel,
                left.takeIf { it >= 0 }?.let { "${(it + 59) / 60} min" },
                left.takeIf { it >= 0 && flightMeters > 0 }?.let { String.format(Locale.UK, "%.1f km", metresLeft(it) / 1000f) },
                tf?.let { when { it >= 10 -> "heavy traffic, +$it min"; it >= 5 -> "traffic +$it min"; else -> "light traffic" } }).joinToString(" · "))
        }
    }

    /** No flight any more: landed, a real stop, or Clear on the map. The callers redraw. */
    private fun clearFlight() {
        flightTo = null; flightQ = null; flightLine = null; flightSecs = 0; flightMeters = 0; flightTotal = 0
        showDestSel()
    }

    // ---- Smart destination chips (1.0 B3) ----------------------------------------------------------------

    /** The two chips: SmartDest's top places for now (home, office, then the rest by name when there is no history). */
    private fun refreshDests() {
        val all = placeCoords()
        val ranked = SmartDest.rank(if (clockOk()) tripEnds() else emptyList(), all, wallNow(), ZoneId.systemDefault(), 2)
        // Fewer than two saved: Home and Office stay, and a tap says how to save them (planFlight).
        val names = (ranked + listOf("home", "office")).distinctBy { it.lowercase(Locale.UK) }.take(2)
        names.forEachIndexed { i, n ->
            val title = n.replaceFirstChar { it.titlecase(Locale.UK) }
            destNames[i] = title
            val b = dests[i]
            val icon = when (n.lowercase(Locale.UK)) { "home" -> R.drawable.ic_dest_home; "office" -> R.drawable.ic_dest_office; else -> 0 }
            b.setCompoundDrawablesRelativeWithIntrinsicBounds(0, icon, 0, 0)
            b.text = if (icon == 0) code(title) else "" // no icon: the place's airport-style code, as on the boarding pass
            b.contentDescription = title
        }
        showDestSel()
    }

    /** Saved places and home, name to (lat, lng). */
    private fun placeCoords(): Map<String, Pair<Double, Double>> = (places().let { p -> p.keys().asSequence().map { it to p.getString(it) }.toList() } + listOfNotNull(prefs.getString("home", null)?.let { "home" to it }))
        .mapNotNull { (k, at) -> at.split(',').let { p -> p.getOrNull(0)?.toDoubleOrNull()?.let { a -> p.getOrNull(1)?.toDoubleOrNull()?.let { o -> k to (a to o) } } } }.toMap()

    private var destGuess: String? = null // 1.1.7 C: the place offered at start, waiting for "yes"
    private var destGuessAt = 0L

    /** 1.1.7 C (dest_guess): the place Uvin drives to at this weekday and time, 3+ times in 60 days; null otherwise. */
    private fun guessDest(): String? {
        destGuess = null
        if (!prefs.getBoolean("dest_guess", false) || !clockOk() || flightQ != null) return null
        return SmartDest.guess(tripEnds(), placeCoords(), wallNow(), ZoneId.systemDefault())?.also { destGuess = it; destGuessAt = SystemClock.elapsedRealtime() }
    }

    /** The chip of the planned destination lit. */
    private fun showDestSel() {
        dests.forEachIndexed { i, b ->
            val sel = flightQ != null && destNames[i].equals(flightLabel, ignoreCase = true)
            b.setBackgroundResource(if (sel) R.drawable.bg_dest_sel else R.drawable.bg_dest)
            val c = if (sel) 0xFFFFFFFF.toInt() else getColor(R.color.dest_ink)
            b.setTextColor(c); b.compoundDrawableTintList = ColorStateList.valueOf(c)
            b.isSelected = sel
        }
    }

    /** prefs trip_ends: [wall ms, lat, lng] per trip end, the newest 200 (private prefs, never logged or sent). */
    private fun tripEnds(): List<SmartDest.TripEnd> = try {
        val a = org.json.JSONArray(prefs.getString("trip_ends", "[]"))
        (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { e -> SmartDest.TripEnd(e.optLong(0), e.optDouble(1), e.optDouble(2)) } }
    } catch (e: Exception) { emptyList() }

    private fun saveTripEnd(e: SmartDest.TripEnd) {
        val a = org.json.JSONArray()
        SmartDest.addEnd(tripEnds(), e).forEach { a.put(org.json.JSONArray().put(it.t).put(it.la).put(it.lo)) }
        prefs.edit().putString("trip_ends", a.toString()).apply()
        refreshDests()
    }

    // ---- Aqua One Link: the Pixel 8a (docs/LINK.md) ----------------------------------------------

    private val link by lazy(LazyThreadSafetyMode.NONE) { PixelLink(this, ::onPixel) { up -> Log.i(TAG, "link ${if (up) "up" else "down"}"); if (up) { syncKey = null; syncPlaces = null; startMark("link"); chatSent = null; mockDenied = false; if (crashCancelOwed) { if (crashLeft > 0) cancelCrash(fromPixel = false) else sendCancel() }; linkUp() } else pixelDown(); cockpit() } }
    private val actOnce = ActDedupe() // the same act from any source once within 3 s
    private var wifiBackAt = 0L // elapsedRealtime the Wi-Fi last came back, for the "linked N ms after" log
    private var carPlayWifi = false // CarPlay (the phone-link app) took the Wi-Fi: the link tile says so until it returns
    private var phoneLinkAt = 0L // elapsedRealtime Aqua One last opened the phone-link app; 0 once the cockpit is back
    private var selfTestDue = false // armed at each car start: one self-test 30 s after link up, if parked
    private var focusGranted: Int? = null // the last speech focus request's answer, for the self-test

    /** Link up: how long after the Wi-Fi came back (CarPlay ended), and the start's self-test. */
    private fun linkUp() {
        if (wifiBackAt > 0) { Log.i(TAG, "link: up ${SystemClock.elapsedRealtime() - wifiBackAt} ms after the Wi-Fi came back"); wifiBackAt = 0L }
        if (selfTestDue && prefs.getBoolean("selftest_auto", true)) {
            selfTestDue = false
            // Speed unknown still runs it (Uvin, 2026-12-23): only the forced reconnect is skipped then, inside selfTest.
            ui.postDelayed({ if (link.connected && (!speedKnown || kmh < MOVING_KMH)) selfTest() else Log.i(TAG, "self-test: skipped (moving or no link)") }, 30_000)
        }
    }
    private var selfTesting = false

    /**
     * Part 6 self-test: System › Diagnostics › Run self-test, and once after each car start (parked, 30 s after link up).
     * What the main thread holds is read first, then a worker does the timed and network parts, so it never blocks the
     * cockpit and a fail only reports. Plain words with numbers and never a name: each line to [onLine] (Diagnostics) and
     * the log, all of them to [selfTestLines], one summary line to HQ › System.
     */
    fun selfTest(onLine: ((String) -> Unit)? = null) {
        if (selfTesting) return
        selfTesting = true
        val r = mutableListOf<Pair<Boolean?, String>>()
        val lines = mutableListOf("Self-test ${SimpleDateFormat("HH:mm:ss", Locale.UK).format(Date())}")
        fun add(ok: Boolean?, name: String, what: String) {
            r += ok to name
            val l = SelfTest.line(ok, what)
            synchronized(lines) { lines += l }
            Log.i(TAG, "self-test: $l")
            onLine?.let { runOnUiThread { it(l) } }
        }
        @Suppress("DEPRECATION") // getConnectionInfo: see connectionsNow
        val wi = try { applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo } catch (e: Exception) { null }
        val band = wi?.frequency?.let(Connections::band)
        val speed = wi?.linkSpeed ?: -1
        val btAudio = btAudioWas != null
        val playing = media?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) != null // whether there is a title, never the title
        val focusAt = focusGranted
        val body = snapJson().toString()
        val canLive = online && clockOk()
        val fast = prefs.getBoolean("link_fast", true)
        val vLive = prefs.getBoolean("vision_live", false)
        val roadOn = prefs.getBoolean("road_view", false)
        val app = applicationContext
        Thread {
            try {
                // Vision Live (LINK.md › Self-test): over the 10 s before the forced reconnect below (a new session starts its counts again),
                // 20+ objs a second, age p50 under 150 ms, UDP or a logged TCP fallback.
                if (!vLive) add(null, "Vision Live", "Vision Live: off (the 15 Hz objs on 7014)")
                else {
                    val now = SystemClock.elapsedRealtime()
                    val perS = link.passes.since(now - 10_000).size / 10.0
                    val rv = roadView
                    val drawing = rv != null && now - rv.drewAt < 10_000
                    val p50 = Window.pct(if (drawing) rv!!.ages.since(now - 10_000) else link.arrivalAges.since(now - 10_000), 0.5)
                    val tcp = link.transport.tcp
                    val udp = !tcp && link.vin.udpAt > 0 && now - link.vin.udpAt < 2_000
                    add(VisionSelfTest.ok(perS, p50, udp, tcp && link.tcpLoggedAt > 0), "Vision Live", String.format(Locale.UK,
                        "Vision Live: %.1f objs/s, age %s p50 %s ms, transport %s (pass: 20+ a second, under 150 ms, UDP or the logged TCP fallback)",
                        perS, if (drawing) "at draw" else "on arrival", if (p50 < 0) "—" else String.format(Locale.UK, "%.0f", p50),
                        if (tcp) "TCP fallback" + (if (link.tcpLoggedAt > 0) ", logged" else "") else if (udp) "UDP" else "none"))
                }
                if (!link.connected) add(false, "Pixel round trip", "Pixel round trip: no link")
                else if (!fast) add(null, "Pixel round trip", "Pixel round trip: not measured (Fast link is off)")
                else {
                    val before = link.clock.count
                    repeat(SelfTest.PINGS) { link.ping(); Thread.sleep(100) }
                    Thread.sleep(1000)
                    val rtts = link.clock.recent((link.clock.count - before).coerceIn(0, SelfTest.PINGS))
                    add(SelfTest.rttOk(rtts), "Pixel round trip", "Pixel round trip: median ${ClockSync.median(rtts)} ms over ${rtts.size} of ${SelfTest.PINGS} pings (pass under ${SelfTest.RTT_MS} ms)")
                }
                // Parked is checked again here: the round trip took 2 s, and a forced close while moving drops speed and Maps' GPS.
                if (link.connected && (!speedKnown || kmh >= MOVING_KMH)) add(null, "Reconnect", "Reconnect after a forced close: skipped (moving or speed unknown)")
                else if (link.connected) {
                    val t0 = SystemClock.elapsedRealtime()
                    link.kick()
                    var down = false; var ms = -1L
                    while (SystemClock.elapsedRealtime() - t0 < 6000) {
                        if (!link.connected) down = true else if (down) { ms = SystemClock.elapsedRealtime() - t0; break }
                        Thread.sleep(20)
                    }
                    add(SelfTest.reconnectOk(ms), "Reconnect", if (ms >= 0) String.format(Locale.UK, "Reconnect after a forced close: %.1f s (pass under 3 s)", ms / 1000.0)
                        else "Reconnect after a forced close: not back within 6 s")
                } else add(false, "Reconnect", "Reconnect after a forced close: no link to close")
                add(band != null, "Wi-Fi", if (band != null) "Wi-Fi $band, $speed Mbps, lock $wifiLock" else "Wi-Fi: not joined, lock $wifiLock")
                val avc = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder && it.supportedTypes.any { t -> t.equals("video/avc", ignoreCase = true) } }
                val hw = avc.firstOrNull { if (Build.VERSION.SDK_INT >= 29) it.isHardwareAccelerated else !it.name.startsWith("OMX.google.") && !it.name.startsWith("c2.android.") }
                val low = hw != null && Build.VERSION.SDK_INT >= 30 && hw.getCapabilitiesForType("video/avc").isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)
                add(hw != null, "H.264 decoder", if (hw != null) "H.264 hardware decoder ${hw.name}, low latency ${if (low) "yes" else "no"}" else "H.264 hardware decoder: none (${avc.size} software)")
                add(btAudio && playing, "Bluetooth audio", "Bluetooth audio: ${if (btAudio) "connected" else "not connected"}, now playing: ${if (playing) "yes" else "no"}")
                add(focusAt?.let { it == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }, "Audio focus", when (focusAt) {
                    null -> "Audio focus: no line spoken yet"
                    AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> "Audio focus: granted at the last line"
                    else -> "Audio focus: refused at the last line ($focusAt)"
                } + "; ${musicDuck}")
                val tok = Telegram.token(app)
                if (tok == null || !Telegram.linked(app)) add(null, "Telegram", "Telegram: not linked")
                else { val ok = Telegram.call(tok, "getMe") != null; add(ok, "Telegram", if (ok) "Telegram getMe: OK" else "Telegram getMe: failed (${Telegram.lastError ?: "no answer"})") }
                when {
                    !Telegram.linked(app) -> add(null, "Live", "Live broadcast: not linked")
                    !canLive -> add(false, "Live", "Live broadcast: offline")
                    else -> { val ok = Live.sendNow(app, body); add(ok, "Live", "Live broadcast: ${Live.lastResult}") }
                }
                val age = SystemClock.elapsedRealtime() - link.statAt
                if (link.statAt == 0L || age > 15_000) add(null, "Pixel status", "Pixel thermal and vision: no stat in the last 15 s (Full Power not running?)")
                else add(SelfTest.pixelOk(link.thermal, link.fps), "Pixel status", "Pixel thermal ${link.thermal}, vision ${link.fps} fps")
                if (roadOn) { val r = roadSelfTest(); add(r.first, "Road View", r.second) }
            } catch (e: Exception) {
                add(false, "Self-test", "Self-test stopped: ${e.javaClass.simpleName}")
            } finally {
                val sum = SelfTest.summary(r)
                selfTestLines = synchronized(lines) { lines + sum }
                Log.i(TAG, "self-test: $sum")
                Telegram.send(app, sum, "System")
                onLine?.let { runOnUiThread { it(sum) } }
                runOnUiThread { selfTesting = false }
            }
        }.start()
    }
    @Volatile private var pixelAt = 0L
    private var pixelBat: Int? = null
    private var pixelChg = false
    private var pixelLowSaid = false
    private var pixelPlace: String? = null
    private var pixelPlaceAt = 0L
    private var pixelRoad: String? = null // the Pixel's street name (Geocoder), when OpenStreetMap has none fresh
    private var pixelRoadAt = 0L

    /** The road's name: OpenStreetMap's if fresh (5 min), else the Pixel's street from the last minute. */
    private fun roadName(): String? = Roads.road?.takeIf { System.currentTimeMillis() - it.at < 300_000 }?.let { it.name ?: it.ref }
        ?: pixelRoad?.takeIf { SystemClock.elapsedRealtime() - pixelRoadAt < 60_000 }
    private var baroAlt: Double? = null
    private var baroAt = 0L
    private var mockReady = false
    private var mockDenied = false
    private var askId = 0
    private val actGate = Acts.ActGate() // one Pixel act a second
    private var pixelListening = false
    private var calNext: Triple<String, String, Long>? = null // place, "lat,lng", start (ms), from the Pixel's calendar
    private var turbulenceSaid = false
    private val altSaid = mutableSetOf<Int>()
    private var answered = true
    private var syncKey: String? = null // what the last snap carried that should send a new one at once (s, sl, d, tf, places)
    private var syncPlaces: String? = null // Home and the saved places as last sent
    private var syncAt = 0L
    private var snapPlaced = false // the first snap with la/lo is logged once (the provider only, never coordinates)

    /**
     * Car sync (docs/LINK.md 0.8.3), from the 1 s tick: places on connect and on change; a snap on connect, every 5 s
     * driving, 60 s parked, and at once when the key changes. The key is a few prefs reads, never a snapshot.
     * Neither is ever logged: both carry coordinates, and the snap the name and the plate.
     */
    private fun pixelSync(el: Long) {
        if (!link.connected || !clockOk()) return
        syncChat()
        val home = prefs.getString("home", null)
        val pk = home + "|" + prefs.getString("places", null)
        if (pk != syncPlaces) {
            val p = places()
            if (link.send(PixelLink.placesLine(home, p.keys().asSequence().map { it to p.optString(it) }.toList()))) syncPlaces = pk
        }
        val tf = if (routeTo != null && trafficMin >= 0 && el - trafficAt < 15 * 60_000) trafficMin else -1
        // The position in the key (none, coarse, satellite): it goes at once, not up to 60 s later (the Pixel's map waits on it).
        val key = "${kmh >= MOVING_KMH}|$speedKnown|${limit()}|${pendingDest != null}|$pendingLabel|$tf|$pk|${Ears.ready}|${muted()}|${lastLoc?.let(::satFix)}"
        if (key != syncKey || el - syncAt >= if (kmh >= MOVING_KMH) 5_000 else 60_000) {
            if (link.send(JSONObject().put("t", "snap").put("snap", snapJson()))) {
                if (!snapPlaced && lastLoc != null) { snapPlaced = true; Log.i(TAG, "link: first snap with a position (${lastLoc?.provider})") }
                syncKey = key; syncAt = el
            }
        }
    }

    private fun onPixel(j: JSONObject) {
        val now = SystemClock.elapsedRealtime()
        when (j.optString("t")) {
            "fix" -> {
                val la = j.optDouble("lat", Double.NaN); val lo = j.optDouble("lon", Double.NaN)
                if (la.isNaN() || lo.isNaN() || la !in -90.0..90.0 || lo !in -180.0..180.0) return
                val l = Location(PIXEL).apply {
                    latitude = la; longitude = lo
                    time = j.optLong("ts", System.currentTimeMillis())
                    elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                    accuracy = j.optDouble("acc", 20.0).toFloat()
                    if (!j.isNull("spd")) speed = j.optDouble("spd").toFloat().coerceIn(0f, 80f)
                    if (!j.isNull("brg")) bearing = j.optDouble("brg").toFloat()
                    if (!j.isNull("alt")) altitude = j.optDouble("alt")
                }
                if (satFix(l)) pixelAt = now // a rejected (±50 m+) fix mustn't hold off every other source for 3 s
                startMark("pixel")
                feedMock(l)
                onFix(l)
            }
            "np" -> {
                val n = NowPlaying.np(j.optString("app"), j.optString("ti"), j.optString("ar"), j.optLong("dur"), j.optLong("pos"), j.optString("st"), j.optString("tid"), now)
                if (n.tid != np?.tid) npArt = null
                val started = n.playing && np?.playing != true
                np = n
                // Played on the phone itself: if the car's Bluetooth player stays stopped, it has no audio focus and pauses the
                // phone; one Bluetooth play takes the focus back.
                if (started && prefs.getBoolean("pixel_music", false)) ui.postDelayed({ if (media?.playbackState?.state != PlaybackState.STATE_PLAYING) btPlay() }, 800)
                showMedia()
            }
            "npa" -> {
                val b64 = npCover.add(j.optString("tid"), j.optInt("i", -1), j.optInt("n"), j.optString("d")) ?: return
                if (j.optString("tid") != np?.tid) return
                // ponytail: one 256 px JPEG per track decoded on the main thread (a few ms); move to the io worker if Jank shows it.
                npArt = try { android.util.Base64.decode(b64, android.util.Base64.DEFAULT).let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) } } catch (e: IllegalArgumentException) { null }
                showMedia()
            }
            "bat" -> {
                pixelBat = j.optInt("pct", -1).takeIf { it in 0..100 }; pixelChg = j.optBoolean("chg")
                val b = pixelBat ?: return
                if (b <= 20 && !pixelChg && !pixelLowSaid) { pixelLowSaid = true; speak("The Pixel's battery is at $b percent.") }
                if (b > 25 || pixelChg) pixelLowSaid = false
            }
            "imu" -> when (j.optString("ev").also { joltLog(it, j.optDouble("g")) }) {
                "brake" -> if (kmh >= MOVING_KMH) { harshAt = now; Logbook.onHarsh(this, brake = true) }
                "bump" -> if (kmh >= MOVING_KMH) {
                    harshAt = now // the cabin reads Turbulence for a minute
                    potholeHit()
                    if (!turbulenceSaid && prefs.getBoolean("turbulence", true) && announceOn()) {
                        turbulenceSaid = true
                        speak("We're passing through some turbulence. Please keep your seat belt fastened.", id = CABIN)
                    }
                }
            }
            "place" -> j.optString("name").take(40).takeIf { it.isNotBlank() }?.let { pixelPlace = clean(it); pixelPlaceAt = now }
            "road" -> j.optString("name").take(40).takeIf { it.isNotBlank() }?.let { pixelRoad = clean(it); pixelRoadAt = now } // 1.1.7
            // The next calendar event with a location within 3 h (place and time only, never the title): offered on the Captain card.
            "next" -> {
                val la = j.optDouble("lat", Double.NaN); val lo = j.optDouble("lon", Double.NaN)
                val place = clean(j.optString("place")).take(40)
                calNext = if (place.isBlank() || la.isNaN() || lo.isNaN()) null else Triple(place, "%.6f,%.6f".format(Locale.US, la, lo), j.optLong("at"))
            }
            "baro" -> j.optDouble("alt", Double.NaN).takeIf { !it.isNaN() && it in -500.0..9000.0 }?.let { alt ->
                val was = baroAlt
                baroAlt = alt; baroAt = now
                // Cruising altitude: climbing through 500, 1000 or 1500 m while moving, each once a trip.
                val crossed = listOf(500, 1000, 1500).firstOrNull { m -> was != null && was < m && alt >= m && m !in altSaid }
                if (crossed != null && kmh >= MOVING_KMH && announceOn()) {
                    altSaid += crossed
                    speak("We've reached a cruising altitude of $crossed metres.", id = CABIN)
                }
            }
            "heard" -> onPixelHeard(if (j.isNull("text")) null else j.optString("text").take(200))
            "stop" -> j.optInt("score", -1).takeIf { it in 0..100 }?.let { Logbook.onLanding(this, it) } // Smooth Landing
            "crash" -> showCrash(j.optLong("ms", 60_000L), j.optLong("id", 0L))
            // A cancel for another countdown (its id) never touches this one; one without an id is an older Pixel's.
            "crash_cancel" -> if (!j.has("id") || j.optLong("id") == crashId) cancelCrash(fromPixel = true) else Log.i(TAG, "crash: a cancel for another countdown, ignored")
            // A control on the Pixel: the Mini App's handler, confirmed (the session is mutually authenticated). By the car's
            // own speed, only the parked set is refused while moving (Acts, LINK.md 1.0), and one act a second at most.
            // Exactly one acted per act; q is never logged.
            "act" -> {
                val a = j.optString("a").take(16)
                val q = clean((j.opt("q") as? String).orEmpty())
                val names = placeNames()
                var line: String? = null
                var ok = false
                when {
                    // "moving" only for an act that would run parked: an unknown one still gets "isn't supported".
                    !Acts.allowed(a, q, kmh >= MOVING_KMH, names) && Acts.allowed(a, q, false, names) -> line = "moving"
                    !actGate.allow(now) -> line = "busy"
                    // An act is the driver asking: its lines speak even muted or repeated, as a command's do.
                    else -> answering(false) { fromApp(j.toString(), confirmed = true, from = "the Pixel") { t, _, good -> if (line == null) { line = t; ok = good } } }
                }
                link.send(JSONObject().put("t", "acted").put("a", a).put("ok", ok).put("why", line?.let { clean(it.replace('\n', ' ')) } ?: JSONObject.NULL))
                syncKey = null; pixelSync(now) // the next snap at once
            }
            "answer" -> onAnswer(j)
            "msg" -> onMsg(j)
            "msg_text" -> onMsgText(j)
            "msg_sent" -> onMsgSent(j)
            "alert" -> onAlert(j.optString("k"), j.optInt("v", 0), now, j.optBoolean("test"))
            // A Pixel problem worth knowing (Link 1.0.0 final): one line to HQ › System, never spoken or logged.
            "diag" -> if (prefs.getBoolean("pixel_diag", true)) clean(j.optString("line")).takeIf { it.isNotBlank() }?.let { Telegram.send(this, "Pixel: $it", "System") }
            // Setup convenience only: taken when the car has no bot token yet, never replacing one (an authenticated
            // session still can't re-point an existing Telegram link).
            "token" -> j.optString("bot").takeIf { Regex("^[0-9]{8,10}:[A-Za-z0-9_-]{35}$").matches(it) && !Vault.has(this, "tg_token") }?.let {
                Thread { // Keystore work stays off the main thread
                    if (Vault.put(this, "tg_token", it)) Log.i(TAG, "link: bot token received from the Pixel") // never the token
                    else Log.w(TAG, "link: bot token from the Pixel not stored")
                }.start()
            }
        }
    }

    /** The Pixel went away: back to the player's own sources, silently; Google Maps gets the real GPS provider again. */
    // ---- Captain Live and the live camera view (1.0.0 final Part 4, C3) --------------------------------------

    @Volatile private var callNow = false // the probe's inCall() once a second: pump() and Captain Live (the link's reader thread)
    private val liveRules = CaptainLive() // reader thread only

    /** After each objs, on the link's reader thread: the rare line is posted to the main thread, never the objects. */
    private fun captainLive(now: Long) {
        if (!prefs.getBoolean("captain_live", true) || !speedKnown) return // a dropout holds kmh: neither moving nor stopped is known
        for (l in liveRules.feed(now, link.vision.at(now), kmh.toDouble(), callNow)) ui.post { if (!isDestroyed) speak(l.text, safety = l.safety) }
    }

    private fun visionPaused() = link.connected && prefs.getBoolean("vision_objs", true) && link.vision.paused(SystemClock.elapsedRealtime())

    // ---- Road View (brief § 5; Uvin 2026-12-23: in flight, the whole main area right of the rail, a Road/Map switch, ----
    // ---- Map whenever Vision pauses). Off (road_view) until its own self-test has passed on this device; the jank guard ----
    // ---- switches it off again. lessons.md 2026-12-23: the rule 5 exception for Road View.                              ----

    private var roadBox: FrameLayout? = null
    private var roadView: RoadView? = null
    private var roadSwitch: TextView? = null
    private var roadPick = true // in flight: Road (the default once it's ready) or Map, flipped by the switch
    @Volatile private var roadTesting = false
    private val mainGuard = JankGuard(34.0) // the main thread's frames (the speed number's) while Road View draws: the Jank meter's 34 ms

    /** The self-test line for this build passed on this device (prefs road_test: "<versionCode> pass|FAIL <line>"). */
    private fun roadOk() = prefs.getString("road_test", "").orEmpty().startsWith("${BuildConfig.VERSION_CODE} pass")

    /** Road View's own self-test, on a worker: offscreen frames, p95 under 8 ms ([RoadPainter.selfTest]); stored per build. */
    private fun roadSelfTest(): Pair<Boolean, String> {
        roadTesting = true
        try {
            val r = try { RoadPainter.selfTest(applicationContext) } catch (e: Exception) { false to "Road View self-test: failed to draw (${e.javaClass.simpleName})" }
            prefs.edit().putString("road_test", "${BuildConfig.VERSION_CODE} ${if (r.first) "pass" else "FAIL"} ${r.second}").apply()
            roadState = r.second + if (r.first) "" else "; Road View stays off"
            Log.i(TAG, "road view: ${r.second}")
            return r
        } finally { roadTesting = false }
    }

    /** Once a second (cockpit) and on screen changes: shows Road View, or the Map, by the rules above. */
    private fun placeRoad() {
        val now = SystemClock.elapsedRealtime()
        val on = prefs.getBoolean("road_view", false)
        // Switched on with no result for this build: its self-test runs once, parked (2 s of GPU work never competes with the
        // speed number on the road); the Diagnostics self-test runs it again.
        if (on && !roadTesting && kmh < MOVING_KMH && !prefs.getString("road_test", "").orEmpty().startsWith("${BuildConfig.VERSION_CODE} ")) { roadTesting = true; Thread { roadSelfTest() }.start() }
        val ready = on && prefs.getBoolean("vision_live", false) && roadOk()
        val vision = link.connected && link.live && now - link.passAt < VisionTrack.PAUSED_MS
        val can = ready && vision && flight.visibility == View.VISIBLE && !mapFull && liveBox == null
        val show = can && roadPick
        if (roadBox == null && !can) return
        val box = roadBox ?: makeRoad()
        val sw = roadSwitch!!
        sw.visibility = if (can) View.VISIBLE else View.GONE
        setText(sw, if (show) "Map" else "Road") // what a tap gives
        if (show != (box.visibility == View.VISIBLE)) {
            box.visibility = if (show) View.VISIBLE else View.GONE
            Log.i(TAG, "road view: ${if (show) "shown" else if (can) "map picked" else if (!vision) "map (vision paused)" else "map"}")
        }
        if (mapView != null) { val mv = if (show) View.INVISIBLE else View.VISIBLE; if (mapBox.visibility != mv) mapBox.visibility = mv } // one surface at a time on the RK3326
        // Exactly over the main column (1154×684 on the player; the 1156×684 picture is drawn 1:1, centred).
        val col = findViewById<View>(R.id.mainCol)
        if (col.width > 0) {
            val r = Rect(0, 0, col.width, col.height)
            (root as ViewGroup).offsetDescendantRectToMyCoords(col, r)
            val lp = box.layoutParams as FrameLayout.LayoutParams
            if (lp.width != r.width() || lp.height != r.height() || lp.leftMargin != r.left || lp.topMargin != r.top) {
                lp.width = r.width(); lp.height = r.height(); lp.leftMargin = r.left; lp.topMargin = r.top; box.layoutParams = lp
                val sl = sw.layoutParams as FrameLayout.LayoutParams
                val m = (16 * resources.displayMetrics.density).roundToInt()
                sl.leftMargin = r.left + m; sl.topMargin = r.bottom - m - sl.height; sw.layoutParams = sl
            }
        }
        if (show) roadView?.wake()
    }

    /** Made the first time Road View may show (no SurfaceView at cold start): the surface, the speed over it, the switch. */
    private fun makeRoad(): FrameLayout {
        val d = resources.displayMetrics.density
        val box = FrameLayout(this).apply { visibility = View.GONE; contentDescription = "Road View" }
        val rv = RoadView(this, link, { if (speedKnown) kmh / 3.6 else 0.0 }) { pct -> roadJank("render", pct) }
        rv.setZOrderMediaOverlay(true) // above the map's own surface, under this window's views (the speed and the switch)
        box.addView(rv, FrameLayout.LayoutParams(-1, -1))
        // The speed number stays visible while Road View is up: the same text as the in-flight gauge, mirrored.
        val sp = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_HORIZONTAL
            setBackgroundResource(R.drawable.bg_glass)
            setPadding((22 * d).roundToInt(), (10 * d).roundToInt(), (22 * d).roundToInt(), (12 * d).roundToInt())
        }
        val num = TextView(this).apply {
            typeface = resources.getFont(R.font.exo2_600); fontFeatureSettings = "tnum"; textSize = 64f; includeFontPadding = false
            setTextColor(getColor(R.color.text)); text = speedBig.text
        }
        sp.addView(num)
        sp.addView(TextView(this).apply { typeface = resources.getFont(R.font.exo2_600); letterSpacing = 0.2f; textSize = 14f; setTextColor(getColor(R.color.text2)); text = "KM/H" })
        speedBig.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { num.text = s; num.setTextColor(speedBig.currentTextColor) }
        })
        box.addView(sp, FrameLayout.LayoutParams(-2, -2).apply { leftMargin = (16 * d).roundToInt(); topMargin = (16 * d).roundToInt() })
        val sw = TextView(this).apply {
            typeface = resources.getFont(R.font.exo2_600); textSize = 20f; gravity = android.view.Gravity.CENTER
            setTextColor(getColor(R.color.text)); setBackgroundResource(R.drawable.bg_glass); visibility = View.GONE
            contentDescription = "Road or map"
            setOnClickListener { roadPick = !roadPick; placeRoad() }
        }
        val g = root as ViewGroup
        val at = g.indexOfChild(mapBox) + 1 // over the map, under the sheets, the crash screen and the live view
        g.addView(box, at, FrameLayout.LayoutParams(0, 0))
        g.addView(sw, at + 1, FrameLayout.LayoutParams((120 * d).roundToInt(), (56 * d).roundToInt()))
        link.onScene = { rv.wake() }
        roadBox = box; roadView = rv; roadSwitch = sw
        return box
    }

    /** The jank guard tripped (render or main thread): road_view goes off, logged and shown in Diagnostics. */
    private fun roadJank(which: String, pct: Double) = ui.post {
        if (isDestroyed || !prefs.getBoolean("road_view", false)) return@post
        prefs.edit().putBoolean("road_view", false).apply()
        roadState = String.format(Locale.UK, "switched off by the jank guard: %.1f%% of the %s thread's frames slow over a minute (limit 1%%)", pct, which)
        Log.w(TAG, "road view: $roadState")
        placeRoad()
    }

    /** System › Diagnostics' Vision line, rebuilt every second while linked. */
    private fun visionDiag(): String {
        if (!prefs.getBoolean("vision_live", false)) return "Vision Live off (the 15 Hz objs on 7014)"
        if (!link.connected || !link.live) return "Vision Live on, not running (no link, or the link came up before it was switched on)"
        val now = SystemClock.elapsedRealtime()
        fun f(v: Double) = if (v < 0) "—" else String.format(Locale.UK, "%.0f", v)
        val perS = link.passes.since(now - 5000).size / 5.0
        val rv = roadView
        val drawing = rv != null && now - rv.drewAt < 10_000
        val ages = if (drawing) rv!!.ages.since(now - 10_000) else link.arrivalAges.since(now - 10_000)
        return String.format(Locale.UK, "camera %s fps, inference p50 %s ms p95 %s ms, %s passes/s, objs %.1f/s received, transport %s, age %s p50 %s ms p95 %s ms, %d tracks; dropped: %s",
            f(link.cf), f(link.i50), f(link.i95), f(link.pps), perS, if (link.transport.tcp) "TCP (fallback)" else "UDP",
            if (drawing) "at draw" else "on arrival (Road View not drawing)", f(Window.pct(ages, 0.5)), f(Window.pct(ages, 0.95)),
            link.vision.at(now).size, link.vin.dropLine())
    }

    private var liveOffer = false // [liveOk] at the last cockpit refresh (the card's text and tap)
    private fun liveOk() = link.connected && !glance && speedKnown && kmh.roundToInt() == 0 && prefs.getBoolean("live_view", true)
    private var liveCam: LiveCam? = null
    private var liveBox: FrameLayout? = null

    /** Full screen over the cockpit, made on the first tap (no SurfaceView at cold start); a tap closes it. Parked only. */
    private fun openLive() {
        if (!liveOk() || liveBox != null) return // checked now: liveOffer is up to 1 s old
        val box = FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            contentDescription = "Live camera, tap to close"
            setOnClickListener { closeLive("closed") }
        }
        val sv = android.view.SurfaceView(this)
        sv.holder.addCallback(object : android.view.SurfaceHolder.Callback {
            var cam: LiveCam? = null // this box's own: a newer box's never stopped from here
            override fun surfaceCreated(h: android.view.SurfaceHolder) {
                // Ended on its own (refused, dropped, no decoder): the box closes and says why, never a black screen left up.
                if (liveBox === box) cam = LiveCam(this@MainActivity, link, h.surface) { why -> ui.post { if (liveBox === box) closeLive(why, said = true) } }.also { liveCam = it; it.start() }
            }
            override fun surfaceChanged(h: android.view.SurfaceHolder, f: Int, w: Int, ht: Int) {}
            // The system takes the surface (the cockpit stopping, maybe while closeLive's background stop still runs): the codec
            // must let go first, so this one waits (500 ms at most; at once when it's already released). closeLive never gets here first.
            override fun surfaceDestroyed(h: android.view.SurfaceHolder) { cam?.stopAndWait(); if (liveCam === cam) liveCam = null; cam = null }
        })
        box.addView(sv, FrameLayout.LayoutParams(-1, -1)) // the player is 1280×720, the stream 16:9
        box.addView(TextView(this).apply {
            text = "Live camera · tap to close"; setTextColor(getColor(R.color.text)); textSize = 18f
            val d = resources.displayMetrics.density
            setPadding((22 * d).roundToInt(), (18 * d).roundToInt(), (22 * d).roundToInt(), (18 * d).roundToInt()); setBackgroundColor(0x99000000.toInt())
        }, FrameLayout.LayoutParams(-2, -2))
        (root as ViewGroup).addView(box, FrameLayout.LayoutParams(-1, -1))
        liveBox = box
        Log.i(TAG, "video: opened")
    }

    /** [said]: the stream ended by itself, so the reason shows briefly (parked; never while moving). */
    private fun closeLive(why: String, said: Boolean = false) {
        val box = liveBox ?: return
        liveBox = null
        // Torn down in the background (Uvin, 2026-12-23): moved off the screen at once, so the cockpit and its speed show
        // now (the surface stays alive: a move is not a destroy), and the SurfaceView removed only after the LiveCam
        // thread has released the codec, so nothing waits on the main thread as the car pulls away.
        box.translationX = (root.width + 1).toFloat()
        box.setOnClickListener(null); box.isClickable = false
        box.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val t0 = SystemClock.elapsedRealtime()
        val cam = liveCam; liveCam = null
        val gone = { ui.post { (root as ViewGroup).removeView(box); Log.i(TAG, "video: released after ${SystemClock.elapsedRealtime() - t0} ms") } }
        if (cam != null) cam.stop { gone() } else gone()
        Log.i(TAG, "video: view closed ($why)")
        if (said && kmh < MOVING_KMH) Toast.makeText(this, "Live camera closed: ${if (why == "closed") "the Pixel ended it" else why}", Toast.LENGTH_SHORT).show()
    }

    private fun pixelDown() {
        closeLive("link down")
        np = null; npArt = null; showMedia() // back to the Bluetooth card as it was
        pixelAt = 0L
        if (mockReady) try { getSystemService(LocationManager::class.java).removeTestProvider(LocationManager.GPS_PROVIDER) } catch (e: Exception) { }
        mockReady = false
    }

    /**
     * Google Maps on the player reads Android's GPS provider: with "Select mock location app" set to Aqua One
     * (developer options), Pixel fixes go there too [UNVERIFIED on this head unit]. Without it, a SecurityException, once.
     */
    // ProviderProperties constants are inlined ints with the same values Android 11's Criteria used.
    @android.annotation.SuppressLint("InlinedApi")
    private fun feedMock(l: Location) {
        if (mockDenied) return
        val lm = getSystemService(LocationManager::class.java)
        try {
            if (!mockReady) {
                lm.addTestProvider(LocationManager.GPS_PROVIDER, false, true, false, false, true, true, true,
                    android.location.provider.ProviderProperties.POWER_USAGE_HIGH, android.location.provider.ProviderProperties.ACCURACY_FINE)
                lm.setTestProviderEnabled(LocationManager.GPS_PROVIDER, true)
                mockReady = true
                Log.i(TAG, "link: Pixel fixes go to Android's GPS provider")
            }
            lm.setTestProviderLocation(LocationManager.GPS_PROVIDER, Location(LocationManager.GPS_PROVIDER).apply {
                latitude = l.latitude; longitude = l.longitude; accuracy = l.accuracy; time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                if (l.hasSpeed()) speed = l.speed
                if (l.hasBearing()) bearing = l.bearing
                if (l.hasAltitude()) altitude = l.altitude
            })
        } catch (e: SecurityException) {
            mockDenied = true; mockReady = false
            Log.i(TAG, "link: not the mock location app; Google Maps keeps the player's own GPS")
        } catch (e: Exception) { Log.i(TAG, "link mock: ${e.javaClass.simpleName}") }
    }

    /**
     * "Ask Captain Aqua" with the Pixel linked and online: its on-device recognizer hears anything; a fixed command
     * runs as always, anything else goes to Gemini. False when the Pixel can't take it: the offline voice (Vosk) listens.
     */
    private fun askCaptain(): Boolean {
        if (!link.connected || !online || listening || pixelListening) return false
        if (!link.command(JSONObject().put("t", "listen"))) return false
        speaking?.let { if (it.prio == P_TURN) lines += it }
        speaking = null; tts.stop(); hideAnnounce()
        pixelListening = true
        setDot(Dot.LISTENING); hint.text = "Listening on the Pixel…"
        ui.postDelayed({ if (pixelListening) onPixelHeard(null) }, 12_000) // the Pixel never answered
        return true
    }

    private fun onPixelHeard(text: String?) {
        if (!pixelListening) return
        pixelListening = false
        setDot(Dot.IDLE); refreshIdentity(); pump()
        if (speaking == null && focus != null) doneSpeaking() // the line the Pixel's mic cut never finished
        val t = text?.trim()?.takeIf { it.isNotEmpty() } ?: return answering(echo) { speak("Sorry, I didn't catch that.") } // a reply: speaks muted
        handle(t, open = true) // the Pixel's recogniser hears anything: the intent table, else Gemini
    }

    private var askQ = "" // the pending ask's words, for a local answer when Gemini is slow; never logged
    private var askLook = false // the pending id is a look (sign), not an ask
    private var askEcho = false // the pending ask came from a Pixel talk: its answer goes back as said

    /**
     * A question for Captain Aqua: trip facts only, a place name at most (free tier: Google may read prompts). Gemini
     * gets the intent ids and is asked for JSON, so open speech ("get me home, I'm tired") still runs an intent.
     */
    private fun ask(q: String) {
        val ids = Intents.ids().filter { it !in Intents.NOT_GEMINI }.joinToString(",")
        val ctx = listOfNotNull(
            hereName()?.let { "near $it" },
            flightQ?.let { "heading to ${flightLabel.lowercase(Locale.UK)}" },
            if (kmh >= MOVING_KMH) "driving about ${(kmh / 10).roundToInt() * 10} km/h" else "parked",
            prefs.getString("wx_sky", null)?.let { "weather $it" },
            SimpleDateFormat("EEEE HH:mm", Locale.UK).format(Date()),
        ).joinToString(", ") +
            // No braces: PixelLink.send turns them into parentheses inside strings (LINK.md › Handshake).
            ". Reply only with a JSON object with the keys intent (one of the ids sent with this question when the driver asks for one, else null)," +
            " arg (the place or words that intent needs, else null) and say (Captain's short spoken reply)."
        val id = ++askId
        askQ = q; askLook = false; askEcho = echo
        answered = false
        if (!link.command(JSONObject().put("t", "ask").put("id", id).put("q", q.take(200)).put("ctx", ctx).put("ids", ids)
                .put("lang", prefs.getString("lang", "en")))) { noAnswer("offline"); return }
        // 0.11: a question the car can answer itself (speed, ETA, parked, cost) gets the local answer at 3 s; a later real answer is dropped.
        ui.postDelayed({ if (askId == id && !answered && Offline.intent(q) != null) noAnswer("offline") }, 3_000)
        ui.postDelayed({ if (askId == id && !answered) noAnswer("offline") }, 15_000) // the Pixel never answered
    }

    /** "What does that sign say" (0.10): the Pixel sends its latest rear-camera frame to Gemini once; answer speaks it. */
    private fun look() {
        val id = askId + 1
        if (!link.connected || !link.command(JSONObject().put("t", "look").put("id", id))) { speak("Can't see right now."); return }
        askId = id; askQ = ""; askLook = true; askEcho = echo
        answered = false
        ui.postDelayed({ if (askId == id && !answered) noAnswer("offline") }, 15_000)
    }

    /** The Pixel's answer to the pending ask or look. Only the newest id counts, once. */
    private fun onAnswer(j: JSONObject) {
        if (j.optInt("id") != askId || answered) return
        answered = true
        val text = if (j.isNull("text")) null else j.optString("text")
        when {
            text.isNullOrBlank() -> noAnswer(j.optString("err"))
            askLook -> answering(askEcho) { speak(Intents.look(text)) } // a sign's words are only ever spoken
            else -> answering(askEcho) { geminiReply(text) }
        }
    }

    /** Gemini's JSON (Intents.reply, pure): a known intent runs through doIntent (the same moving rules, never back to Gemini); else its words. */
    private fun geminiReply(text: String) {
        val r = Intents.reply(text, kmh >= MOVING_KMH)
        if (r.run != null) doIntent(r.run, r.arg) else speak(r.say)
    }

    /** No answer from Gemini (429, offline, 3 s for a local question, 15 s): the local answer, else a built-in line. */
    private fun noAnswer(err: String?) {
        answered = true
        answering(askEcho) {
            val i = Offline.intent(askQ)
            speak(when {
                askLook -> "Can't see right now."
                i == null && err == "429" -> "My flight computer is busy right now. I can still take you home, play music, and tell you the time and weather."
                else -> Offline.answer(i, kmh.roundToInt().takeIf { speedKnown }, etaMinutes(), flightQ?.let { flightLabel },
                    parkedPlace(), parkedMinutes(), Logbook.costPerKm(this)?.takeIf { todayMetres > 0 }?.let { (it * todayMetres / 1000).roundToInt() })
            })
        }
    }

    /** An answer the driver asked for: it always speaks (no 60 s repeat rule), and goes back as said when [toPixel]. */
    private inline fun answering(toPixel: Boolean, f: () -> Unit) {
        val e = echo; val r = replying
        echo = toPixel; replying = true
        try { f() } finally { echo = e; replying = r }
    }

    // ---- Messages (1.0 Part I): sender and app until the driver asks; the text is never stored, logged or put in a snap ----

    private var msgId: String? = null
    private var msgFrom = ""
    private var msgChip = false // "Message from X" on the route card until read
    private var msgWait: String? = null // msg_read sent, msg_text not yet here
    private var msgSending: String? = null // msg_reply sent, msg_sent not yet here
    private var replyText: String? = null // the reply waiting for "yes"
    private var replyAt = 0L
    private val msgGate = AlertGate(120_000L) // "Message from X" spoken once per sender per 2 min
    private val alertGate = AlertGate() // a Pixel alert kind at most every 10 s (LINK.md › alert)
    private var hotSaid = false // "The Pixel is hot, vision paused." once a cockpit session

    private fun onMsg(j: JSONObject) {
        val id = j.optString("id").takeIf { Regex("^[0-9a-f]{12}$").matches(it) } ?: return
        val from = clean(j.optString("from")).take(40).ifBlank { return }
        val app = clean(j.optString("app")).take(20).ifBlank { "the Pixel" }
        msgId = id; msgFrom = from; msgChip = true; replyText = null
        showTurn()
        if (msgGate.allow(from, SystemClock.elapsedRealtime())) speak("Message from $from on $app.", id = MSG) // muted: the chip only
    }

    /** "Read it", "messages" or a tap on the chip: the Pixel sends the text once, spoken when it arrives (msg_text). */
    private fun readMsg() {
        val id = msgId ?: run { speak("No new messages."); return }
        if (!link.command(JSONObject().put("t", "msg_read").put("id", id))) { speak("I can't reach the Pixel."); return }
        msgChip = false; showTurn()
        msgWait = id
        ui.postDelayed({ if (msgWait == id) { msgWait = null; speak("The Pixel didn't send the message.") } }, 8_000)
    }

    private fun onMsgText(j: JSONObject) {
        if (msgWait == null || j.optString("id") != msgWait) return
        msgWait = null
        val t = j.optString("text").take(300).filter { !it.isISOControl() }.trim()
        answering(false) { speak(if (t.isEmpty()) "The message has no text." else "$msgFrom says: $t", id = MSG) }
    }

    /** "Reply <words>": asked back first; nothing goes until "yes" within 30 s (confirmReply). */
    private fun replyMsg(words: String) {
        val t = clean(words).take(200)
        when {
            msgId == null -> speak("There's no message to reply to.")
            t.isEmpty() -> speak("What should I send?")
            else -> { replyText = t; replyAt = SystemClock.elapsedRealtime(); speak("Send '$t' to $msgFrom?", id = MSG) }
        }
    }

    private fun confirmReply() {
        val t = replyText; val id = msgId
        replyText = null
        if (t == null || id == null || SystemClock.elapsedRealtime() - replyAt > 30_000) { speak("There's nothing to send."); return }
        if (!link.command(JSONObject().put("t", "msg_reply").put("id", id).put("text", t))) { speak("I can't reach the Pixel."); return }
        msgSending = id
        ui.postDelayed({ if (msgSending == id) { msgSending = null; speak("Couldn't send it.") } }, 15_000)
    }

    private fun onMsgSent(j: JSONObject) {
        if (msgSending == null || j.optString("id") != msgSending) return
        msgSending = null
        answering(false) { speak(if (j.optBoolean("ok")) "Sent." else "Couldn't send it.") }
    }

    /**
     * A Pixel AI warning (0.10): spoken, chimed or shown, never acted on; the same kind at most every 10 s. The lines are
     * Sinhala.kt's keys (a whole line each, so the Sinhala voice can say it); the nearest stop is its own English line.
     */
    private fun onAlert(k: String, v: Int, now: Long, test: Boolean = false) {
        // A sign is remembered even when muted or repeated: limit() uses it while OSM has none for this road. Only on a
        // fresh road with an OSM way (as roadLimit): with no road, a null id would match "no road" and stick everywhere.
        if (k == "sign") {
            val road = Roads.road?.takeIf { System.currentTimeMillis() - it.at < 120_000 && it.id != null } ?: return
            if (v in 20..150) { sign = v to road.id; showLimit(); if (speedKnown) colourSpeed(kmh) }
        }
        if (k !in setOf("fatigue", "distract", "siren", "fcw", "sign", "hot") || !alertGate.allow(k, now)) return
        // Test mode on the Pixel (parked): "Test." first, so a drill is never taken for the real thing.
        if (test && k != "hot" && !(k == "sign" && muted())) speak("Test.", safety = true)
        when (k) {
            // Thermal SEVERE on the Pixel: once a cockpit session; Captain's own line (mute silences it).
            "hot" -> if (!hotSaid) { hotSaid = true; speak("The Pixel is hot, vision paused.") }
            "fatigue" -> if (v >= 2) chimeThen("Wake up! Pull over when it's safe.")
                else { speak("You look tired. Time for a break.", safety = true); nearestStop()?.let { speak(it, safety = true) } }
            "distract" -> speak("Eyes on the road.", safety = true)
            "siren" -> speak("Emergency vehicle nearby. Please make way.", safety = true) // speech ducks the music (transient may-duck focus)
            "fcw" -> chimeThen("Watch out! Vehicle ahead.")
            "sign" -> if (v in 20..150 && !muted()) speak("Speed limit $v.", safety = true) // not a safety call: mute silences it
        }
    }

    /** The speed chime, then a safety line once it has rung (as "Speed."). */
    private fun chimeThen(line: String) { chime(); ui.postDelayed({ speak(line, safety = true) }, 450) }

    /** "The nearest stop is Office, 2.4 kilometres." from the saved places and Home, by straight-line distance; null without any. */
    private fun nearestStop(): String? {
        val l = lastLoc ?: return null
        val all = places().let { p -> p.keys().asSequence().map { it to p.getString(it) }.toList() } + listOfNotNull(prefs.getString("home", null)?.let { "home" to it })
        val (name, m) = all.mapNotNull { (k, at) -> at.split(',').let { p -> p.getOrNull(0)?.toDoubleOrNull()?.let { a -> p.getOrNull(1)?.toDoubleOrNull()?.let { o -> k to distanceM(l.latitude, l.longitude, a, o) } } } }
            .minByOrNull { it.second } ?: return null
        val km = m / 1000f
        val n = if (km < 10) String.format(Locale.UK, "%.1f", km) else km.roundToInt().toString()
        return "The nearest stop is ${name.replaceFirstChar { it.titlecase(Locale.UK) }}, $n kilometres."
    }

    /**
     * Part H: the cabin welcome for a guest; null when it plays, else why not. Called only from the Pixel's welcome act
     * (fromApp), the one way in (Uvin, lessons.md 2026-12-22). The name is used for this announcement and dropped: never
     * stored, logged, put in a snap or sent to Telegram (CLAUDE.md's passenger rule).
     */
    private fun welcome(raw: String): String? {
        val name = Welcome.cleanName(raw) ?: return "Tell me the guest's name, in letters."
        val fresh = System.currentTimeMillis() - prefs.getLong("wx_at", 0L) < 2 * 3600_000L // never old weather as current
        val temp = if (fresh) prefs.getString("wx_text", null)?.substringBefore('°')?.trim()?.toIntOrNull() else null
        val mins = etaMinutes()
        val r = replying
        replying = true // asked for: it plays even with Captain muted
        speak(Welcome.script(Calendar.getInstance().get(Calendar.HOUR_OF_DAY), prefs.getString("name", null), name, flightNo(),
            hereName() ?: Roads.road?.name, temp, if (fresh) prefs.getString("wx_sky", null) else null,
            flightQ?.let { flightLabel }, mins), id = WELCOME)
        replying = r
        return null
    }

    // ---- Dock: player apps, places, More ------------------------------------------------------

    /** Phone, Radio and Music open the player's own apps (HARDWARE.md › Player apps); the tile hides without one. */
    private fun appTile(id: Int, packages: List<String>) {
        val v = findViewById<View>(id)
        val pkg = packages.firstOrNull { packageManager.getLaunchIntentForPackage(it) != null }
        v.visibility = if (pkg == null) View.GONE else View.VISIBLE
        v.setOnClickListener { pkg?.let { p -> packageManager.getLaunchIntentForPackage(p)?.let { start(it) } } }
    }

    private fun moreItem(id: Int, go: () -> Unit) = findViewById<View>(id).setOnClickListener { more.visibility = View.GONE; go() }

    private fun dialogText(body: String) = TextView(this).apply {
        val d = resources.displayMetrics.density
        text = body
        textSize = 22f
        setTextColor(getColor(R.color.text))
        setLineSpacing(0f, 1.15f)
        setPadding((28 * d).toInt(), (12 * d).toInt(), (28 * d).toInt(), (8 * d).toInt())
    }

    private fun info(title: String, body: String, action: Pair<String, () -> Unit>? = null) {
        val b = AlertDialog.Builder(this, R.style.AquaDialog).setTitle(title).setView(dialogText(body)).setNegativeButton("Close", null)
        action?.let { (label, go) -> b.setPositiveButton(label) { _, _ -> go() } }
        b.show()
    }

    /** Large rows (72 px) for a list the driver taps. */
    private fun bigList(title: String, rows: List<Pair<String, () -> Unit>>, onLong: ((Int) -> Boolean)? = null) {
        val d = resources.displayMetrics.density
        val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, rows.map { it.first }) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).apply {
                    textSize = 24f
                    minHeight = (72 * d).toInt()
                    setTextColor(getColor(R.color.text))
                }
        }
        val dlg = AlertDialog.Builder(this, R.style.AquaDialog).setTitle(title)
            .setAdapter(adapter) { _, i -> rows[i].second() }.setNegativeButton("Close", null).show()
        onLong?.let { f -> dlg.listView.setOnItemLongClickListener { _, _, i, _ -> f(i).also { if (it) dlg.dismiss() } } }
    }

    /** Navigate: Home and saved places (the same ones the voice knows), a Telegram destination, or a Maps search. */
    private fun showPlaces() {
        val rows = mutableListOf<Pair<String, () -> Unit>>()
        prefs.getString("home", null)?.let { h -> rows += "Home" to { navigate(h, "Home") } }
        val p = places()
        p.keys().asSequence().sorted().forEach { k -> val t = k.replaceFirstChar { it.titlecase(Locale.UK) }; rows += t to { navigate(p.getString(k), t) } }
        val saved = rows.size // Home and the places: a long-press on one asks to remove it (askRemove)
        pendingDest?.let { q -> rows += "From $pendingFrom: $pendingLabel" to { navigate(q, pendingLabel); pendingDest = null; showTurn() } }
        rows += "Save this spot…" to { saveSpot() }
        rows += "Search in Google Maps" to { openMaps() }
        bigList("Navigate", rows) { i -> (i < saved).also { if (it) askRemove(rows[i].first) } }
    }

    /** Names the current GPS position. Parked only: no keyboard while moving (CLAUDE.md rule 5). */
    private fun saveSpot() {
        if (kmh >= MOVING_KMH) { speak("That's available when we're stopped."); return }
        val l = lastLoc?.takeIf { satFix(it) && SystemClock.elapsedRealtime() - fixAt < 30_000 }
            ?: run { info("Save this spot", "No satellite fix yet, from the car's GPS or the Pixel. Places are saved from one only, so navigation lands in the right place. Try again once the speed shows on the gauge."); return }
        if (!speedKnown) { info("Save this spot", "No speed reading yet, so I can't tell the car is stopped. Try again once the speed shows on the gauge."); return }
        savePlace(l.latitude, l.longitude, "Save this spot")
    }

    /** Removes the saved place [name] (as stored, already through keepWhy) and returns the line to say. */
    private fun removePlace(name: String): String {
        prefs.edit().putString("places", places().apply { remove(name) }.toString()).apply()
        refreshDests()
        return "Removed ${name.replaceFirstChar { it.titlecase(Locale.UK) }}."
    }

    /** R4: "Remove Gym?" from a long-press on a chip or a Navigate row. A dialog, parked only (rule 5); Home stays. */
    private fun askRemove(title: String) {
        if (kmh >= MOVING_KMH) { speak("That's available when we're stopped."); return }
        val name = placeName(title)
        keepWhy(name, places().keys().asSequence().toSet())?.let { speak(if (name == "home") it else "${title.replaceFirstChar { c -> c.titlecase(Locale.UK) }} isn't a saved place yet."); return }
        AlertDialog.Builder(this, R.style.AquaDialog).setTitle("Remove ${name.replaceFirstChar { it.titlecase(Locale.UK) }}?")
            .setPositiveButton("Remove") { _, _ -> speak(if (kmh >= MOVING_KMH) "That's available when we're stopped." else removePlace(name)) }
            .setNegativeButton("Cancel", null).show()
    }

    /** The naming dialog for a place at [la],[lo] (this spot, or a dropped pin): a keyboard, so parked only (rule 5). */
    private fun savePlace(la: Double, lo: Double, title: String) {
        if (kmh >= MOVING_KMH) { speak("That's available when we're stopped."); return }
        val field = EditText(this).apply {
            hint = "Name, for example office"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            filters = arrayOf(InputFilter.LengthFilter(24))
            isSingleLine = true
        }
        keyDialog = AlertDialog.Builder(this, R.style.AquaDialog).setTitle(title).setView(field)
            .setPositiveButton("Save") { _, _ ->
                val name = field.text.toString().lowercase(Locale.UK).filter { it.isLetter() || it == ' ' }.trim().replace(Regex(" +"), " ")
                if (name.isEmpty()) { speak("Not saved: the name needs letters."); return@setPositiveButton }
                val at = "$la,$lo"
                val had = prefs.contains("home")
                if (name == "home") prefs.edit().putString("home", at).apply()
                else prefs.edit().putString("places", places().put(name, at).toString()).apply()
                hidePin(); refreshDests()
                val unknown = Ears.unknownWords(name)
                speak(when { name == "home" -> if (had) "Home updated." else "Home saved."
                    unknown.isEmpty() -> "Saved. Say take me to $name."
                    else -> "Saved. Pick it in Navigate: voice doesn't know the word ${unknown.first()}." })
            }.setNegativeButton("Cancel", null).show()
    }

    private fun tripsText(): String = listOfNotNull(todayText(),
        Logbook.currentTripLine(this)?.let { "Now: $it" },
        "Last: " + (Logbook.lastTripLine(this) ?: "no finished trip yet")).joinToString("\n\n")

    private fun weatherText(): String {
        val line = prefs.getString("wx_line", null) ?: return "No weather yet. It updates when the player is online."
        val at = prefs.getLong("wx_at", 0L)
        return "$line\n\nUpdated ${SimpleDateFormat("EEE HH:mm", Locale.UK).format(Date(at))}" + (age(at)?.let { ", $it" } ?: "") +
            if (online) "." else ". Offline: this is the last forecast the player got."
    }

    private fun telegramText(): String {
        val waiting = try { org.json.JSONArray(prefs.getString("tg_out", "[]")).length() } catch (e: Exception) { 0 }
        val queue = if (waiting > 0) "\n\n$waiting message${if (waiting == 1) "" else "s"} waiting to send" + (if (online) "." else " when the player is back online.") else ""
        return when {
            Telegram.linked(this) -> "Linked to ${Telegram.linkedName(this) ?: "your account"}." + queue
            Telegram.token(this) != null -> "Bot token saved, not paired yet. System › Link Telegram shows the pairing code."
            else -> "Not linked. System › Link Telegram, then scan the code with your phone."
        }
    }

    /** The spot saved at power-off, opened in Google Maps. */
    private fun parkedCar() {
        val at = prefs.getString("parked", null)
            ?: run { info("Parked car", "No parked spot yet. It's saved each time the car switches off with a position."); return }
        val time = SimpleDateFormat("EEE d MMM, HH:mm", Locale.UK).format(Date(prefs.getLong("parked_at", 0L)))
        info("Parked car", "Saved $time.", "Open in Maps" to {
            if (!start(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$at?q=" + Uri.encode("$at(Parked car)"))).setPackage(MAPS))) openMaps()
        })
    }

    // ---- Owner's phone (Bluetooth) --------------------------------------------------------------

    private val btProxies = mutableListOf<Pair<Int, BluetoothProfile>>()

    /** The player connects to a phone as an A2DP sink (11) and hands-free client (16); both proxies list it. */
    private fun watchPhone() {
        val bt = getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val l = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(p: Int, proxy: BluetoothProfile) { if (isDestroyed) bt.closeProfileProxy(p, proxy) else btProxies += p to proxy }
            override fun onServiceDisconnected(p: Int) { btProxies.removeAll { it.first == p } }
        }
        for (p in intArrayOf(11, 16, BluetoothProfile.HEADSET, BluetoothProfile.A2DP))
            try { bt.getProfileProxy(this, l, p) } catch (e: Exception) { Log.i(TAG, "bluetooth profile $p: $e") }
    }

    /**
     * True when the owner's phone is connected. Its address is learned the first time a connected phone's name holds
     * the driver's name ("Uvin's iPhone"), and kept in prefs: nothing about the phone is built into the APK.
     */
    @android.annotation.SuppressLint("MissingPermission") // BLUETOOTH is granted at install on the player's Android 11
    private fun ownerPhone(proxies: List<Pair<Int, BluetoothProfile>> = btProxies): Boolean {
        val devices = try { proxies.flatMap { it.second.connectedDevices } } catch (e: SecurityException) { return false }
        prefs.getString("owner_bt", null)?.let { saved -> if (devices.any { it.address == saved }) return true } // else maybe a new phone
        val name = prefs.getString("name", "").orEmpty().trim()
        if (name.length < 2) return false
        val d = devices.firstOrNull { (try { it.name } catch (e: SecurityException) { null }).orEmpty().contains(name, ignoreCase = true) }
            ?: return false
        prefs.edit().putString("owner_bt", d.address).apply()
        return true
    }

    /** Press feedback on cards and tiles. Skipped while moving (rule 5). */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun press(v: View) = v.setOnTouchListener { view, e ->
        if (!stage.moving) when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start()
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                view.animate().scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
        }
        false
    }

    // ---- Telegram (direct Bot API, see Telegram.kt) --------------------------------------------

    private var polling = false
    @Volatile private var snapUrl: String? = null // rebuilt every tick on the UI thread; the poll thread only reads it
    private var pendingDest: String? = null
    private var pendingFrom = "Telegram" // who sent the waiting destination, shown on the route card
    private var pendingLabel = ""

    private fun pollTelegram() {
        if (polling || !Vault.has(this, "tg_token")) return // the poll thread reads (and retries) the token off the main thread
        polling = true
        Thread {
            val t0 = SystemClock.elapsedRealtime()
            // While the iPhone's live location flows, long-poll (8 s) and go straight round again: each point lands within
            // about a second. One open request costs the iPhone's hotspot less than frequent short polls. Otherwise every 10 s.
            val live = SystemClock.elapsedRealtime() - phoneAt < 60_000
            val n = Telegram.poll(this, { m -> runOnUiThread { onTelegram(m) } }, { topic, m -> runOnUiThread { onTopic(topic, m) } },
                { data -> runOnUiThread { onConfirm(data) } }, wait = if (live) 8 else 0)
            Log.i(TAG, "telegram round ${SystemClock.elapsedRealtime() - t0} ms, ${if (n < 0) "offline" else "$n updates"}, net $netRoute")
            runOnUiThread {
                polling = false
                // Replies to these updates are queued on the UI thread after this round's flush: send them in 1.5 s, not 10.
                if (!isDestroyed && n >= 0 && SystemClock.elapsedRealtime() - phoneAt < 60_000) ui.post { pollTelegram() }
                else if (n > 0 && !isDestroyed) ui.postDelayed({ pollTelegram() }, 1500)
            }
        }.start()
    }

    private fun onTelegram(m: JSONObject) {
        val loc = m.optJSONObject("location")
        val fwd = m.has("forward_origin") || m.has("forward_date") // a friend's live location, forwarded: a destination
        if (loc != null && !fwd && (loc.has("live_period") || m.has("edit_date"))) { // the iPhone's live location, never a destination
            if (loc.has("live_period")) onPhoneFix(loc, m.optLong("edit_date", m.optLong("date")))
            return
        }
        msgCount++
        if (loc != null) {
            val title = m.optJSONObject("venue")?.optString("title").orEmpty().ifBlank { "a shared location" }
            setDestination("${loc.getDouble("latitude")},${loc.getDouble("longitude")}", title)
            return
        }
        m.optJSONObject("web_app_data")?.let { fromApp(it.optString("data")); return } // has no text
        val t = m.optString("text").trim()
        if (t.startsWith("/start ")) { startAction(t.removePrefix("/start ").trim()); return }
        when {
            t.startsWith("/app") -> Telegram.send(this, "Here's your car.") // the reply carries the Open Aqua One button
            t.startsWith("/where") -> Telegram.send(this, lastLoc?.let { "${motionWords()}. ${mapLink(it)}" } ?: "No GPS fix yet.")
            t.startsWith("/status") -> Telegram.send(this, statusText())
            t.startsWith("/say ") -> {
                speak("Message from Telegram. " + t.removePrefix("/say ").trim().take(200))
                Telegram.send(this, "Said it in the car.")
            }
            t.startsWith("/go ") -> t.removePrefix("/go ").trim().takeIf { it.isNotEmpty() }?.let { q ->
                // Home and saved places go as coordinates, so Google's traffic check runs on the way.
                val key = q.lowercase(Locale.UK)
                val at = if (key == "home") prefs.getString("home", null) else places().optString(key).ifEmpty { null }
                setDestination(at ?: q, q)
            }
            else -> Telegram.send(this, "Commands: /app, /status, /where, /say <text>, /go <place>. Or share a location to send it to the car.")
        }
    }

    private fun motionWords() = when {
        kmh < MOVING_KMH -> "Parked"
        !speedKnown -> "Driving, no speed reading"
        else -> "Driving ${kmh.roundToInt()} km/h" + if (speedSource == "fused") " (Wi-Fi estimate)" else ""
    }

    private fun statusText() = listOfNotNull(
        motionWords(),
        weather.text.toString().takeIf { it.isNotBlank() },
        todayText(), statusLine()).joinToString("\n")

    /** A button in the Mini App, sent with sendData as {"a": action, "q": text}. Same owner checks as any message. */
    /** [confirmed]: Uvin tapped Confirm in the private chat for this exact action (askConfirm → onConfirm), or it came from the paired Pixel. */
    /** [reply] takes (line, Telegram topic, ok); the default posts to Telegram as always. [from] names the source in spoken lines. */
    private fun fromApp(data: String, confirmed: Boolean = false, from: String = "Telegram",
                        reply: (String, String?, Boolean) -> Unit = { t, topic, _ -> Telegram.send(this, t, topic) }) {
        fun ok(t: String, topic: String? = null) = reply(t, topic, true)
        fun no(t: String) = reply(t, null, false)
        val j = try { JSONObject(data) } catch (e: Exception) { null }
        val q = clean((j?.opt("q") as? String).orEmpty())
        // 1.0.0 final: the same act (a + q) from any source runs once within 3 s, so a Telegram tap and the same Pixel tap never both run.
        // A Telegram Confirm is Uvin's own tap on an act that may already be recorded (the Mini App's ask): it is recorded
        // here too, so the same Pixel act within 3 s doesn't run again, but never refused by the rule itself.
        if (prefs.getBoolean("link_fast", true) && !actOnce.first(j?.optString("a").orEmpty(), q, SystemClock.elapsedRealtime()) && !(confirmed && from == "Telegram")) { ok("Already done."); return }
        when (j?.optString("a")) {
            "go" -> { val g = Acts.parseGo(q); when {
                g == null -> no("Type a place to go to.")
                g.la != null && g.lo != null -> setDestination(String.format(Locale.US, "%.6f,%.6f", g.la, g.lo), g.name.ifEmpty { "the pinned place" }.take(40), from, reply)
                q.startsWith("@") -> no("Those coordinates don't look right.")
                places().has(q.lowercase(Locale.UK)) -> setDestination(places().getString(q.lowercase(Locale.UK)), q, from, reply)
                q.equals("home", ignoreCase = true) && prefs.contains("home") -> setDestination(prefs.getString("home", "")!!, "Home", from, reply)
                else -> setDestination(q, q, from, reply)
            } }
            // 1.0, the Pixel only (never the Mini App or Telegram: a typed "yes" there must not confirm a message reply).
            "talk" -> if (from != "the Pixel") no("That action isn't supported.") else if (q.isEmpty()) no("Say something first.") else {
                answering(true) { handle(q, open = true) } // as said in the car: the same intents and moving rules; replies go back as said
                ok("Heard.")
            }
            "mute" -> if (from != "the Pixel") no("That action isn't supported.") else when (q.lowercase(Locale.ROOT)) {
                "on", "off", "" -> { setMute(if (q.isEmpty()) !muted() else q.equals("on", true)); ok(if (muted()) "Captain muted." else "Captain speaking.") }
                else -> no("Mute takes on or off.")
            }
            "yt" -> if (from != "the Pixel") no("That action isn't supported.") else Acts.ytId(q)?.let { if (openCinema(it)) ok("Playing in the car.") else no("YouTube didn't open on the car.") }
                ?: no("That isn't a YouTube video id.")
            "welcome" -> if (from != "the Pixel") no("That action isn't supported.") else welcome(q)?.let { no(it) } ?: ok("The welcome is playing in the car.")
            "end" -> if (from != "the Pixel") no("That action isn't supported.") else ok(if (endNav()) "Trip ended." else MAPS_ON) // Telegram's /start list has no end
            "fuel" -> ok(Logbook.fuel(this, q), "Fuel & Costs")
            "done" -> ok(Logbook.done(this, q), "Service & Reminders")
            "lim" -> q.toIntOrNull()?.takeIf { it in LIMITS }?.let { setLimit(it, spoken = false); ok("Limit set to $it on the car.") }
                ?: no("The limit can be 50, 70, 120 or 150.")
            "sp" -> {
                val (sent, name) = placeFrom(q) ?: (null to "")
                // The Pixel saves the car's own position: the fresh satellite fix itself (saveSpot's rule), never q's, which is the
                // last snap's and may be a coarse or remembered one (onFix, startGps). The Mini App's q is a shared location.
                val fix = if (from == "the Pixel") lastLoc?.takeIf { satFix(it) && SystemClock.elapsedRealtime() - fixAt < 30_000 } else null
                val at = if (from == "the Pixel") fix?.let { "${it.latitude},${it.longitude}" } else sent
                if (sent == null || name.isEmpty()) no("Send a position and a name, for example the gym.")
                else if (!confirmed) askConfirm(j, "From the Mini App.") // a saved place can replace Home: always Uvin's own Confirm
                else if (at == null) no("Not saved: the car has no satellite fix yet, so the place could be far off. Try again once it has one.")
                else if (name == "home") {
                    val line = if (prefs.contains("home")) "Home updated." else "Home saved."
                    prefs.edit().putString("home", at).apply(); refreshDests()
                    speak(line) // Home moving is worth hearing in the car too
                    ok(line)
                } else {
                    prefs.edit().putString("places", places().put(name, at).toString()).apply(); refreshDests()
                    val unknown = Ears.unknownWords(name)
                    ok("Saved \"$name\" on the car." + if (unknown.isEmpty()) " Say take me to $name." else " Pick it in Navigate: voice doesn't know \"${unknown.first()}\".")
                }
            }
            // 1.1.7 D, the Pixel only: the Trip review list, and Uvin's Right (1), Wrong (-1) or clear (0) on one warning, "t m".
            "warns" -> if (from != "the Pixel") no("That action isn't supported.") else if (!prefs.getBoolean("trip_review", false)) no("Trip review is off in the car's System.")
                else if (sendWarns()) ok("Sent.") else no("I can't reach the Pixel.")
            "warn_mark" -> if (from != "the Pixel") no("That action isn't supported.") else if (!prefs.getBoolean("trip_review", false)) no("Trip review is off in the car's System.") else {
                val p = q.split(' ')
                val m = p.getOrNull(1)?.toIntOrNull()?.takeIf { it in -1..1 }
                (if (m == null) null else p[0].toLongOrNull()?.let { markWarn(it, m) })?.let { ok(it) } ?: no("That warning isn't on the car.")
            }
            // R4 (1.0.4), the Pixel only like end: Remove a saved place by name; Home stays (keepWhy).
            "dp" -> if (from != "the Pixel") no("That action isn't supported.") else {
                val name = placeName(q)
                keepWhy(name, places().keys().asSequence().toSet())?.let { no(it) } ?: ok(removePlace(name))
            }
            "home" -> {
                if (prefs.contains("home")) ok("Starting the route home.") else no("Home isn't saved on the car yet.")
                handle("take me home")
            }
            "say" -> if (q.isEmpty()) no("Type something to say.") else {
                speak("Message from $from. $q")
                ok("Said it in the car.")
            }
            "spin" -> {
                ok(if (stage.moving) "The car is moving, so the screen stays still." else "Turning the car on the screen.")
                stage.spin() // does nothing while moving
            }
            "status" -> ok(statusText())
            // Part 2: music from Telegram or the Mini App is the Pixel's own session (media, with a cid: a resend never skips
            // twice; the 3 s same-act rule above stops a double tap). Car buttons and car voice use the player's session.
            "play", "pause", "next", "previous" -> when {
                from == "the Pixel" || !prefs.getBoolean("music_pixel", true) -> no("That action isn't supported.")
                link.command(JSONObject().put("t", "media").put("a", j.optString("a"))) -> ok("Sent to the Pixel's music.")
                else -> no("The Pixel isn't linked.")
            }
            "brief" -> {
                speak(preflight())
                ok("Reading the briefing in the car.")
            }
            else -> no("That action isn't supported.")
        }
    }

    /**
     * The car for the Mini App (SPEC › Mini App): compact JSON, base64url without padding or line breaks.
     * Fields without a value are left out. Worst case (24-char names, 80-char route text) is about 570 URL characters in
     * Latin script and about 1,130 in Sinhala, under the 1,500 the Mini App allows; the 1.0 route keys (eta, dm, dla,
     * dlo) add about 80.
     */
    private fun snapshot(drop: Set<String> = emptySet(), nonce: String? = null): String =
        Base64.encodeToString(snapJson(drop, nonce).toString().toByteArray(), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    /** The snapshot as JSON: the link (base64url, above) and the live broadcast (encrypted, Live.kt) share it. */
    private fun snapJson(drop: Set<String> = emptySet(), nonce: String? = null): JSONObject {
        val gpsOk = speedKnown // a fresh GPS reading with speed
        val j = JSONObject().put("v", 1).put("t", wallNow() / 1000).put("c", callSign(this))
        prefs.getString("name", null)?.takeIf { it.isNotBlank() }?.let { j.put("n", it) }
        prefs.getString("plate", null)?.takeIf { it.isNotBlank() }?.let { j.put("p", it) }
        j.put("s", if (kmh >= MOVING_KMH) "driving" else "parked")
        if (gpsOk) j.put("k", kmh.roundToInt())
        if (bearing >= 0) j.put("h", bearing)
        lastLoc?.let { j.put("la", Math.round(it.latitude * 1e5) / 1e5).put("lo", Math.round(it.longitude * 1e5) / 1e5) }
        weather.text.toString().takeIf { it.isNotBlank() }?.let { j.put("w", it) }
        if (todayKey.isNotEmpty()) j.put("tk", Math.round(todayMetres / 100.0) / 10.0).put("td", todaySeconds)
        j.put("g", gpsOk)
        // Which source carries the speed, and what the GPS chip really is (0.7.10+: Wi-Fi estimate, iPhone GPS).
        if (speedKnown) j.put("ss", when (speedSource) { "fused" -> "wifi"; "iPhone" -> "iphone"; "Pixel" -> "pixel"; "GPS" -> "gps"; "headunit" -> "headunit"; else -> "car" })
        j.put("gs", gpsWords().take(60))
        if (routeTo != null && trafficMin >= 0 && SystemClock.elapsedRealtime() - trafficAt < 15 * 60_000) j.put("tf", trafficMin)
        if (flightQ != null) j.put("d", flightLabel.take(80)) else if (pendingDest != null) j.put("d", pendingLabel.take(80)) // one destination everywhere
        // 1.0 C7, while the flight has a route: arrival (unix s), metres left, and where it ends.
        flightLeft().takeIf { it >= 0 }?.let { left -> j.put("eta", wallNow() / 1000 + left); if (flightMeters > 0) j.put("dm", metresLeft(left)) }
        flightTo?.split(',')?.let { p -> p.getOrNull(0)?.toDoubleOrNull()?.let { a -> p.getOrNull(1)?.toDoubleOrNull()?.let { o ->
            j.put("dla", Math.round(a * 1e5) / 1e5).put("dlo", Math.round(o * 1e5) / 1e5) } } }
        CarListener.turn?.let { j.put("nav", it.take(80)) }
        Logbook.tripArray(this)?.let { j.put("tr", it) }
        if (kmh < MOVING_KMH && !Logbook.tripRunning(this)) prefs.getLong("parked_at", 0L).takeIf { it > 0 }?.let { j.put("pt", it / 1000) }
        val cpk = Logbook.costPerKm(this)
        val kpl = Logbook.kmPerLitre(this)
        if (cpk != null || kpl != null) j.put("fu", org.json.JSONArray().put(cpk?.let { (it * 10).roundToInt() } ?: 0).put(kpl?.let { (it * 10).roundToInt() } ?: 0))
        Logbook.nextReminder(this)?.let { j.put("rm", it.take(40)) }
        Logbook.nextReminderKey(this)?.let { j.put("rk", it.take(24)) }
        places().keys().asSequence().sorted().take(8).map { it.take(16) }.toList().takeIf { it.isNotEmpty() }?.let { j.put("pl", org.json.JSONArray(it)) }
        j.put("sl", limit())
        j.put("vo", Ears.ready) // the offline voice model is loaded
        j.put("mu", muted()) // Captain muted (1.0 C2)
        j.put("ob", "none") // no OBD adapter fitted today; the Pixel shows "Not fitted"
        Roads.road?.takeIf { System.currentTimeMillis() - it.at < 300_000 }?.let { r ->
            (r.name ?: r.ref)?.let { j.put("rd", it.take(40)) }
            r.limit?.let { j.put("lm", it) }
        }
        drop.forEach { j.remove(it) }
        nonce?.let { j.put("x", it) } // group launches only: proves an action came from a card this car posted
        if (nonce != null) prefs.getString("tg_bot", null)?.takeIf { it.isNotBlank() }?.let { j.put("b", it) } // the app's t.me link
        return j
    }

    /** Mini App text: no control or invisible format characters (bidi overrides, zero-width), at most 200 chars. */
    private fun setDestination(q: String, label: String, from: String = "Telegram",
                               reply: (String, String?, Boolean) -> Unit = { t, topic, _ -> Telegram.send(this, t, topic) }) {
        if (from == "the Pixel") { // the driver's own phone: the flight is set at once; Google Maps opens now if parked
            setFlight(label, q)
            if (kmh < MOVING_KMH) { speak("Setting a course for ${label.take(60)}."); navigate(q, label); reply("Going to ${label.take(60)}.", null, true); return }
        }
        pendingDest = q
        pendingLabel = label.take(60)
        pendingFrom = from
        showTurn()
        speak("New destination from $from: $pendingLabel. Tap the route card to go.")
        reply("Sent to the car: $pendingLabel. It's waiting on the route card.", null, true)
    }

    private fun mapLink(l: Location) = String.format(Locale.US, "https://maps.google.com/?q=%.5f,%.5f", l.latitude, l.longitude)

    // ---- Aqua One HQ (Telegram group with topics, see Hq.kt) ------------------------------------

    private var stoppedSince = 0L
    private var overSince = 0L
    private var speedAlerted = false
    private val warnedHazards = mutableSetOf<Int>()
    private var wipeCode: String? = null
    private var wipeUntil = 0L

    /** Hands the poll thread what it posts: the Launcher card, its Mini App link, and the live-location state. */
    private fun updateHq() {
        Hq.cardText = cardText()
        Hq.cardUrl = "https://t.me/" + prefs.getString("tg_bot", "AquaOneHQ_bot") + "?startapp=" + startSnapshot()
        Hq.driving = Logbook.tripRunning(this)
        Hq.la = lastLoc?.latitude
        Hq.lo = lastLoc?.longitude
    }

    /** startapp allows 512 characters of A-Z a-z 0-9 _ -: drop the longest optional fields until it fits. */
    private fun startSnapshot(): String {
        val x = cardNonce()
        val order = listOf("pl", "gs", "tf", "nav", "d", "rm", "rk", "rd", "w", "tr", "n", "c", "fu", "p")
        return (0..order.size).asSequence().map { snapshot(order.take(it).toSet(), x) }.firstOrNull { it.length <= 512 }
            ?: snapshot(order.toSet(), x)
    }

    // Nonces in the card's snapshot, one a minute, accepted for 30 min. A /start action without a live one is refused,
    // so a crafted t.me/<bot>?start=say_... link can't make the car speak or navigate.
    private val nonces = ArrayDeque<Pair<String, Long>>()

    private fun cardNonce(): String {
        val now = SystemClock.elapsedRealtime()
        while (nonces.isNotEmpty() && now - nonces.first().second > 30 * 60_000) nonces.removeFirst()
        if (nonces.isEmpty() || now - nonces.last().second >= 60_000) {
            val abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
            val r = java.security.SecureRandom()
            nonces.addLast(String(CharArray(8) { abc[r.nextInt(abc.length)] }) to now)
        }
        return nonces.last().first
    }

    private fun liveNonce(x: String?) =
        x != null && nonces.any { it.first == x && SystemClock.elapsedRealtime() - it.second <= 30 * 60_000 }

    private fun cardText(): String {
        val plate = prefs.getString("plate", "").orEmpty()
        return listOf(
            callSign(this) + if (plate.isBlank()) "" else " · $plate",
            if (!speedKnown && kmh >= MOVING_KMH) "Driving, no GPS fix" else if (kmh >= MOVING_KMH) "Driving ${kmh.roundToInt()} km/h"
            else "Parked" + (lastLoc?.let { " · ${mapLink(it)}" } ?: ""),
            "Fuel: " + (Logbook.fuelLine(this) ?: "send /fuel 5000 in Fuel & Costs after a fill"),
            "Last trip: " + (Logbook.lastTripLine(this) ?: "none yet"),
            "Next: " + (Logbook.nextReminder(this) ?: "no reminders yet; /remind oil 5000km in Service & Reminders"),
            "Updated ${SimpleDateFormat("HH:mm", Locale.UK).format(Date())}",
        ).joinToString("\n")
    }

    private fun endTrip() {
        saveRoadIdx(); cellAt = null
        if (CarListener.turn == null) routeTo = null // trip over and Maps not navigating: stop the route check (a fuel stop keeps it)
        // B3: where a real trip (200 m+) ended, read before Logbook.endTrip removes it; never with a 1970 clock.
        val last = prefs.getString("trip", null)?.let { try { JSONObject(it) } catch (e: Exception) { null } }
        val report = Logbook.endTrip(this) { Telegram.sendFile(this, it, "Route of this trip (GPX)", "Trips") } // after the report, never before
        java.io.File(filesDir, "jolts.csv").takeIf { it.length() > 0 }?.let { f -> // the jolt log goes once, then starts again
            val out = java.io.File(filesDir, "jolts-${wallNow()}.csv")
            if (f.renameTo(out)) Telegram.sendFile(this, out, "Jolts this trip: time, kind, lat, lon, km/h, g (for the speed bump threshold)", "Trips")
        }
        filesDir.listFiles { x -> x.name.startsWith("jolts-") }?.sortedByDescending { it.name }?.drop(10)?.forEach { it.delete() } // ponytail: 10 kept, sent or not
        learnBumps(); usualSeen.clear()
        if (prefs.getBoolean("trip_review", false)) sendWarns() // the Pixel's Trip review has the trip at once
        report?.let { Telegram.send(this, it, "Trips") }
        if (report != null && last != null && last.has("la1") && clockOk()) saveTripEnd(SmartDest.TripEnd(wallNow(), last.optDouble("la1"), last.optDouble("lo1")))
        // Cinema opened during this stop is for the drive that follows it: only an older opening ends with the trip.
        if (cinemaAt < stoppedSince) cinemaGuard.flightEnded()
        cinemaSaid = false
        Live.force = true // trip over: the Mini App shows it at once
        moveStartAt = 0L
        turbulenceSaid = false; altSaid.clear() // each trip gets its own turbulence and altitude calls
        speedAlerted = false
        warnedHazards.clear()
        warnedPotholes.clear(); warnedFloods.clear() // each pothole and flood spot once a trip
        Hq.driving = false
    }

    /** Speeding above the alert speed for 10 s (once a trip) and marked hazards within 300 m go to Alerts. */
    /** Above the alert speed for 10 s on a real reading (never a Wi-Fi estimate): once a trip, to Alerts. */
    private fun watchSpeeding(v: Float) {
        val now = SystemClock.elapsedRealtime()
        val limit = prefs.getInt("speed_alert", 100)
        if (speedSource == "fused") return // an estimate neither starts nor clears the 10 s count
        if (v > limit) {
            if (overSince == 0L) overSince = now
            if (!speedAlerted && now - overSince >= 10_000) {
                speedAlerted = true
                Telegram.send(this, "Speeding: ${v.roundToInt()} km/h, alert set at $limit." + (lastLoc?.let { " " + mapLink(it) } ?: ""), "Alerts")
            }
        } else overSince = 0L
    }

    /** Marked hazards within 300 m go to Alerts and are spoken, once each. */
    private fun watchHazards(l: Location, v: Float) {
        if (v < MOVING_KMH) return
        val h = Logbook.hazardNear(this, l.latitude, l.longitude)
        if (h >= 0 && warnedHazards.add(h)) {
            roadWarn("hazard", "Hazard ahead.")
            Telegram.send(this, "Hazard warning: a marked hazard is within 300 m. ${mapLink(l)}", "Alerts")
        }
    }

    // ---- Pothole Memory and Monsoon Mode (RoadMemory.kt) ----

    private var potholeCache: List<Potholes.Hit>? = null
    private fun potholes() = potholeCache ?: Logbook.potholes(this).also { potholeCache = it }
    private fun savePotholes(h: List<Potholes.Hit>) { potholeCache = h; Logbook.savePotholes(this, h) }
    private val warnedPotholes = mutableSetOf<Long>()
    private val warnedFloods = mutableSetOf<String>()
    private var floodCache: List<Pair<Double, Double>>? = null
    private fun floods() = floodCache ?: Logbook.floods(this).also { floodCache = it }

    /** A satellite fix under 3 s old: a bump or a voice mark lands where the car is, not where it was. */
    private fun freshPos() = lastLoc?.takeIf { satFix(it) && SystemClock.elapsedRealtime() - fixAt < 3000 }

    /** A Pixel bump while moving: stored with the place and the day (2 on different days confirm a pothole). */
    private fun potholeHit() {
        val l = freshPos() ?: return
        if (!clockOk()) return // the day decides confirmation: not before the clock is right
        val hits = potholes()
        if (!Potholes.bumpNear(hits, l.latitude, l.longitude)) Logbook.onPothole(this) // a relabelled speed bump isn't a pothole hit
        savePotholes(Potholes.add(hits, Potholes.Hit(wallNow(), l.latitude, l.longitude, java.time.Instant.ofEpochMilli(wallNow()).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toEpochDay().toInt())))
    }

    /** "Pothole ahead." once per pothole a trip, 150–250 m ahead within 30°, at 25 km/h or more. */
    private fun watchPotholes(l: Location, v: Float) {
        val mine = prefs.getBoolean("my_roads", false) && clockOk() && roadIdx?.let { MyRoads.mine(it, MyRoads.cell(l.latitude, l.longitude), today()) } == true
        val i = Potholes.ahead(potholes(), l.latitude, l.longitude, bearing.toDouble(), v, warnedPotholes, any = mine) ?: return
        warnedPotholes += Potholes.cluster(potholes(), i, 2 * Potholes.SAME_M) // GPS scatter can spread one pothole past 15 m
        val h = potholes()[i]
        roadWarn(h.kind.ifEmpty { "pothole" }, Potholes.line(h.kind), h.t)
    }

    // ---- My Roads (1.1 I.2): 50 m cells by day, live from GPS; myroads.json on the player only, never sent or logged ----
    @Volatile private var roadIdx: MutableMap<String, MutableSet<Int>>? = null // null until loaded off the main thread
    private var cellAt: Location? = null
    private var cellsSavedAt = 0L

    private fun today() = java.time.Instant.ofEpochMilli(wallNow()).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toEpochDay().toInt()

    private fun loadRoadIdx() = Thread {
        val m = HashMap<String, MutableSet<Int>>()
        try {
            val j = JSONObject(java.io.File(filesDir, "myroads.json").readText())
            for (k in j.keys()) { val a = j.getJSONArray(k); m[k] = (0 until a.length()).map { a.getInt(it) }.toMutableSet() }
        } catch (e: Exception) { } // none yet, or unreadable: start empty
        val u = HashMap<String, Usual.Cell>()
        try {
            val j = JSONObject(java.io.File(filesDir, "usual.json").readText())
            for (k in j.keys()) { val a = j.getJSONArray(k); u[k] = Usual.Cell(a.getDouble(0), a.getInt(1), a.getInt(2)) }
        } catch (e: Exception) { }
        ui.post { roadIdx = m; usual = u }
    }.start()

    /** The cells crossed since the last moving satellite fix, under today's date; saved every 5 min and at trip end. */
    private fun roadCells(l: Location, v: Float) {
        val idx = roadIdx ?: return
        if (v < MOVING_KMH || !satFix(l) || !clockOk() || !Logbook.tripRunning(this)) { cellAt = null; return }
        val p = cellAt ?: l
        val cells = MyRoads.cellsAlong(p.latitude, p.longitude, l.latitude, l.longitude)
        MyRoads.add(idx, cells, today())
        // 1.1.7 B: the first fix of a trip in each cell and direction is that trip's pass.
        if (prefs.getBoolean("usual_speed", false)) usual?.let { u -> if (bearing >= 0) for (c in cells) Usual.key(c, bearing.toDouble()).let { k -> if (usualSeen.add(k)) Usual.add(u, k, v.toDouble(), today()) } }
        cellAt = l
        if (SystemClock.elapsedRealtime() - cellsSavedAt > 5 * 60_000) saveRoadIdx()
    }

    private fun saveRoadIdx() {
        val idx = roadIdx ?: return
        cellsSavedAt = SystemClock.elapsedRealtime()
        val copy = idx.mapValues { it.value.toList() } // copied here, written on a worker
        val ucopy = usual?.takeIf { prefs.getBoolean("usual_speed", false) }?.let { u -> Usual.prune(u, today()); u.mapValues { (_, c) -> Triple(c.kmh, c.n, c.day) } }
        Thread {
            val j = JSONObject(); copy.forEach { (k, d) -> j.put(k, org.json.JSONArray(d)) }
            try { java.io.File(filesDir, "myroads.json.tmp").apply { writeText(j.toString()); renameTo(java.io.File(filesDir, "myroads.json")) } } catch (e: Exception) { }
            if (ucopy != null) {
                val uj = JSONObject(); ucopy.forEach { (k, c) -> uj.put(k, org.json.JSONArray().put(Math.round(c.first * 10) / 10.0).put(c.second).put(c.third)) }
                try { java.io.File(filesDir, "usual.json.tmp").apply { writeText(uj.toString()); renameTo(java.io.File(filesDir, "usual.json")) } } catch (e: Exception) { }
            }
        }.start()
    }

    /**
     * 1.1.2 jolt log (jolt_log): every Pixel bump and smaller jolt while moving, with place, speed and g, so the speed
     * bump threshold comes from real drives. On the player only, sent to Uvin's own Telegram (Trips) with the trip's GPX.
     */
    private fun joltLog(ev: String, g: Double) {
        if ((ev != "bump" && ev != "jolt") || kmh < MOVING_KMH || !prefs.getBoolean("jolt_log", true)) return
        val l = freshPos() ?: return
        val line = String.format(Locale.US, "%d,%s,%.6f,%.6f,%.0f,%.2f\n", wallNow(), ev, l.latitude, l.longitude, kmh, g)
        val f = java.io.File(filesDir, "jolts.csv")
        Thread { try { if (f.length() < 200_000) f.appendText(line) } catch (e: java.io.IOException) { } }.start()
    }

    /** Every road warning is said here, and logged for the Pixel's Trip review (1.1 I.6, 1.1.7 D): [spot] its hit's t, 0 for none. */
    // [safety] false: advice (usual speed), spoken as an info line, never over a turn instruction, a call or mute.
    private fun roadWarn(type: String, line: String, spot: Long = 0L, safety: Boolean = true) {
        if (clockOk() && prefs.getBoolean("trip_review", false)) { Warns.add(warns(), Warns.Warn(Warns.nextId(warns(), wallNow()), type, spot)); saveWarns() }
        speak(line, safety = safety)
    }

    // ---- 1.1.7 D: the warning log (warns.json, on the player only) and Uvin's Right/Wrong from the Pixel ----
    private var warnList: MutableList<Warns.Warn>? = null
    private fun warns(): MutableList<Warns.Warn> = warnList ?: try {
        val a = org.json.JSONArray(java.io.File(filesDir, "warns.json").readText())
        (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { w -> Warns.Warn(w.optLong(0), w.optString(1), w.optLong(2), w.optInt(3)) } }.toMutableList()
    } catch (e: Exception) { mutableListOf<Warns.Warn>() }.also { warnList = it }

    private val warnIo = java.util.concurrent.Executors.newSingleThreadExecutor() // saves in order: an older copy never lands last

    private fun saveWarns() {
        val a = org.json.JSONArray()
        warns().forEach { a.put(org.json.JSONArray().put(it.t).put(it.type).put(it.spot).put(it.mark)) }
        warnIo.execute { try { java.io.File(filesDir, "warns.json.tmp").apply { writeText(a.toString()); renameTo(java.io.File(filesDir, "warns.json")) } } catch (e: Exception) { } }
    }

    /** The newest 30 warnings to the Pixel (LINK.md › Trip review): time, rule and mark, no place. */
    private fun sendWarns(): Boolean {
        val a = org.json.JSONArray()
        warns().takeLast(30).forEach { a.put(org.json.JSONArray().put(it.t).put(it.type).put(it.mark)) }
        return link.send(JSONObject().put("t", "warns").put("w", a))
    }

    /** A Right or Wrong (or 0, cleared) on warning [t]; a spot marked Wrong twice is dropped from Pothole Memory. */
    private fun markWarn(t: Long, m: Int): String? {
        val w = warns().firstOrNull { it.t == t } ?: return null
        w.mark = m; saveWarns()
        val h = potholes(); val i = h.indexOfFirst { it.t == w.spot }
        if (m == Warns.WRONG && i >= 0) {
            val gone = Potholes.cluster(h, i, 2 * Potholes.SAME_M) // as watchPotholes groups one spot
            if (Warns.drop(warns(), gone)) { dropSpots(h.filter { it.t !in gone }); return "Marked wrong. That spot is gone." }
        }
        return when (m) { Warns.WRONG -> "Marked wrong."; Warns.RIGHT -> "Marked right."; else -> "Cleared." }
    }

    // ---- 1.1.7 B (usual_speed): Uvin's usual speed per cell and direction (usual.json, on the player only, never sent or logged) ----
    @Volatile private var usual: MutableMap<String, Usual.Cell>? = null
    private val usualSeen = HashSet<String>() // cells passed this trip
    private val slowGate = AlertGate(90_000L)
    private val fastGate = AlertGate(10 * 60_000L)

    private fun watchUsual(l: Location, v: Float) {
        val u = usual ?: return
        if (!prefs.getBoolean("usual_speed", false) || bearing < 0 || !satFix(l)) return
        val now = SystemClock.elapsedRealtime()
        // A rule Uvin marks Wrong half the time or more gets a higher bar (Warns.raised).
        val slow = Usual.slowAhead(u, l.latitude, l.longitude, bearing.toDouble(), v.toDouble(), if (Warns.raised(warns(), "slow")) 35.0 else 25.0)
        if (slow != null) { if (slowGate.allow("slow", now)) roadWarn("slow", "You usually slow down ahead, to about $slow.", safety = false); return }
        val k = Usual.key(MyRoads.cell(l.latitude, l.longitude), bearing.toDouble())
        if (Usual.faster(u, k, v.toDouble(), if (Warns.raised(warns(), "fast")) 1.4 else 1.25) && fastGate.allow("fast", now))
            roadWarn("fast", "You're faster than usual here.", safety = false)
    }

    /** Pothole Memory without the spots Uvin removed; each is remembered (bump_no, the newest 50) so learn_bumps never makes it a bump again. */
    private fun dropSpots(keep: List<Potholes.Hit>) {
        val gone = potholes().filter { g -> keep.none { it.t == g.t } }
        if (gone.isNotEmpty()) {
            val a = org.json.JSONArray(); (noBumps() + gone.map { it.la to it.lo }).takeLast(50).forEach { a.put(org.json.JSONArray().put(it.first).put(it.second)) }
            prefs.edit().putString("bump_no", a.toString()).apply()
        }
        savePotholes(keep)
    }

    /** The spots Uvin removed: BumpLearn.found never makes a bump within 30 m of one. */
    private fun noBumps(): List<Pair<Double, Double>> = try {
        val a = org.json.JSONArray(prefs.getString("bump_no", "[]"))
        (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { it.optDouble(0) to it.optDouble(1) } }
    } catch (e: Exception) { emptyList() }

    /** 1.1.7 A (learn_bumps), after each trip on a worker: Uvin's bump marks set the jolt cut; new speed bumps join Pothole Memory. */
    private fun learnBumps() {
        if (!prefs.getBoolean("learn_bumps", false) || !clockOk()) return
        val hits = potholes()
        val marks = hits.filter { it.bump || it.kind == "bump" } // his own: a learned bump never teaches the cut
        val no = noBumps()
        val zone = ZoneId.systemDefault()
        fun day(t: Long) = java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalDate().toEpochDay().toInt()
        Thread {
            val jolts = filesDir.listFiles { x -> x.name.startsWith("jolts") }.orEmpty()
                .flatMap { f -> try { f.readLines().mapNotNull(BumpLearn::parse) } catch (e: java.io.IOException) { emptyList() } }
            val cut = BumpLearn.cut(jolts, marks) ?: return@Thread
            val found = BumpLearn.found(jolts, cut, hits, ::day, no)
            Log.i(TAG, String.format(Locale.US, "learn: bump cut %.2f-%.2f g at %.0f km/h or less, %d new", cut.gLo, cut.gHi, cut.kmhMax, found.size))
            if (found.isNotEmpty()) ui.post {
                var h = potholes()
                found.forEach { j -> h = Potholes.add(h, Potholes.Hit(j.t, j.la, j.lo, day(j.t), kind = BumpLearn.JOLT)) }
                savePotholes(h)
            }
        }.start()
    }

    /** "Captain, pothole / bump / rough road / dog here" (1.1 I.1, road_marks): a confirmed spot where the car is now. */
    private fun markSpot(kind: String) {
        if (!prefs.getBoolean("road_marks", true)) { speak("Voice marks are off in System."); return }
        val l = freshPos() ?: run { speak("I don't have a GPS fix yet."); return }
        val t = wallNow()
        val h = Potholes.Hit(t, l.latitude, l.longitude, java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toEpochDay().toInt(), kind = kind)
        savePotholes(Potholes.add(potholes(), h))
        warnedPotholes += t // not warned about the spot just marked, this trip
        speak("Marked.")
    }

    /** "Captain, remove that": the nearest spot within 50 m behind, a pothole's whole cluster, or a flood spot. */
    private fun removeSpot() {
        if (!prefs.getBoolean("road_marks", true)) { speak("Voice marks are off in System."); return }
        val l = freshPos() ?: run { speak("I don't have a GPS fix yet."); return }
        val h = Potholes.remove(potholes(), l.latitude, l.longitude, bearing.toDouble())
        if (h != null) { dropSpots(h); speak("Removed."); return }
        val f = floods().filterNot { (la, lo) -> Geo.metres(l.latitude, l.longitude, la, lo) <= Potholes.RELABEL_M &&
            (bearing < 0 || Geo.diff(Geo.bearing(l.latitude, l.longitude, la, lo), bearing.toDouble()) > 90) }
        if (f.size == floods().size) { speak("I don't have a spot behind us."); return }
        floodCache = f; Logbook.saveFloods(this, f)
        speak("Removed.")
    }

    /** "That's a bump": the nearest point within 50 m behind is a speed bump and never warns again. */
    private fun relabelBump() {
        val l = freshPos() ?: run { speak("I don't have a GPS fix yet."); return }
        val h = Potholes.relabel(potholes(), l.latitude, l.longitude, bearing.toDouble())
        if (h == null) { speak("I don't have a bump near here."); return }
        savePotholes(h)
        speak("Got it, a speed bump. I won't warn you there.")
    }

    /** "Flood here": a spot warned about in heavy rain. */
    private fun markFlood() {
        val l = freshPos() ?: run { speak("I don't have a GPS fix yet."); return }
        val before = floods()
        val after = Monsoon.addSpot(before, l.latitude, l.longitude)
        if (after !== before) { floodCache = after; Logbook.saveFloods(this, after) }
        // Not warned about the spot just marked, or the saved one within 30 m it matched.
        val on = Monsoon.ahead(after, l.latitude, l.longitude, -1.0, emptySet())
        warnedFloods += if (on != null) Monsoon.key(after[on].first, after[on].second) else Monsoon.key(l.latitude, l.longitude)
        speak("Flood spot saved. I'll warn you here in heavy rain.")
    }

    /** The last precipitation rate in mm/h, or 0 when the reading is over 20 min old (offline). */
    private fun rainRate(): Double {
        // Wall time, as wx_at: elapsedRealtime restarts at a reboot and would make an old reading look fresh.
        val age = System.currentTimeMillis() - prefs.getLong("wx_mmh_at", 0L)
        if (age !in 0..20 * 60_000L) return 0.0
        return prefs.getFloat("wx_mmh", 0f).toDouble()
    }

    /** In heavy rain (7.6 mm/h or more): a saved flood spot within 500 m ahead, once a spot a trip. */
    private fun watchFloods(l: Location) {
        if (kmh < MOVING_KMH || !Monsoon.heavy(rainRate())) return
        val spots = floods()
        val i = Monsoon.ahead(spots, l.latitude, l.longitude, bearing.toDouble(), warnedFloods) ?: return
        warnedFloods += Monsoon.key(spots[i].first, spots[i].second)
        roadWarn("flood", "Flooding reported ahead.")
    }

    /** The owner's Telegram chat (0 once unlinked) to the Pixel at each link up and on any change (LINK.md › tg). */
    private var chatSent: Long? = null
    private fun syncChat() {
        val chat = Telegram.chat(this)
        if (chat != chatSent && link.send(JSONObject().put("t", "tg").put("chat", chat))) chatSent = chat
    }

    // ---- Crash Call: the cockpit countdown (LINK.md › 0.9). The Pixel runs the real one and sends the message. ----

    private var crashEnd = 0L // elapsedRealtime the Pixel's countdown ends; 0 = none
    private var crashLeft = -1 // seconds left on screen; 0 = the Pixel is sending (Close only); -1 = none
    private var crashCancelOwed = false // not acked yet (no link, or its cid expired): sent at the next link up
    private var cancelBy = 0L // elapsedRealtime the cancelled countdown would have ended: crash_cancel is owed until then
    private var cancelCid: String? = null // one cid per crash: every retry is the same command, so the Pixel runs it at most once
    private var crashId = 0L // the Pixel's countdown start (ms, its "id"); 0 from an older Pixel. Every crash_cancel carries it.
    private val crashListenNext = Runnable { crashListen() }

    /** Once a second while a countdown or its Close screen is up: the number from the Pixel's end time, never a drifting count. */
    private val crashTick = object : Runnable {
        override fun run() {
            if (crashLeft < 0) return
            val moving = kmh >= MOVING_KMH
            // Driver first (CLAUDE.md 5): never full screen while moving. The spoken line already said what to do.
            crash.visibility = if (moving) View.GONE else View.VISIBLE
            if (crashLeft == 0) { if (moving) cancelCrash(fromPixel = false) else ui.postDelayed(this, 1000); return } // Close: gone once moving
            crashLeft = ((crashEnd - SystemClock.elapsedRealtime() + 999) / 1000).toInt().coerceAtLeast(0)
            crashCount.text = crashLeft.toString()
            if (crashLeft == 0) {
                if (listening) { Ears.stop(); stopListening() }
                crashText.text = "The Pixel is sending the message to your Telegram. Call 1990 if you need help."
                crashCancel.text = "Close"
            }
            ui.postDelayed(this, 1000)
        }
    }

    private fun showCrash(ms: Long, id: Long) {
        if (crashLeft > 0) return
        crashId = id
        crashEnd = SystemClock.elapsedRealtime() + ms.coerceIn(1_000L, 60_000L)
        crashLeft = 60
        crashCancelOwed = false; cancelBy = 0L; cancelCid = null // a cancel of an earlier countdown is no longer owed
        crashText.text = "Your Telegram gets a message from the Pixel at 0."
        crashCancel.text = "Cancel"
        hideAnnounce()
        // Over everything: Google Maps or phone link is usually in front while driving.
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        ui.removeCallbacks(crashTick)
        crashTick.run()
        speak(Sinhala.CRASH, id = CRASH, safety = true) // the English line; Sinhala.of gives the Sinhala one
        ui.removeCallbacks(crashListenNext)
        ui.postDelayed(crashListenNext, 15_000) // the line never got said (no voice yet): listen anyway
        Log.i(TAG, "crash: countdown from the Pixel")
    }

    /**
     * Offline "cancel" until the countdown ends; stopListening re-arms it, so any other listen hands the mic back.
     * Never while the crash line is queued or playing (Vosk would hear its "cancel"), and not while moving.
     */
    private fun crashListen() {
        if (crashLeft <= 0 || listening || !Ears.ready || kmh >= MOVING_KMH ||
            speaking?.id == CRASH || lines.any { it.id == CRASH } ||
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        val ok = Ears.listen(listOf("cancel"), 7000) { text ->
            stopListening()
            if (text == "cancel") cancelCrash(fromPixel = false)
        }
        if (ok) { listening = true; setDot(Dot.LISTENING) }
    }

    /** Tap, voice or the Pixel. While counting, the Pixel must hear of it; after 0, Close only hides the screen. */
    private fun cancelCrash(fromPixel: Boolean) {
        if (crashLeft < 0) return
        val counting = crashLeft > 0
        // Owed until the countdown ends, then for 10 min more: if the alert already went, the Pixel still hears the driver is all right.
        if (counting && !fromPixel) cancelBy = crashEnd + CANCEL_AFTER_MS
        if (counting && !fromPixel && !sendCancel()) {
            // still counting on the Pixel: say so, keep the screen, send at the next link up
            speak("I can't reach the Pixel. Cancel it on the Pixel's screen.", safety = true)
            return
        }
        crashLeft = -1
        crashEnd = 0L
        if (fromPixel) crashCancelOwed = false // Close after 0 keeps an owed cancel going (its 10 min)
        ui.removeCallbacks(crashTick); ui.removeCallbacks(crashListenNext)
        crash.visibility = View.GONE
        lines.removeAll { it.id == CRASH }
        if (speaking?.id == CRASH) tts.stop()
        if (listening) { Ears.stop(); stopListening() }
        if (!counting) return
        speak(if (fromPixel) "Crash call cancelled on the Pixel." else "Cancelled. Glad you're all right.", safety = true) // speaks when muted
        Log.i(TAG, "crash: cancelled ${if (fromPixel) "on the Pixel" else "in the car"}")
    }

    /**
     * crash_cancel, resent until acked: no session, or a cid whose resend window closes unacked (a half-dead socket),
     * leaves it owed, sent again now if the link is up or else at the next link up, until the countdown would have ended.
     * Every retry carries the same cid: one the Pixel already ran (its ack lost) is acked again, never run against a newer
     * countdown the car hasn't seen.
     */
    private fun sendCancel(): Boolean {
        if (SystemClock.elapsedRealtime() >= cancelBy) { crashCancelOwed = false; return false } // the countdown and its 10 min are over
        val cid = cancelCid ?: PixelLink.hex(ByteArray(8).also(java.security.SecureRandom()::nextBytes)).also { cancelCid = it }
        val id = crashId
        val sent = link.command(JSONObject().put("t", "crash_cancel").put("cid", cid).apply { if (id != 0L) put("id", id) }) { // no id from an older Pixel
            // Expired unacked: owed again, unless a newer countdown came meanwhile (its own cancel, never this one).
            ui.post { if (!isDestroyed && crashId == id && SystemClock.elapsedRealtime() < cancelBy) { crashCancelOwed = true; if (link.connected) sendCancel() } }
        }
        crashCancelOwed = !sent
        return sent
    }

    /**
     * This head unit's silent ringer mode mutes media and speech as well (found 2026-12-21: STREAM_MUSIC and STREAM_TTS
     * in the ringer's muted streams), so every line played to nobody and nothing said why. Turning the volume right
     * down also lands in silent mode, so silent can be the driver's own mute: never undone here, only shown (the voice
     * pill and System › Diagnostics) until a volume key brings the sound back.
     */
    private fun soundCheck() {
        val muted = audio.ringerMode != AudioManager.RINGER_MODE_NORMAL
        val was = soundState
        soundState = if (muted) "muted: silent mode (press volume up)" else "on"
        if (muted != was.startsWith("muted")) { Log.i(TAG, "sound: ${if (muted) "silent mode mutes speech on this player" else "on"}"); refreshIdentity() }
    }

    private fun markHazard() {
        val l = lastLoc?.takeIf { satFix(it) } ?: run { speak("I don't have a GPS fix yet."); return }
        Logbook.markHazard(this, l.latitude, l.longitude)
        Live.force = true
        warnedHazards.add(Logbook.hazardNear(this, l.latitude, l.longitude, 1f)) // no warning for the spot just marked
        speak("Hazard marked. I'll warn you here next time.")
    }

    /** A message in an HQ topic from Uvin. Replies go back to the same topic. */
    private fun onTopic(topic: String, m: JSONObject) {
        // A location in HQ: the owner's live location feeds speed like the private chat; a pin there is not a note.
        m.optJSONObject("location")?.let { loc -> if (loc.has("live_period") && !m.has("forward_origin") && !m.has("forward_date")) onPhoneFix(loc, m.optLong("edit_date", m.optLong("date"))); return }
        val t = m.optString("text").trim()
        msgCount++
        val cmd = t.substringBefore(' ').substringBefore('@').lowercase(Locale.ROOT)
        val args = t.substringAfter(' ', "")
        val to = topic.ifEmpty { null }
        when {
            cmd == "/start" || cmd == "/help" -> Telegram.send(this, "${callSign(this)} here." + when (topic) {
                "Fuel & Costs" -> " /fuel 5000 logs a fill (add litres: /fuel 5000 16.4)."
                "Service & Reminders" -> " /remind oil 5000km or /remind licence 2027-03-15, then /done oil."
                "Voice Notes" -> " Type a note and I'll read it out at the next start."
                "System" -> " /version, /status, /wipe."
                else -> ""
            } + " Anywhere: /status, /where, /version.", to)
            cmd == "/status" -> Telegram.send(this, statusText(), to)
            cmd == "/where" -> Telegram.send(this, lastLoc?.let { "${motionWords()}. ${mapLink(it)}" } ?: "No GPS fix yet.", to)
            cmd == "/fuel" -> Telegram.send(this, Logbook.fuel(this, args), to)
            cmd == "/remind" -> Telegram.send(this, Logbook.remind(this, args), to)
            cmd == "/done" -> Telegram.send(this, Logbook.done(this, args), to)
            cmd == "/version" -> Telegram.send(this, "${callSign(this)} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}).", to)
            cmd == "/wipe" && topic == "System" -> wipe(args.trim())
            topic == "Voice Notes" && t.isNotEmpty() && !t.startsWith("/") -> {
                Logbook.addNote(this, t)
                Telegram.send(this, "Saved. I'll read it out at the next start.", to)
            }
        }
    }

    /**
     * Remote erase, two steps: /wipe shows a one-time code on the car screen only (never spoken, never sent);
     * /wipe <code> within 2 minutes erases. A wrong code cancels it.
     */
    private fun wipe(arg: String) {
        if (arg.isEmpty()) {
            wipeCode = String.format(Locale.US, "%06d", java.security.SecureRandom().nextInt(1_000_000))
            wipeUntil = SystemClock.elapsedRealtime() + 120_000
            val shown = "Remote erase requested. Code: $wipeCode. Ignore this if it wasn't you."
            caption.text = shown
            bubble.say(shown)
            if (BuildConfig.DEBUG) Log.d(TAG, "wipe code $wipeCode")
            Telegram.send(this, "To erase ${callSign(this)}, reply /wipe <code> with the 6-digit code on the car screen within 2 minutes.", "System")
            return
        }
        val ok = wipeCode != null && arg == wipeCode && SystemClock.elapsedRealtime() < wipeUntil
        wipeCode = null
        if (!ok) { Telegram.send(this, "That code didn't match or has expired. Send /wipe to start again.", "System"); return }
        caption.text = "Erasing Aqua One."
        val token = Telegram.token(this)
        val group = Hq.group(this)
        val thread = Hq.thread(this, "System")
        Thread {
            if (token != null && thread != null) Hq.post(token, group, thread, "Erasing ${callSign(this)} now. It will start as a fresh install.")
            runOnUiThread { getSystemService(android.app.ActivityManager::class.java).clearApplicationUserData() }
        }.start()
    }

    /**
     * /start <action>_<nonce>[_<base64url text>] in the private chat, sent by the Mini App opened from the HQ card
     * (openTelegramLink). The nonce must be one the car put on its card in the last 30 minutes.
     */
    private fun startAction(p: String) {
        val parts = p.split('_', limit = 3)
        val a = parts[0]
        if (Regex("[0-9]{6}").matches(p)) { Telegram.send(this, "${callSign(this)} is already linked to this chat."); return } // the pairing code again
        if (!liveNonce(parts.getOrNull(1))) {
            Telegram.send(this, "That button has expired. Open Aqua One from the card in Launcher again.")
            return
        }
        val raw = parts.getOrNull(2).orEmpty()
        val q = if (raw.isEmpty()) "" else try {
            String(Base64.decode(raw, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP), Charsets.UTF_8)
        } catch (e: IllegalArgumentException) { "" }
        when (a) {
            "where" -> Telegram.send(this, lastLoc?.let { "${if (kmh >= MOVING_KMH) "Driving" else "Parked"}. ${mapLink(it)}" } ?: "No GPS fix yet.")
            "spin", "status" -> fromApp(JSONObject().put("a", a).toString())
            "brief" -> askConfirm(JSONObject().put("a", a)) // the card nonce is reusable for 30 min: no talking without Uvin's tap
            // Anyone in HQ can see the card's link, so anything that changes the car waits for Uvin's own tap in the private chat.
            "home", "go", "say", "sp", "fuel", "done", "lim" -> askConfirm(JSONObject().put("a", a).apply { if (a != "home") put("q", q) })
            else -> Telegram.send(this, "That action isn't supported.")
        }
    }

    private var confirmId: String? = null
    private var confirmAction: JSONObject? = null
    private var confirmUntil = 0L

    private fun askConfirm(action: JSONObject, from: String = "From the HQ card.") {
        val q = clean(action.optString("q"))
        val what = when (action.optString("a")) {
            "home" -> "Start the route home?"
            "go" -> if (q.isEmpty()) { Telegram.send(this, "Type a place to go to."); return } else "Send the car to: ${q.removePrefix("@")}?"
            "sp" -> {
                val (at, name) = placeFrom(q) ?: run { Telegram.send(this, "Send a position and a name."); return }
                val replaces = if (name == "home") " This replaces Home." else if (places().has(name)) " This replaces the saved $name." else ""
                "Save \"$name\" at $at on the car?$replaces"
            }
            "fuel" -> "Log a fuel fill: $q?"
            "done" -> "Mark the $q reminder done?"
            "lim" -> "Set the speed limit to $q?"
            "brief" -> "Read the briefing out loud in the car?"
            else -> if (q.isEmpty()) { Telegram.send(this, "Type something to say."); return } else "Say in the car: \"$q\"?"
        }
        val abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        val r = java.security.SecureRandom()
        val id = String(CharArray(10) { abc[r.nextInt(abc.length)] })
        confirmId = id
        confirmAction = action
        confirmUntil = SystemClock.elapsedRealtime() + 120_000
        val kb = JSONObject().put("inline_keyboard", org.json.JSONArray().put(org.json.JSONArray()
            .put(JSONObject().put("text", "Confirm").put("callback_data", "ok_$id"))
            .put(JSONObject().put("text", "Cancel").put("callback_data", "no_$id")))).toString()
        Telegram.send(this, "$what\n$from Tap Confirm within 2 minutes.", markup = kb)
    }

    /** Confirm/Cancel from the private chat. One use: any answer, right or wrong, clears the pending action. */
    private fun onConfirm(data: String) {
        val id = confirmId
        val action = confirmAction
        val live = id != null && SystemClock.elapsedRealtime() < confirmUntil
        confirmId = null
        confirmAction = null
        when {
            live && data == "ok_$id" && action != null -> fromApp(action.toString(), confirmed = true)
            live && data == "no_$id" -> Telegram.send(this, "Cancelled.")
            else -> Telegram.send(this, "That confirmation has expired.")
        }
    }

    /** Uncaught crashes are kept (synchronously, the process is dying) and reported to System at the next start. */
    private fun recordCrashes() {
        if (crashHook) return
        crashHook = true
        val store = prefs(applicationContext)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e ->
            store.edit().putString("last_crash", "${e.javaClass.simpleName}: ${e.message?.take(160)} at ${e.stackTrace.firstOrNull()}").commit()
            previous?.uncaughtException(th, e)
        }
    }

    private fun reportVersionAndCrash() {
        val was = prefs.getString("last_version", null)
        if (was != BuildConfig.VERSION_NAME) {
            Telegram.send(this, "${callSign(this)} ${BuildConfig.VERSION_NAME} installed" + (was?.let { ", was $it." } ?: "."), "System")
            prefs.edit().putString("last_version", BuildConfig.VERSION_NAME).apply()
        }
        prefs.getString("last_crash", null)?.let {
            Telegram.send(this, "Recovered after a crash: $it", "System", keep = true)
            prefs.edit().remove("last_crash").apply()
        }
    }

    // ---- Car power ---------------------------------------------------------------------------

    private val power = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (current?.get() !== this@MainActivity) return // only the live cockpit acts on ACC
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> carOff()
                Intent.ACTION_SCREEN_ON -> carOn()
            }
        }
    }

    /**
     * ACC off (the Aqua only sleeps the player). The bye goes first, then the parked spot, trip end, Telegram flush and
     * the parked Live snapshot, under a partial wake lock of at most 10 s released in finally. The next start logs how it went.
     */
    private fun carOff() {
        val t0 = SystemClock.elapsedRealtime()
        closeStart()
        offAt = t0 // time off is measured on elapsedRealtime, never the wall clock
        unlockWifi()
        saveToday()
        val wasLive = prefs.getLong("hq_live", 0L) != 0L
        pausedTrip = prefs.getString("trip", null) // back at once if ACC returns within 2 min (same flight)
        endTrip()
        cinemaGuard.flightEnded() // car off: nothing left to guard
        // The live location's stop leaves its own final pin in Parked; otherwise post the spot once.
        val fresh = lastLoc?.takeIf { it.provider != "parked" } // the restored spot from the last stop is not news: no fix this drive, no new spot
        if (!wasLive) fresh?.let { Telegram.send(this, "Parked. ${mapLink(it)}", "Parked") }
        fresh?.let { prefs.edit().putString("parked", "${it.latitude},${it.longitude}").putLong("parked_at", wallNow()).apply() }
        // The trip is over and the spot saved: one last snap (pt, la, lo) so the Pixel's Walk to car has this stop, not the
        // one before the drive (no parked snap goes during a trip), then the bye.
        link.send(JSONObject().put("t", "snap").put("snap", snapJson()))
        link.bye()
        updateHq()
        // The iPhone keeps its GPS on until the share ends: say so, to save its battery.
        if (System.currentTimeMillis() - phoneSeenAt < 10 * 60_000L) Telegram.send(this, "Car off. Tap Stop Sharing on your live location to save your iPhone's battery.")
        phoneAt = 0L // no more long polls: the next round is a short one
        kmh = 0f; stage.moving = false; gauge.setSpeed(0f); gaugeBig.setSpeed(0f) // car off is a real stop: no held speed into the next start
        val parked = snapJson().toString()
        val send = online && clockOk()
        val app = applicationContext
        val wl = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AquaOne:stop")
            .apply { setReferenceCounted(false); acquire(10_000) } // 10 s at most, even if the network hangs
        Thread {
            try {
                // commit() writes the whole prefs file, so the parked spot, trip end, today's totals and the outbox
                // applied just above are on disk before any network work, and stop_ms -1 marks a stop in progress.
                prefs.edit().putLong("stop_ms", -1L).commit()
                val live = if (send) Thread { Live.sendNow(app, parked) }.apply { start() } else null // the Mini App knows before the player sleeps
                Telegram.flushNow(app)
                live?.join(9_000)
                if (Telegram.queued(app) == 0 && live?.isAlive != true) prefs.edit().putLong("stop_ms", SystemClock.elapsedRealtime() - t0).commit()
            } finally { wl.release() }
        }.start()
        pollTelegram()
        Ears.stop()
        if (listening) stopListening() // a listen cut by ACC off must not block the mic at the next start
        lines.clear(); speaking = null; hideAnnounce()
        tts.stop()
    }

    /**
     * ACC on. The cockpit is drawn from what it already knows at once; the link drops its dead socket and reconnects now.
     * Off under 2 min (a fuel stop, a stall) continues the same flight: no logo, no greeting, no new trip, no "is on".
     */
    private fun carOn() {
        val now = SystemClock.elapsedRealtime()
        val off = if (offAt > 0) now - offAt else -1L // -1: no ACC off seen in this process
        offAt = 0L
        link.resume()
        lockWifi() // also with Maps or CarPlay in front (a same-flight wake never brings the cockpit back); screen off: onResume takes it
        val same = off in 0 until FLAP_MS
        openStart(now, "wake, off " + (if (off < 0) "unknown" else secs(off)) + if (same) ", same flight" else "")
        if (same) {
            pausedTrip?.takeIf { !Logbook.tripRunning(this) }?.let { prefs.edit().putString("trip", it).apply(); startNote += ", trip resumed" }
            pausedTrip = null
            return
        }
        pausedTrip = null
        clearFlight(); moveStartAt = 0L // a real stop ends the flight
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        runStartup()
    }

    // ---- Start log (0.8.3): ms from key-on to each system, on elapsedRealtime only ----------------

    /** Key-on: a wake or a cold boot ([t0] = process start). What is already up counts from when it is checked, a moment after t0; the cockpit draws from cache. */
    private fun openStart(t0: Long, note: String) {
        closeStart()
        startT0 = t0; startMarks.clear()
        selfTestDue = true // Part 6: once after every car start, 30 s after the next link up (carOn's resume drops the old one), parked
        val stop = prefs.getLong("stop_ms", -2L)
        startNote = note + when { stop == -1L -> ", last stop: didn't finish"; stop >= 0 -> ", last stop: sent in ${secs(stop)}"; else -> "" }
        if (stop != -2L) prefs.edit().remove("stop_ms").apply()
        if (ttsReady) startMark("tts")
        if (Ears.ready) startMark("voice")
        val cm = getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION") // one look at key-on; the callbacks carry it from here
        if (cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }) startMark("wifi")
        if (cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) startMark("online")
        // From cache: the parked spot (a cold boot has no position yet), weather, today's totals, 0 km/h.
        if (lastLoc == null) prefs.getString("parked", null)?.split(',')?.takeIf { it.size == 2 }?.let { p ->
            val la = p[0].toDoubleOrNull(); val lo = p[1].toDoubleOrNull()
            if (la != null && lo != null) lastLoc = Location("parked").apply { latitude = la; longitude = lo } // never a satellite fix: no distance or speed from it
        }
        updateStatus() // restores the weather too (coldstart.md 5)
        if (!speedKnown) { speed.text = "0"; speedBig.text = "0"; zeroUntil = t0 + 10_000 }
        watchDraw()
        ui.removeCallbacks(startWatch); ui.post(startWatch)
    }

    /** One system came up: kept once per start. Main thread. */
    private fun startMark(what: String, at: Long = SystemClock.elapsedRealtime()) {
        if (startT0 != 0L && what !in startMarks) startMarks[what] = (at - startT0).coerceAtLeast(0L)
    }

    /** "Cockpit drawn": the next frame after key-on. */
    private fun watchDraw() {
        root.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean { root.viewTreeObserver.removeOnPreDrawListener(this); startMark("cockpit"); return true }
        })
        root.invalidate()
    }

    /** Four times a second during a start: the gateway, Telegram and the iPhone; the record closes after 90 s. */
    private val startWatch = object : Runnable {
        override fun run() {
            if (startT0 == 0L) return
            link.gatewayAt.takeIf { it >= startT0 }?.let { startMark("gateway", it) }
            Telegram.flushedAt.takeIf { it >= startT0 }?.let { startMark("telegram", it) }
            if ("phone" !in startMarks && phoneUp) startMark("phone") // the probe's last read (1 s): no binder call here
            if (SystemClock.elapsedRealtime() - startT0 >= START_WINDOW) closeStart() else ui.postDelayed(this, 250)
        }
    }

    /** Writes the start to filesDir/starts.log (the last 20, System › Diagnostics) and its one line to HQ › System. */
    private fun closeStart() {
        if (startT0 == 0L) return
        startT0 = 0L
        ui.removeCallbacks(startWatch)
        val entry = SimpleDateFormat("MM-dd HH:mm:ss", Locale.UK).format(Date()) + "  " + startEntry(startNote, startMarks)
        Log.i(TAG, "start $entry") // times and states only
        Telegram.send(this, startLine(startMarks), "System")
        val f = java.io.File(filesDir, "starts.log")
        Thread { synchronized(STARTS) { f.writeText(((if (f.exists()) f.readLines() else emptyList()) + entry).takeLast(20).joinToString("\n", postfix = "\n")) } }.start()
    }

    private val gnss = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(st: GnssStatus) {
            gnssSeenAt = SystemClock.elapsedRealtime() // the driver is alive, even with 0 satellites
            satsInView = st.satelliteCount
            satsUsed = (0 until st.satelliteCount).count { st.usedInFix(it) }
            // Signal strength: the average of the 4 strongest satellites (dB-Hz). Open sky is 30+; ~20 means a weak antenna.
            cn0 = (0 until st.satelliteCount).map { st.getCn0DbHz(it) }.sortedDescending().take(4).takeIf { it.isNotEmpty() }?.average()?.toFloat() ?: 0f
            MainActivity.gpsSignal = "used $satsUsed of $satsInView, top-4 ${cn0.toInt()} dB-Hz"
        }
        override fun onStopped() { satsInView = 0; satsUsed = 0 }
    }

    @Volatile private var speedKnown = false // Captain Live reads it on the link's reader thread
    private var gnssSeenAt = 0L
    private var nmeaAt = 0L
    private var carSpeedAt = -60_000L
    /** CAN box or Bluetooth OBD-II: the car's own speed, ahead of GPS while it keeps coming (2 s). */
    private val carSpeed = CarSpeed(this) { kmh, src ->
        seen(src, kmh)
        // The vehicle service reports 0 with no CAN box fitted (2026-12-02): a source counts only once it has shown movement.
        val run = if (kmh > 0f) (carMoving[src] ?: 0) + 1 else 0
        carMoving[src] = run
        if (run >= 5) carLive += src // five moving readings in a row, never one stray value
        if (src !in carLive) return@CarSpeed
        val now = SystemClock.elapsedRealtime()
        if (src == "headunit" && now - pixelAt < 3000) return@CarSpeed // the head unit's own GPS ranks below a fresh Pixel fix
        sourceAt[src] = now
        // A fixed order, so two sources never alternate: CAN, then OBD, then the head unit's own GPS speed.
        if (CAR_ORDER.take(CAR_ORDER.indexOf(src).coerceAtLeast(0)).any { now - (sourceAt[it] ?: -60_000L) < 2000 }) return@CarSpeed
        carSpeedAt = now
        if (speedSource != src) { speedSource = src; Logbook.gpsLog(this, "speed from $src") }
        onSpeed(kmh)
    }
    private var speedSource = "GPS"
    private val carLive = mutableSetOf<String>()
    private val carMoving = mutableMapOf<String, Int>()
    private val sourceAt = mutableMapOf<String, Long>()
    private var naviShownAt = 0L
    private val naviSpeed = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val v = i.getIntExtra(NAVI_SPEED_EXTRA, -1)
            if (v !in 0..250) return
            seen("navi", v.toFloat())
            val now = SystemClock.elapsedRealtime()
            // Display only: any app can send this broadcast, so it never sets kmh, moving, keyboard locks, chimes or trips.
            if (!speedKnown && now - fixAt > 3000 && now - nmeaAt > 3000 && now - carSpeedAt > 3000) {
                naviShownAt = now
                speed.text = v.toString()
                speedBig.text = speed.text
                gauge.setSpeed(v.toFloat())
                gaugeBig.setSpeed(v.toFloat())
                bubble.setSpeed(v.toFloat())
            }
        }
    }
    private var cn0 = 0f
    private var gpsFirstAt = 0L
    private var assistAt = 0L
    private var askWhenReady = false
    private var notesRead = 0
    private var trafficSaidAt = -300_000L
    private var routeTo: String? = null
    private var routeAt = -300_000L
    private var routeBusy = false
    private var routeDelaySaid = -1
    private var trafficMin = -1 // Google's traffic delay on the current route, minutes; -1 unknown
    private var trafficAt = 0L
    private var routeSetAt = 0L
    private var routeMaps = false
    private val saidIncidents = mutableSetOf<String>() // each incident is said once
    private var keyDialog: AlertDialog? = null
    private var speedAt = 0L
    private var satsInView = 0
    private var satsUsed = 0
    private var level = 0 // 0 under the limit, 1 amber, 2 red
    private var chimedAt = -60_000L
    private var harshAt = 0L
    private var stintFrom = 0L
    private var breakSaid = false
    private var rainSaidAt = -3_600_000L
    private var startedAt = 0L
    private var zeroUntil = 0L // the wake's cached 0 km/h holds until a reading or this elapsedRealtime
    private val wifiWatch = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) { // Wi-Fi (re)joined: try the Pixel now, not at the next nap
            Log.i(TAG, "wifi up"); startMark("wifi")
            if (!link.connected) wifiBackAt = SystemClock.elapsedRealtime() // linkUp logs how long the reconnect took
            carPlayWifi = false
            if (link.connected && link.net != n) link.kick() // a socket from before this Wi-Fi is on a dead route: drop it now, not after 30 s of silence
            link.wake()
        }
        override fun onLinkPropertiesChanged(n: Network, lp: LinkProperties) { link.wake() }
        // Part 1: wireless CarPlay turns the only Wi-Fi radio into its hotspot (HARDWARE.md › Why wireless CarPlay means no
        // internet). The Wi-Fi going while the car is on and another app is in front, with a phone-link app on the player,
        // is read as CarPlay taking it [UNVERIFIED: CarPlay that starts by itself when the iPhone connects].
        override fun onLost(n: Network) {
            if (offAt != 0L || ownScreens > 0 || phoneLink == null || !getSystemService(PowerManager::class.java).isInteractive) return
            carPlayWifi = true
            Log.i(TAG, "wifi lost with another app in front: CarPlay has the Wi-Fi (opened by Aqua One: ${if (phoneLinkAt > 0) "yes" else "no"})")
        }
    }
    private val netWatch = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) { if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) startMark("online") }
    }
    private var gpsWarned = false
    private var online = true

    private fun signature() {
        """
          ___    _    __  __ _   _ __     _____ _   _
         |_ _|  / \  |  \/  | | | |\ \   / /_ _| \ | |
          | |  / _ \ | |\/| | | | | \ \ / / | ||  \| |
          | | / ___ \| |  | | |_| |  \ V /  | || |\  |
         |___/_/   \_\_|  |_|\___/    \_/  |___|_| \_|
         Aqua One ${BuildConfig.VERSION_NAME} · Designed and built by IAMUVIN · iamuvin.com
        """.trimIndent().lines().forEach { Log.i("IAMUVIN", it) }
    }

    companion object {
        /** The day map style: POI and transit off. res/raw/map_night.json is its dark twin. */
        private const val DAY_STYLE = """[{"featureType":"poi","stylers":[{"visibility":"off"}]},{"featureType":"transit","stylers":[{"visibility":"off"}]}]"""

        const val TAG = "AquaOne"
        const val MAPS = "com.google.android.apps.maps"
        /** End trip's answer when Google Maps' navigation had no Exit action to end it (endNav). */
        const val MAPS_ON = "Trip cleared. Google Maps is still navigating: end it in Maps."
        const val YOUTUBE = "com.google.android.youtube"
        const val MOVING_KMH = 5f
        const val GOOGLE_TTS = "com.google.android.tts"
        // The player's own apps (pm list packages, 2026-12-01).
        // Phone is the Bluetooth phone with the iPhone's contacts (com.imotor.dialer is only the in-call screen);
        // Music is Bluetooth music first, because the iPhone is the music source.
        private val PHONE_APPS = listOf("com.imotor.contacts")
        private val RADIO_APPS = listOf("com.imotor.fmam")
        private const val BT_SINK = "com.android.bluetooth" // the head unit's A2DP sink media session (the phone's music)
        private val MUSIC_APPS = listOf("com.imotor.btmusic", "com.imotor.music")
        /** The player's wireless CarPlay screen (com.imotor.phoneconnect, which also holds AirPlay and Android Auto). */
        private val CARPLAY = ComponentName("com.imotor.phoneconnect", "com.imotor.phoneconnect.Carplay")
        /** The player's headlight (ILL) signal, found in the in-car diagnostics run: 1 on, 0 off. */
        const val LIGHTS_KEY = "carletter_night_mode"
        private const val MINI_APP = "https://uvindev.github.io/aqua-one/app/?v=" + BuildConfig.VERSION_NAME + "#s=" // version: Telegram reloads the page after an update
        private const val ASK = "ask"
        private const val FLIGHT = "flight" // the captain's flight announcement (boarding pass)
        private const val CABIN = "cabin" // turbulence, cruising altitude, arrival
        private const val BELL_LEAD_MS = 700L // the voice starts as the bell fades
        private const val CRASH = "crash" // the Crash Call countdown line: listening for "cancel" starts after it
        private const val CANCEL_AFTER_MS = 10 * 60_000L // a car cancel is still delivered this long after the countdown's end
        private const val WELCOME = "welcome" // a guest welcome: bell, and the announcement card when parked
        private const val MSG = "msg" // message lines: sender names and message text, never logged
        private val PRIVATE = setOf(WELCOME, MSG)
        private val SI_LK: Locale = Locale.forLanguageTag("si-LK")
        private val DIGITS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")

        /** An airport-style code from a place name: first letter, then the next two consonants (Dehiwala → DHW). */
        fun code(name: String): String {
            val l = name.uppercase(Locale.UK).filter { it in 'A'..'Z' }
            if (l.isEmpty()) return "—"
            val rest = l.drop(1).filterIndexed { i, ch -> i == 0 || ch != l[i] } // a doubled letter counts once (Office → OFC)
            return (l.first() + (rest.filter { it !in "AEIOU" } + rest.filter { it in "AEIOU" }).take(2)).take(3)
        }
        private const val GREET = "greet"
        private val CAR_ORDER = listOf("CAN", "OBD", "headunit")
        private const val P_INFO = SpeechRules.INFO
        private const val P_GREET = SpeechRules.GREET
        private const val P_SAFETY = SpeechRules.SAFETY
        private const val P_TURN = SpeechRules.TURN
        /** elapsedRealtime until which a start-up greeting is still owed, so a replacement cockpit can say it. */
        private var greetBy = 0L
        /** The duck watch's last verdict and its time (System › Diagnostics and the self-test). */
        @Volatile var musicDuck = "not seen yet (no music while Captain spoke)"
        /** The jank meter's last minute (System › Diagnostics). */
        @Volatile var jankLine = "measuring (a minute)"
        private val COORDS = Regex("^-?\\d+(\\.\\d+)?,-?\\d+(\\.\\d+)?$") // "lat,lng", as places are stored
        private const val NO_MATCH = Intents.NO_MATCH
        // Intents Gemini is never sent nor may pick: "yes" (a message reply goes only after the driver's own yes, LINK.md ›
        // Message privacy), save_home ("I'm home now" must not move Home), reply (its arg would be text Gemini wrote) and
        // welcome (a guest's name only from the Pixel's typed box, lessons.md 2026-12-22).

        private const val BELL_RATE = 22050
        /** The bell's samples (bell()), computed once: the same 1.4 s every time, so no 30,870-sample synthesis per bell. */
        private val BELL_PCM: ShortArray by lazy {
            val n = BELL_RATE * 14 / 10 // 1.4 s of ring
            val parts = arrayOf(floatArrayOf(932f, 1f, 1.1f), floatArrayOf(1864f, 0.32f, 0.55f), floatArrayOf(2806f, 0.14f, 0.32f), floatArrayOf(3915f, 0.06f, 0.18f))
            val pcm = ShortArray(n)
            for (i in 0 until n) {
                val t = i.toDouble() / BELL_RATE
                val attack = minOf(1.0, t / 0.004) // 4 ms strike, no click
                var v = 0.0
                for ((f, a, d) in parts) v += a * Math.exp(-t / d) * Math.sin(2 * Math.PI * f * t)
                pcm[i] = (v * attack * 0.22 * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
            }
            pcm
        }
        private const val WEATHER_EVERY = 30 * 60_000L
        private const val WEATHER_DRIVING = 10 * 60_000L // Monsoon Mode reads the rain every 10 min while driving
        private const val FASTER = "faster route"
        /** Uvin's limit chips (car, voice and Mini App). */
        val LIMITS = listOf(50, 70, 120, 150)
        private const val FUSED = "fused" // LocationManager.FUSED_PROVIDER is public from API 31; the provider exists on 30
        private const val IPHONE = "iphone" // the iPhone's GPS via Telegram live location
        private const val PIXEL = "pixel" // the Pixel 8a's GPS via Aqua One Link (docs/LINK.md)

        /**
         * m/s from the iPhone's points: Telegram stamps them in whole seconds, so the span is the newest point back to the
         * most recent one at least 8 s older (±1 s is then under 12%), else at least 3 s, never over 30 s. Null: too few.
         */
        fun phoneSpeed(pts: List<Triple<Long, Double, Double>>): Float? {
            val b = pts.lastOrNull() ?: return null
            val a = pts.lastOrNull { b.first - it.first in 8..30 } ?: pts.lastOrNull { b.first - it.first in 3..30 } ?: return null
            return (metres(a.second, a.third, b.second, b.third) / (b.first - a.first)).toFloat()
        }

        /** Great-circle distance in metres (haversine); plain maths so the unit tests run off the device. */
        fun metres(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
            val r = Math.toRadians(1.0)
            val h = Math.pow(Math.sin((la2 - la1) * r / 2), 2.0) + Math.cos(la1 * r) * Math.cos(la2 * r) * Math.pow(Math.sin((lo2 - lo1) * r / 2), 2.0)
            return 2 * 6_371_000.0 * Math.asin(Math.sqrt(h))
        }
        @Volatile var speedSources = listOf<String>()
        /** Readings seen per source since start, with the last value: "gps 812 (54 km/h) · nmea 0 · headunit 790 (54 km/h)". */
        @Volatile var speedSeen = "none yet"
        private const val NAVI_SPEED = "AUTONAVI_STANDARD_EDIT_SPEED_IMOTOR"
        private const val NAVI_SPEED_EXTRA = "AUTONAVI_STANDARD_SPEED_IMOTOR"
        /** Satellites used and the top-4 signal strength, for Diagnostics and gps.log. */
        @Volatile var gpsSignal = "no GNSS status yet"
        /** The player's internet route for Diagnostics: Wi-Fi, Bluetooth, mobile, Ethernet, other or none. */
        @Volatile var netRoute = "unknown"
        /** Part 1: the Wi-Fi locks the platform accepted and whether they're held now ("low latency + high perf, held"), for Diagnostics and the self-test. */
        @Volatile var wifiLock = "not taken"
        /** Part 1: System › Diagnostics › Connections, rebuilt by the cockpit every second. Names shown on screen only, never logged. */
        @Volatile var connections = "not started"
        /** Vision Live and Road View, for System › Diagnostics (rebuilt every second by the cockpit). */
        @Volatile var visionLine = "not started"
        @Volatile var roadState = "off"
        /** Part 6: the last self-test's lines (pass, FAIL, info), for System › Diagnostics. */
        @Volatile var selfTestLines = listOf<String>()

        /**
         * Speed colour level: 0 under the limit, 1 amber (limit+1 to limit+9), 2 red (limit+10 and up). Rising is
         * immediate; falling waits until the speed is 3 km/h under the threshold, so the colour doesn't flicker.
         */
        /** Speed over ground in km/h from a valid ($xxRMC, status A) NMEA sentence, else null. */
        fun rmcKmh(msg: String): Float? {
            val f = msg.trim().substringBefore('*').split(',')
            if (f.size < 8 || !f[0].endsWith("RMC") || f[2] != "A") return null
            return f[7].toFloatOrNull()?.let { it * 1.852f }
        }

        /** Mini App text: no control, format, line/paragraph separator, private-use or lone surrogate code points; ≤ 200 chars. */
        fun clean(s: String): String {
            val b = StringBuilder()
            s.codePoints().forEach { cp -> // whole code points: tag characters arrive as surrogate pairs
                val t = Character.getType(cp)
                if (!Character.isISOControl(cp) && t != Character.FORMAT.toInt() && t != Character.LINE_SEPARATOR.toInt() &&
                    t != Character.PARAGRAPH_SEPARATOR.toInt() && t != Character.SURROGATE.toInt() && t != Character.PRIVATE_USE.toInt()) b.appendCodePoint(cp)
            }
            val t = b.toString().trim()
            return if (t.codePointCount(0, t.length) <= 200) t else t.substring(0, t.offsetByCodePoints(0, 200)) // never half a character
        }

        /** "lat,lng,Name" from the Mini App's or the Pixel's save-place action → (coordinates, the name exactly as it will be saved). */
        fun placeFrom(q: String): Pair<String, String>? {
            val parts = q.split(',', limit = 3)
            val at = exactPlace(parts.take(2).joinToString(",") + " x")?.first ?: return null
            val name = placeName(parts.getOrNull(2).orEmpty())
            return if (name.isEmpty()) null else at to name
        }

        /** "6.92710,79.86120 Gym" → ("6.9271,79.8612", "Gym"), only for real coordinates. */
        fun exactPlace(s: String): Pair<String, String>? {
            val m = Regex("^\\s*(-?\\d{1,2}\\.\\d+)\\s*,\\s*(-?\\d{1,3}\\.\\d+)\\s*(.*)$").find(s) ?: return null
            val la = m.groupValues[1].toDouble()
            val lo = m.groupValues[2].toDouble()
            if (la !in -90.0..90.0 || lo !in -180.0..180.0) return null
            return "$la,$lo" to m.groupValues[3].trim().ifEmpty { "the pinned place" }.take(40)
        }

        /** Why the place [name] (as stored, placeName) can't be removed, or null when it can. Home stays: a new Home moves it. */
        fun keepWhy(name: String, saved: Set<String>): String? = when {
            name.isEmpty() -> "Send the name of a saved place."
            name == "home" -> "Home can't be removed. Save a new Home to move it."
            name !in saved -> "\"$name\" isn't a saved place on the car."
            else -> null
        }

        /** A saved place's name as stored: the characters the Mini App accepts (letters, digits, combining marks, spaces). */
        fun placeName(raw: String): String {
            val b = StringBuilder()
            raw.lowercase(Locale.UK).codePoints().forEach { cp -> // whole code points, the Mini App's \p{L}\p{M}\p{N} and spaces
                val t = Character.getType(cp).toByte()
                if (cp == ' '.code || Character.isLetter(cp) || t in NAME_TYPES) b.appendCodePoint(cp)
            }
            val s = b.toString().trim().replace(Regex(" +"), " ")
            return if (s.codePointCount(0, s.length) <= 24) s else s.substring(0, s.offsetByCodePoints(0, 24))
        }
        private val NAME_TYPES = setOf(Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK,
            Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER)

        fun speedLevel(current: Int, kmh: Int, limit: Int): Int {
            fun raw(v: Int) = when { v >= limit + 10 -> 2; v >= limit + 1 -> 1; else -> 0 }
            val now = raw(kmh)
            return if (now >= current) now else minOf(current, raw(kmh + 3))
        }
        private val COMPASS = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        private val PHONE_LINK = listOf("zlink", "carbit", "phone link", "phonelink", "tlink", "autokit", "carplay")

        /** The co-pilot voice as System › Diagnostics shows it: starting, ready (engine, language) or the last error. */
        @Volatile var voiceState = "not started"
        /** Current GPS speed, shared with System for the no-keyboard-while-moving rule. */
        @Volatile var kmh = 0f
        @Volatile var soundState = "unknown" // System › Diagnostics: the player's ringer mode mutes speech here
        /** Aqua One's own screens (cockpit, System, Apps) currently started; the pill stays hidden over them. */
        @Volatile var ownScreens = 0
        private var crashHook = false
        private var started = false
        // Car on and off (0.8.3), process-wide so a replacement cockpit keeps them. Main thread only.
        private const val FLAP_MS = 120_000L // ACC back within 2 min: the same flight
        private const val START_WINDOW = 90_000L
        private var offAt = 0L // elapsedRealtime at the last SCREEN_OFF
        private var pausedTrip: String? = null // the trip as it was at ACC off
        private var startT0 = 0L // 0: no start being recorded
        private val startMarks = LinkedHashMap<String, Long>()
        private var startNote = ""
        private val STARTS = Any() // guards starts.log

        /** The wall clock, with a GNSS time standing in while the clock is before the build (cold boot, RTC lost). */
        @Volatile var clockFix = 0L
        fun wallNow() = System.currentTimeMillis() + clockFix
        fun clockOk() = wallNow() >= BuildConfig.BUILD_TIME

        private fun secs(ms: Long) = String.format(Locale.US, "%.1f s", ms / 1000.0)

        /** HQ › System: "Start: link 4.2 s, fix 6.1 s, online 7.9 s, phone 12.4 s", missing items left out. */
        fun startLine(marks: Map<String, Long>): String =
            listOf("link", "fix", "online", "phone").mapNotNull { k -> marks[k]?.let { "$k ${secs(it)}" } }
                .ifEmpty { listOf("no link, fix, internet or phone in ${START_WINDOW / 1000} s") }.joinToString(", ", "Start: ")

        /** One starts.log entry: how the start began, then each system in the order it came up. */
        fun startEntry(note: String, marks: Map<String, Long>): String =
            (listOf(note) + marks.entries.sortedBy { it.value }.map { "${it.key} ${secs(it.value)}" }).joinToString(" · ")

        private const val NOW_METRES = 120
        // Female en-GB voices in Google TTS, measured by pitch on 2026-12-01: gba 230 Hz, fis 235 Hz, gbc 201 Hz.
        // (gbb, gbd and rjs measured 116 to 155 Hz: male.)
        val FEMALE_GB = listOf("en-gb-x-gba-local", "en-gb-x-fis-local", "en-gb-x-gbc-local")

        /** Installed offline en-GB voices: only the female ones when any is installed, clearest first. */
        fun gbVoices(t: TextToSpeech): List<Voice> {
            val all = t.voices.orEmpty()
                .filter { it.locale.language == "en" && it.locale.country == "GB" && !it.isNetworkConnectionRequired && "notInstalled" !in it.features }
            val female = all.filter { it.name in FEMALE_GB }.sortedBy { FEMALE_GB.indexOf(it.name) }
            return female.ifEmpty { all.sortedBy { it.name } }
        }

        /** The saved voice, else the clearest female en-GB voice installed. Slightly slow for road noise. */
        fun applyVoice(t: TextToSpeech, c: Context) {
            val vs = gbVoices(t)
            val want = prefs(c).getString("voice", null)
            (vs.firstOrNull { it.name == want } ?: vs.firstOrNull())?.let { t.voice = it }
            t.setSpeechRate(0.95f)
        }

        /** System › Diagnostics › Run self-test: on the live cockpit. False when there is none. */
        fun runSelfTest(onLine: (String) -> Unit): Boolean = current?.get()?.let { it.selfTest(onLine); true } ?: false

        /** The cockpit instance that owns the pill and the shared hooks (the newest one). */
        private var current: java.lang.ref.WeakReference<MainActivity>? = null
        private var pillOnce: Bubble? = null

        /** One pill per process. It was one per cockpit instance, and a second instance left two pills on screen. */
        private fun pill(c: Context): Bubble {
            pillOnce?.let { return it }
            val app = c.applicationContext // never the activity: the pill outlives it
            return Bubble(app, onTap = { current?.get()?.listen() }, onOpen = {
                app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }).also { pillOnce = it }
        }

        /** A bot token on the clipboard (copied from @BotFather in Telegram), so it never has to be typed. */
        fun clipboardToken(c: Context): String? {
            val clip = c.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip ?: return null
            val text = if (clip.itemCount > 0) clip.getItemAt(0).text?.toString() ?: return null else return null
            return text.trim().takeIf { TOKEN.matches(it) } // only a clipboard that is exactly a token; the next dialog names the bot
        }
        val TOKEN = Regex("[0-9]{8,10}:[A-Za-z0-9_-]{35}")

        fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("aqua", Context.MODE_PRIVATE)

        /**
         * The driver's name as the English voice should say it. Set in setup ("Name as spoken"); otherwise a
         * Sinhala or Tamil name spelt U + consonant + vowel (Uvin, Upul, Udara) starts with "Oo", because the
         * en-GB voice reads that U as "you".
         */
        fun sayName(c: Context): String {
            prefs(c).getString("name_say", null)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
            val name = prefs(c).getString("name", "").orEmpty().trim()
            return if (Regex("^[Uu][^aeiouAEIOU\\s][aeiouAEIOU]").containsMatchIn(name)) "Oo" + name.substring(1) else name
        }
        fun callSign(c: Context) = prefs(c).getString("call_sign", null)?.takeIf { it.isNotBlank() } ?: "Aqua One"

        fun launchables(pm: PackageManager): List<ResolveInfo> {
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            return if (Build.VERSION.SDK_INT >= 33) pm.queryIntentActivities(i, PackageManager.ResolveInfoFlags.of(0))
            else @Suppress("DEPRECATION") pm.queryIntentActivities(i, 0)
        }

        @Suppress("DEPRECATION") // the flags overload is API 33+; minSdk 26
        fun findPhoneLink(pm: PackageManager): ResolveInfo? = pm.resolveActivity(Intent().setComponent(CARPLAY), 0)
            ?: launchables(pm).let { all ->
                all.firstOrNull { it.activityInfo.packageName == CARPLAY.packageName }
                    ?: all.firstOrNull { r -> PHONE_LINK.any { it in r.loadLabel(pm).toString().lowercase(Locale.ROOT) } }
            }

        fun sky(code: Int) = when (code) {
            0 -> "clear"
            1, 2 -> "partly cloudy"
            3 -> "cloudy"
            45, 48 -> "foggy"
            in 51..57 -> "drizzly"
            in 61..67, in 80..82 -> "raining"
            in 71..77, 85, 86 -> "snowing"
            in 95..99 -> "stormy"
            else -> "cloudy"
        }

        /** First-run setup and later edits. Nothing personal is built into the APK. */
        /** Checks the token, then shows the /start code to send from Uvin's own Telegram. Used by setup and System. */
        fun linkTelegram(a: Activity, token: String, after: () -> Unit = {}) {
            Thread {
                val link = Telegram.begin(a, token)
                a.runOnUiThread {
                    after()
                    if (link == null) { Toast.makeText(a, "That token didn't work, there's no internet, or it couldn't be stored (Diagnostics › Secure store).", Toast.LENGTH_LONG).show(); return@runOnUiThread }
                    if (a.isFinishing || a.isDestroyed) return@runOnUiThread // left the screen during getMe; the code is saved
                    // t.me/<bot>?start=<code> makes Telegram send "/start <code>" itself, so nothing is typed.
                    val url = "https://t.me/${link.first}?start=${link.second}"
                    val qr = android.widget.ImageView(a).apply {
                        setImageBitmap(qrBitmap(url, 320))
                        setPadding(0, 24, 0, 0)
                    }
                    AlertDialog.Builder(a, R.style.AquaDialog)
                        .setTitle("Pair with @${link.first}")
                        .setMessage("Scan with your iPhone camera, or tap Pair in Telegram. Within 10 minutes; only that account can then control the car. Code ${link.second}.")
                        .setView(qr)
                        .setPositiveButton("Pair in Telegram") { _, _ ->
                            try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                            catch (e: ActivityNotFoundException) { Toast.makeText(a, "No Telegram or browser here. Scan the code instead.", Toast.LENGTH_LONG).show() }
                        }
                        .setNegativeButton("Done", null)
                        .show()
                }
            }.start()
        }

        /** Black-on-white QR code with a 4-module quiet zone, [px] square. */
        fun qrBitmap(text: String, px: Int): android.graphics.Bitmap {
            val q = QrCode.encodeText(text, QrCode.Ecc.MEDIUM)
            val n = q.size + 8
            val b = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888)
            for (y in 0 until n) for (x in 0 until n)
                b.setPixel(x, y, if (q.getModule(x - 4, y - 4)) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
            return android.graphics.Bitmap.createScaledBitmap(b, px / n * n, px / n * n, false) // whole pixels per module: sharp edges
        }

        fun showSetup(a: Activity, first: Boolean, onDone: () -> Unit): AlertDialog? {
            if (kmh >= MOVING_KMH) {
                Toast.makeText(a, "Available when the car is stopped.", Toast.LENGTH_SHORT).show()
                return null
            }
            val p = prefs(a)
            val pad = (24 * a.resources.displayMetrics.density).toInt()
            val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
            fun field(hint: String, key: String, def: String, caps: Int) = EditText(a).apply {
                this.hint = hint
                setText(p.getString(key, def))
                inputType = InputType.TYPE_CLASS_TEXT or caps
                filters = arrayOf(InputFilter.LengthFilter(24))
                isSingleLine = true
                box.addView(this)
            }
            val name = field("Driver's first name", "name", "", InputType.TYPE_TEXT_FLAG_CAP_WORDS)
            val plate = field("Number plate", "plate", "", InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
            val say = field("Name as spoken, optional (Uvin → Oovin)", "name_say", "", InputType.TYPE_TEXT_FLAG_CAP_WORDS)
            val call = field("Call sign", "call_sign", "Aqua One", InputType.TYPE_TEXT_FLAG_CAP_WORDS)
            val token = EditText(a).apply { // optional; the token stays in this player's prefs, never in the APK
                hint = "Telegram bot token (optional)"
                clipboardToken(a)?.takeIf { it != Telegram.token(a) }?.let { setText(it) } // copied from @BotFather
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                isSingleLine = true
                box.addView(this)
            }
            val b = AlertDialog.Builder(a, R.style.AquaDialog)
                .setTitle(if (first) "Set up your co-pilot" else "Driver, plate and call sign")
                .setView(box)
                .setCancelable(!first)
                .setPositiveButton("Save") { _, _ ->
                    p.edit()
                        .putString("name", name.text.toString().trim())
                        .putString("name_say", say.text.toString().trim())
                        .putString("plate", plate.text.toString().trim().uppercase(Locale.ROOT))
                        .putString("call_sign", call.text.toString().trim().ifEmpty { "Aqua One" })
                        .apply()
                    onDone()
                    token.text.toString().trim().takeIf { it.isNotEmpty() && it != Telegram.token(a) }?.let { linkTelegram(a, it) }
                }
            if (!first) b.setNegativeButton("Cancel", null)
            return b.show()
        }
    }
}

/**
 * The map card's frame. A tap on the card (not a drag, not on one of its buttons) calls [onTap]. The release build showed
 * the Maps SDK's own map click not arriving on the card for minutes at a time (2026-12-23), so opening the full-screen map
 * no longer depends on it. Every touch still reaches the MapView unchanged, so drags and pinches work as before.
 */
class TapFrame(c: Context, a: android.util.AttributeSet?) : FrameLayout(c, a) {
    var map: View? = null
    var scrim: View? = null // the night shade covers the box but is not a control
    var onTap: (() -> Unit)? = null
    private val slop = android.view.ViewConfiguration.get(c).scaledTouchSlop
    private val tapMs = android.view.ViewConfiguration.getTapTimeout() + 300L
    private var x0 = 0f; private var y0 = 0f; private var t0 = 0L; private var live = false

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; t0 = e.eventTime; live = !onButton(this, e.x, e.y) }
            MotionEvent.ACTION_MOVE -> if (Math.abs(e.x - x0) > slop || Math.abs(e.y - y0) > slop) live = false
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> live = false
            MotionEvent.ACTION_UP -> if (live && e.eventTime - t0 <= tapMs) { live = false; post { onTap?.invoke() } }
        }
        return super.dispatchTouchEvent(e)
    }

    /** A visible control under (x, y), outside the MapView: Re-centre and the pin's buttons keep their own taps. */
    private fun onButton(g: android.view.ViewGroup, x: Float, y: Float): Boolean {
        for (i in g.childCount - 1 downTo 0) {
            val v = g.getChildAt(i)
            if (v === map || v === scrim || v.visibility != View.VISIBLE) continue
            if (x < v.left || x >= v.right || y < v.top || y >= v.bottom) continue
            if (v.isClickable || v !is android.view.ViewGroup) return true // a control (some take touches with press(), not clickable)
            if (onButton(v, x - v.left, y - v.top)) return true // v is a ViewGroup here (smart cast)
        }
        return false
    }
}
