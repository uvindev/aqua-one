package com.iamuvin.copilot

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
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
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.text.InputFilter
import android.text.InputType
import android.text.format.DateFormat
import android.util.Base64
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.GoogleMapOptions
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MapStyleOptions
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    private lateinit var audio: AudioManager
    private lateinit var tts: TextToSpeech
    private var ttsReady = false
    private var pendingSpeech: String? = null
    private var pendingId = "aqua"
    private var awaitingDest = false
    private var focus: AudioFocusRequest? = null
    private var recognizer: SpeechRecognizer? = null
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
    private lateinit var status: TextView
    private lateinit var turn: TextView
    private lateinit var song: TextView
    private lateinit var playPause: ImageButton
    private lateinit var tiles: View
    private lateinit var carPlayTile: View
    private lateinit var dot: View
    private lateinit var hint: TextView
    private lateinit var startup: View
    private lateinit var mark: TextView
    private lateinit var markLine: View
    private lateinit var mapHome: TextView
    private var mapView: MapView? = null
    private var map: GoogleMap? = null
    private var mapCentred = false
    private var resumed = false

    private var gpsOn = false
    private val bubble: Bubble get() = pill(this)
    private var lastLoc: Location? = null
    private var fixAt = 0L
    private var heading = ""
    private var bearing = -1 // degrees, once the car has moved
    private var weatherLine: String? = null
    private var weatherAt = -WEATHER_EVERY
    private var glance = false
    private var slowSince = 0L
    private var night: Boolean? = null
    private var lightsKey = -1 // Settings.System carletter_night_mode: 1 headlights on, 0 off, -1 not on this player
    private val lightsWatch = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { readLights(); applyNight() }
    }
    private var phoneLink: ComponentName? = null
    private var setupDialog: AlertDialog? = null
    private var mediaWatching = false
    private var media: MediaController? = null

    private val speechAttrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        // One cockpit only. Android keeps a Home instance and starts a second, non-home one for an explicit launch
        // (BootReceiver, screen-on, the pill), even with singleTask; two showed two pills on the player. Newest wins.
        current?.get()?.takeIf { it !== this && !it.isFinishing }?.finish()
        current = java.lang.ref.WeakReference(this)
        signature()
        recordCrashes()
        prefs = prefs(this)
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
        status = findViewById(R.id.status)
        turn = findViewById(R.id.turn)
        song = findViewById(R.id.song)
        playPause = findViewById(R.id.playPause)
        tiles = findViewById(R.id.tiles)
        carPlayTile = findViewById(R.id.tileCarPlay)
        dot = findViewById(R.id.dot)
        hint = findViewById(R.id.hint)
        startup = findViewById(R.id.startup)
        mark = findViewById(R.id.mark)
        markLine = findViewById(R.id.markLine)
        mapHome = findViewById(R.id.mapHome)
        mapHome.setOnClickListener { prefs.getString("home", null)?.let { navigate(it) } }

        initTts(1)

        clock.setOnLongClickListener { openSystem(); true }
        turn.setOnClickListener { pendingDest?.let { navigate(it); pendingDest = null; showTurn() } }
        listOf(R.id.mapHome, R.id.tileNav, R.id.tileCarPlay, R.id.tileMusic, R.id.tileApps, R.id.voice, R.id.prev, R.id.playPause, R.id.next, R.id.turn)
            .forEach { press(findViewById(it)) }
        findViewById<View>(R.id.voice).setOnClickListener { listen() }
        findViewById<View>(R.id.tileNav).setOnClickListener { openMaps() }
        findViewById<View>(R.id.tileMusic).setOnClickListener {
            if (!start(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC))) openApps()
        }
        findViewById<View>(R.id.tileApps).setOnClickListener { openApps() }
        carPlayTile.setOnClickListener { openPhoneLink() }
        findViewById<View>(R.id.prev).setOnClickListener { mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
        playPause.setOnClickListener { mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
        findViewById<View>(R.id.next).setOnClickListener { mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) }

        registerReceiver(power, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        })
        CarListener.onChange = { runOnUiThread { showTurn(); guide() } }
        contentResolver.registerContentObserver(Settings.System.getUriFor(LIGHTS_KEY), false, lightsWatch)
        readLights()

        val missing = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.RECORD_AUDIO)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)

        Telegram.snapshotUrl = { snapUrl }
        if (!started) { started = true; runStartup() }
        ui.post(tick)
        ui.postDelayed({ showMap() }, 5500) // after the start-up mark and car spin (done by 5.1 s), off the cold-start path
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        mapView?.onResume()
        // Started while visible (Android 11 rule) so GPS and the mic keep working under CarPlay.
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
            try { startForegroundService(Intent(this, CopilotService::class.java)) } catch (e: Exception) { Log.w(TAG, "service: $e") }
        if (ttsReady) applyVoice(tts, this) // picked in System › Co-pilot voice
        refreshIdentity()
        startGps()
        watchMedia()
        showTurn()
        Thread {
            val link = findPhoneLink(packageManager)
            runOnUiThread {
                phoneLink = link?.let { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
                carPlayTile.visibility = if (phoneLink == null) View.GONE else View.VISIBLE
            }
        }.start()
    }

    // The co-pilot pill shows whenever no Aqua One screen is visible (CarPlay, Maps, any app); see tick.
    private var visible = false
    override fun onStart() { super.onStart(); visible = true; ownScreens++; mapView?.onStart() }
    override fun onStop() { visible = false; ownScreens--; mapView?.onStop(); super.onStop() }
    override fun onPause() { resumed = false; mapView?.onPause(); super.onPause() }
    override fun onLowMemory() { super.onLowMemory(); mapView?.onLowMemory() }
    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); mapView?.onSaveInstanceState(out) }

    override fun onDestroy() {
        mapView?.onDestroy()
        if (current?.get() === this) { // a newer cockpit owns the shared pill and hooks otherwise
            current = null
            bubble.hide()
            CarListener.onChange = null
            Telegram.snapshotUrl = { null }
        }
        ui.removeCallbacksAndMessages(null)
        unregisterReceiver(power)
        contentResolver.unregisterContentObserver(lightsWatch)
        media?.unregisterCallback(mediaCallback)
        getSystemService(LocationManager::class.java).run { if (gpsOn) removeUpdates(gps); removeUpdates(net) }
        recognizer?.destroy()
        tts.shutdown()
        super.onDestroy()
    }

    // A launcher's root must not finish on Back, or the start-up sequence would replay.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        keyCode == KeyEvent.KEYCODE_BACK || super.onKeyDown(keyCode, event)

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
                pendingSpeech?.let { pendingSpeech = null; speak(it, id = pendingId) }
            } else {
                Log.w(TAG, "TTS init failed: $status (try $attempt)")
                voiceState = "failed to start ($status), try $attempt of 10"
                tts.shutdown()
                if (attempt < 10 && !isDestroyed) ui.postDelayed({ initTts(attempt + 1) }, 3000)
            }
        }, GOOGLE_TTS) // Google's engine carries the female en-GB voices; falls back to the default engine
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = runOnUiThread { setDot(Dot.SPEAKING) }
            override fun onDone(id: String?) = runOnUiThread {
                doneSpeaking()
                if (id == ASK && !listening) listen(destination = true) // "Where would you like to go?"
            }
            override fun onStop(id: String?, interrupted: Boolean) = runOnUiThread { doneSpeaking() } // tts.stop() lands here, not onDone
            override fun onError(id: String?, code: Int) = runOnUiThread { voiceState = "speak error $code"; Log.w(TAG, "TTS error $code"); doneSpeaking() }
            @Deprecated("Required by the abstract class")
            override fun onError(id: String?) = runOnUiThread { doneSpeaking() }
        })
    }

    // ---- Start-up sequence ------------------------------------------------------------------

    private fun runStartup() {
        Log.i(TAG, "start-up sequence")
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
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1600
            addUpdateListener {
                val f = it.animatedValue as Float
                mark.alpha = f
                mark.letterSpacing = 0.9f - 0.5f * f
                markLine.scaleX = f
            }
            start()
        }
        ui.postDelayed({ if (!needsSetup()) greetAndAsk() }, 900)
        ui.postDelayed(revealCar, 2300)
    }

    private val revealCar = Runnable {
        startup.animate().alpha(0f).setDuration(600).withEndAction {
            startup.visibility = View.GONE
            stage.spin()
        }.start()
    }

    /** Start-up briefing: welcome, time, weather, what the car knows about itself, then the question. */
    private fun preflight(ask: Boolean): String {
        val name = prefs.getString("name", "").orEmpty()
        val plate = prefs.getString("plate", "").orEmpty()
        val day = SimpleDateFormat("EEEE, d MMMM", Locale.UK).format(Date())
        val lines = mutableListOf("Welcome to IAMUVIN Toyota Aqua.",
            "${greetWord()}${if (name.isBlank()) "" else ", $name"}. It's ${timeNow()}, $day.")
        weatherLine?.let { lines += it }
        val gps = if (fixAt > 0 && SystemClock.elapsedRealtime() - fixAt < 10_000) "GPS is locked" else "GPS is searching"
        val link = if (Telegram.linked(this)) ", and Telegram is connected" else ""
        lines += "Your Aqua${if (plate.isBlank()) "" else ", $plate,"} is ready. $gps$link."
        if (todayMetres >= 500) lines += "You've driven ${String.format(Locale.UK, "%.0f", todayMetres / 1000f)} kilometres today."
        Logbook.nextReminder(this, withinDays = 14, withinKm = 500)?.let { lines += "Reminder: $it." }
        if (ask) Logbook.takeNotes(this).takeIf { it.isNotEmpty() }?.let { notes ->
            lines += (if (notes.size == 1) "A voice note from Telegram: " else "${notes.size} voice notes from Telegram. ") +
                notes.joinToString(" Next note: ") { it.trimEnd('.', '!', '?') + "." }
        }
        lines += "All systems go."
        lines += if (ask) "Where would you like to go?" else "Cleared for departure."
        return lines.joinToString(" ")
    }

    /** Waits up to 3 s for the weather so the briefing can include it, then speaks and listens for a destination. */
    private fun greetAndAsk() {
        val deadline = SystemClock.elapsedRealtime() + 3000
        fun go() {
            if (weatherLine == null && SystemClock.elapsedRealtime() < deadline) ui.postDelayed({ go() }, 250)
            else speak(preflight(ask = true), id = ASK)
        }
        go()
    }

    private fun greetWord(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return if (h < 12) "Good morning" else if (h < 17) "Good afternoon" else "Good evening"
    }

    private fun timeNow(): String =
        SimpleDateFormat(if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm a", Locale.US).format(Date())

    // ---- Tick: clock, glance, night, setup ------------------------------------------------

    private val tick = object : Runnable {
        override fun run() {
            val now = Date()
            val t = timeNow()
            if (clock.text.toString() != t) clock.text = proportionalColon(t)
            val d = SimpleDateFormat("EEEE · d MMMM", Locale.UK).format(now).uppercase(Locale.UK)
            if (date.text.toString() != d) date.text = d
            refreshGreeting()
            if (kmh > 0 && SystemClock.elapsedRealtime() - fixAt > 10_000) onSpeed(0f) // GPS lost
            updateGlance()
            applyNight()
            updateStatus()
            val home = if (mapView != null && prefs.contains("home")) View.VISIBLE else View.GONE
            if (mapHome.visibility != home) mapHome.visibility = home
            snapUrl = MINI_APP + snapshot()
            if (ownScreens == 0) { bubble.setSpeed(kmh); bubble.show() } else bubble.hide() // any Aqua One screen hides it
            if (kmh < MOVING_KMH) {
                if (stoppedSince == 0L) stoppedSince = SystemClock.elapsedRealtime()
                else if (Logbook.tripRunning(this@MainActivity) && SystemClock.elapsedRealtime() - stoppedSince >= 10 * 60_000) endTrip()
            } else stoppedSince = 0L
            if (++ticks % 10 == 0) { updateHq(); pollTelegram(); saveToday() }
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
        plate.text = p
        plate.visibility = if (p.isBlank()) View.INVISIBLE else View.VISIBLE
        hint.text = when {
            listening -> "Listening…"
            !SpeechRecognizer.isRecognitionAvailable(this) -> "Install Google voice"
            else -> "Tap to talk to ${callSign(this)}"
        }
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
        }
    }

    private fun setGlance(on: Boolean) {
        if (glance == on) return
        glance = on
        val v = if (on) View.GONE else View.VISIBLE
        date.visibility = v
        caption.visibility = v
        weather.visibility = v
        tiles.visibility = v
    }

    private fun readLights() { lightsKey = Settings.System.getInt(contentResolver, LIGHTS_KEY, -1) }

    /** Headlights (HARDWARE.md › Results) drive night; the 18:15 to 06:15 clock rule only when the key is missing. */
    private fun applyNight() {
        val c = Calendar.getInstance()
        val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        val n = if (lightsKey == -1) m >= 18 * 60 + 15 || m < 6 * 60 + 15 else lightsKey == 1
        if (n == night) return
        night = n
        root.background = if (n) ColorDrawable(getColor(R.color.night_bg)) else getDrawable(R.drawable.bg_window)
        val main = getColor(if (n) R.color.amber else R.color.text)
        listOf(greeting, clock, speed, turn, song).forEach { it.setTextColor(main) }
        stage.lights = n
        gauge.setNight(n)
    }

    // ---- GPS and weather ----------------------------------------------------------------------

    private val gps = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            val prev = lastLoc
            // Distance only between two GPS fixes: a network position can be hundreds of metres off.
            if (prev != null && prev.provider == LocationManager.GPS_PROVIDER && l.hasSpeed() && l.speed * 3.6f > 3f) {
                todayMetres += prev.distanceTo(l)
                Logbook.onMove(this@MainActivity, prev.distanceTo(l), l.speed * 3.6f, l.latitude, l.longitude)
                todaySeconds += ((l.time - prev.time) / 1000L).coerceIn(0L, 5L)
            }
            lastLoc = l
            fixAt = SystemClock.elapsedRealtime()
            val v = if (l.hasSpeed()) l.speed * 3.6f else 0f
            if (l.hasBearing() && v > 3) {
                heading = COMPASS[(((l.bearing + 22.5f) / 45f).toInt()) % 8]
                bearing = l.bearing.roundToInt() % 360
            }
            onSpeed(v)
            follow()
            watchRoad(l, v)
            if (fixAt - weatherAt > WEATHER_EVERY) fetchWeather()
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Required on API < 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    /** Wi-Fi/cell position, used only after 10 s without a GPS fix. Never speed, distance or trips. */
    private val net = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            if (SystemClock.elapsedRealtime() - fixAt < 10_000) return
            lastLoc = l
            follow()
            if (SystemClock.elapsedRealtime() - weatherAt > WEATHER_EVERY) fetchWeather()
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Required on API < 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private fun onSpeed(v: Float) {
        kmh = v
        speed.text = v.roundToInt().toString()
        bubble.setSpeed(v)
        gauge.setSpeed(v)
        speedLabel.text = if (heading.isEmpty()) "KM/H" else "KM/H · $heading"
        stage.moving = v >= MOVING_KMH
        if (stage.moving) pulse?.cancel()
        updateGlance()
    }

    private fun startGps() {
        if (gpsOn || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val lm = getSystemService(LocationManager::class.java)
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, gps, Looper.getMainLooper())
            gpsOn = true
            lastLoc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            fetchWeather()
        } catch (e: Exception) {
            Log.w(TAG, "GPS unavailable: $e")
        }
        try { // separate: a player without a network provider must not stop GPS
            lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 0f, net, Looper.getMainLooper())
        } catch (e: Exception) {
            Log.w(TAG, "network location unavailable: $e")
        }
    }

    // ---- Map (ARCHITECTURE.md › Map) --------------------------------------------------------------

    /** Builds the cockpit map once. Hidden when the build has no Maps key or Play services can't serve it. */
    private fun showMap() {
        if (mapView != null || !BuildConfig.MAPS) return
        val gms = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(this)
        if (gms != ConnectionResult.SUCCESS) { Log.i(TAG, "map hidden: Play services $gms"); return }
        val v = MapView(this, GoogleMapOptions().compassEnabled(false).mapToolbarEnabled(false))
        val box = findViewById<FrameLayout>(R.id.mapBox)
        box.addView(v, 0, FrameLayout.LayoutParams(-1, -1))
        // Built late, so replay the lifecycle calls it missed.
        v.onCreate(null)
        if (visible) v.onStart()
        if (resumed) v.onResume()
        mapView = v
        box.visibility = View.VISIBLE
        v.getMapAsync { m ->
            map = m
            m.setMapStyle(MapStyleOptions.loadRawResourceStyle(this, R.raw.map_style))
            m.isTrafficEnabled = true
            m.uiSettings.setAllGesturesEnabled(false) // a tap opens Google Maps; no panning while driving
            m.uiSettings.isMyLocationButtonEnabled = false
            m.setOnMapClickListener { openMaps() }
            follow()
        }
    }

    /** Keeps the camera on the car. moveCamera, not animateCamera: nothing animates while moving (rule 5). */
    private fun follow() {
        val m = map ?: return
        if (!m.isMyLocationEnabled && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
            m.isMyLocationEnabled = true
        val l = lastLoc ?: return
        val at = LatLng(l.latitude, l.longitude)
        m.moveCamera(if (mapCentred) CameraUpdateFactory.newLatLng(at) else CameraUpdateFactory.newLatLngZoom(at, 16f))
        mapCentred = true
    }

    private fun fetchWeather() {
        val l = lastLoc ?: return
        weatherAt = SystemClock.elapsedRealtime()
        Thread {
            try {
                // Rounded to ~100 m: the weather service never sees the exact position.
                val url = URL(String.format(Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f" +
                        "&current=temperature_2m,weather_code&hourly=precipitation_probability&forecast_hours=4&timezone=auto",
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
                runOnUiThread {
                    weather.text = "$t° · $sky"
                    weatherLine = "Outside it's $t degrees and $sky." +
                        if (rain >= 60) " Rain is likely in the next few hours." else ""
                }
            } catch (e: Exception) {
                Log.i(TAG, "weather skipped: $e") // offline is normal; never shown on screen
            }
        }.start()
    }

    // ---- Voice out --------------------------------------------------------------------------

    private fun speak(text: String, guidance: Boolean = false, id: String = "aqua") {
        caption.text = text
        bubble.say(text)
        if (BuildConfig.DEBUG) Log.d(TAG, "say: ${spoken(text)}")
        val wait = CarListener.mapsChangedAt + 3000 - SystemClock.elapsedRealtime()
        if (!guidance && wait > 0) { ui.postDelayed({ speak(text, id = id) }, wait); return } // let Google Maps finish
        if (!ttsReady) { pendingSpeech = text; pendingId = id; return }
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(speechAttrs).build().also { audio.requestAudioFocus(it) }
        if (tts.speak(spoken(text), TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) {
            voiceState = "speak refused"; Log.w(TAG, "TTS speak refused"); doneSpeaking()
        }
    }

    /** Caption text → what the voice says: the brand as words, the plate letter by letter. */
    private fun spoken(text: String): String {
        var say = text.replace("IAMUVIN", "I am Uvin")
        val plate = prefs.getString("plate", "").orEmpty()
        if (plate.isNotBlank()) say = say.replace(plate, plate.map { if (it.isWhitespace()) "," else it.toString() }.joinToString(" "))
        return say
    }

    private fun doneSpeaking() {
        focus?.let { audio.abandonAudioFocusRequest(it) }
        focus = null
        if (!listening) setDot(Dot.IDLE)
    }

    private enum class Dot { IDLE, SPEAKING, LISTENING }

    private fun setDot(state: Dot) {
        pulse?.cancel()
        dot.alpha = 1f
        dot.scaleX = 1f
        dot.scaleY = 1f
        val color = if (state == Dot.IDLE) R.color.champagne else R.color.signal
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
        if (listening) { recognizer?.stopListening(); return }
        awaitingDest = destination
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { // no RecognitionService: the voice bar reads "Install Google voice"
            if (!destination) installVoice() // a tap, never the automatic listen after the briefing
            return
        }
        tts.stop()
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(this).also {
            it.setRecognitionListener(heard)
            recognizer = it
        }
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-GB")
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true))
        listening = true
        if (BuildConfig.DEBUG) Log.d(TAG, "listening (destination=$destination)")
        setDot(Dot.LISTENING)
        hint.text = if (destination) "Where to? Say a place, home, or not now." else "Listening…"
    }

    private fun stopListening() {
        listening = false
        if (awaitingDest) ui.postDelayed({ awaitingDest = false }, 500) // let onResults read it first
        setDot(Dot.IDLE)
        refreshIdentity()
    }

    private val heard = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rms: Float) {
            if (stage.moving) return
            val s = 1f + (rms.coerceIn(0f, 10f) / 10f) * 0.8f
            dot.scaleX = s
            dot.scaleY = s
        }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onError(error: Int) {
            stopListening()
            hint.text = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't catch that. Tap and speak after the tone."
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                    "Speech needs the offline English pack, or internet."
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone is off. System › Allow location and microphone."
                SpeechRecognizer.ERROR_AUDIO -> "No signal from the microphone."
                else -> "Didn't catch that. Tap to try again."
            }
        }
        override fun onResults(results: Bundle?) {
            stopListening()
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { handle(it) }
        }
        override fun onPartialResults(partial: Bundle?) {}
        override fun onEvent(type: Int, params: Bundle?) {}
    }

    /** M1 offline grammar (SPEC › Voice). */
    private fun handle(said: String) {
        val t = said.lowercase(Locale.UK).trim().trimEnd('.', '?', '!')
        if (BuildConfig.DEBUG) Log.d(TAG, "heard: $t") // transcripts can hold a passenger's name
        if (awaitingDest) { // answer to "Where would you like to go?"
            awaitingDest = false
            if (t in NOT_NOW) { speak("Okay. I'm here when you need me."); return }
            if (t == "home" || t == "go home") { handle("take me home"); return }
            if (!isCommand(t)) { speak("Setting a course for $t."); navigate(t); return }
        }
        NAV.find(t)?.let { navigate(it.groupValues[1]); return }
        WELCOME.find(t)?.let {
            // Passenger name lives only in this sentence. It is never stored.
            val n = it.groupValues[1].replaceFirstChar { c -> c.titlecase(Locale.UK) }
            speak("Welcome aboard, $n. Good to have you with us.")
            return
        }
        when {
            t == "save this as home" -> {
                val l = lastLoc?.takeIf { it.provider == LocationManager.GPS_PROVIDER } // a network fix can be far off
                if (l == null) speak("I don't have a GPS fix yet.")
                else { prefs.edit().putString("home", "${l.latitude},${l.longitude}").apply(); speak("Home saved.") }
            }
            t == "take me home" -> {
                val home = prefs.getString("home", null)
                if (home == null) speak("Home isn't saved yet. Say save this as home when you're there.") else navigate(home)
            }
            "carplay" in t || "car play" in t || "phone link" in t -> openPhoneLink()
            t == "play" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            t == "pause" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
            t == "next" -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            t == "previous" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            t.startsWith("what time") -> speak("It's ${timeNow()}.")
            t.startsWith("how fast") -> speak("We're doing ${kmh.roundToInt()} kilometres an hour.")
            "weather" in t -> speak(weatherLine ?: "I don't have the weather right now.")
            t == "status" || t == "good morning" -> speak(preflight(ask = false))
            t == "who are you" -> speak("I'm ${callSign(this)}, your co-pilot. Designed by IAMUVIN.")
            t == "open settings" -> openSystem()
            t == "show me the car" -> stage.spin()
            t == "mark hazard" -> markHazard()
            else -> speak("I can navigate, take you home, open your phone link, control music, " +
                "and tell you the time, speed and weather.")
        }
    }

    private fun isCommand(t: String) = t in EXACT_COMMANDS || NAV.containsMatchIn(t) || WELCOME.containsMatchIn(t) ||
        listOf("carplay", "car play", "phone link", "weather").any { it in t } || t.startsWith("what time") || t.startsWith("how fast")

    // ---- Actions ----------------------------------------------------------------------------

    private fun start(i: Intent): Boolean = try {
        startActivity(i); true
    } catch (e: ActivityNotFoundException) {
        false
    }

    private fun navigate(q: String) {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(q)))
        if (!start(Intent(i).setPackage(MAPS)) && !start(i)) speak("Google Maps isn't available.")
    }

    private fun openMaps() {
        val i = packageManager.getLaunchIntentForPackage(MAPS) ?: Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0"))
        start(i)
    }

    private fun openPhoneLink() {
        val c = phoneLink
        if (c == null) speak("I can't find a phone link app on this player.")
        else start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(c)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** The Google app carries the speech recognition service. Opens its Play listing when stopped. */
    private fun installVoice() {
        if (kmh >= MOVING_KMH) { speak("Install Google voice when the car is stopped."); return }
        if (!start(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$GOOGLE_APP"))))
            start(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$GOOGLE_APP")))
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
        override fun onPlaybackStateChanged(state: PlaybackState?) = showMedia()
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

    private fun bindMedia(c: MediaController?) {
        media?.unregisterCallback(mediaCallback)
        media = c
        c?.registerCallback(mediaCallback, ui)
        showMedia()
    }

    private fun showMedia() {
        val m = media?.metadata
        val title = m?.getString(MediaMetadata.METADATA_KEY_TITLE)
        val artist = m?.getString(MediaMetadata.METADATA_KEY_ARTIST)
        song.text = if (title.isNullOrBlank()) "Nothing playing" else listOfNotNull(title, artist?.takeIf { it.isNotBlank() }).joinToString(" · ")
        val playing = media?.playbackState?.state == PlaybackState.STATE_PLAYING
        playPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
    }

    private fun showTurn() {
        turn.text = CarListener.turn ?: pendingDest?.let { "From Telegram: $pendingLabel. Tap to go." } ?: "No active route"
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
        val t = todayText()
        if (today.text.toString() != t) today.text = t
        val gpsOk = SystemClock.elapsedRealtime() - fixAt < 10_000 && fixAt > 0
        val cm = getSystemService(ConnectivityManager::class.java)
        val online = cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val parts = mutableListOf(if (gpsOk) "GPS locked" else "No GPS", if (online) "Online" else "Offline")
        if (Telegram.linked(this)) parts += "Telegram"
        val s = parts.joinToString(" · ")
        if (status.text.toString() != s) status.text = s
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
    private var pendingLabel = ""

    private fun pollTelegram() {
        if (polling || Telegram.token(this) == null) return
        polling = true
        Thread {
            Telegram.poll(this, { m -> runOnUiThread { onTelegram(m) } }, { topic, m -> runOnUiThread { onTopic(topic, m) } },
                { data -> runOnUiThread { onConfirm(data) } })
            runOnUiThread { polling = false }
        }.start()
    }

    private fun onTelegram(m: JSONObject) {
        val loc = m.optJSONObject("location")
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
            t.startsWith("/where") -> Telegram.send(this, lastLoc?.let { "${if (kmh >= MOVING_KMH) "Driving ${kmh.roundToInt()} km/h" else "Parked"}. ${mapLink(it)}" } ?: "No GPS fix yet.")
            t.startsWith("/status") -> Telegram.send(this, statusText())
            t.startsWith("/say ") -> {
                speak("Message from Telegram. " + t.removePrefix("/say ").trim().take(200))
                Telegram.send(this, "Said it in the car.")
            }
            t.startsWith("/go ") -> t.removePrefix("/go ").trim().takeIf { it.isNotEmpty() }?.let { setDestination(it, it) }
            else -> Telegram.send(this, "Commands: /app, /status, /where, /say <text>, /go <place>. Or share a location to send it to the car.")
        }
    }

    private fun statusText() = listOfNotNull(
        if (kmh >= MOVING_KMH) "Driving ${kmh.roundToInt()} km/h" else "Parked",
        weather.text.toString().takeIf { it.isNotBlank() },
        todayText(), status.text.toString()).joinToString("\n")

    /** A button in the Mini App, sent with sendData as {"a": action, "q": text}. Same owner checks as any message. */
    private fun fromApp(data: String) {
        val j = try { JSONObject(data) } catch (e: Exception) { null }
        val q = (j?.opt("q") as? String).orEmpty().filterNot { it.isISOControl() }.trim().take(200)
        when (j?.optString("a")) {
            "go" -> if (q.isEmpty()) Telegram.send(this, "Type a place to go to.") else setDestination(q, q)
            "home" -> {
                Telegram.send(this, if (prefs.contains("home")) "Starting the route home." else "Home isn't saved on the car yet.")
                handle("take me home")
            }
            "say" -> if (q.isEmpty()) Telegram.send(this, "Type something to say.") else {
                speak("Message from Telegram. $q")
                Telegram.send(this, "Said it in the car.")
            }
            "spin" -> {
                Telegram.send(this, if (stage.moving) "The car is moving, so the screen stays still." else "Turning the car on the screen.")
                stage.spin() // does nothing while moving
            }
            "status" -> Telegram.send(this, statusText())
            "brief" -> {
                speak(preflight(ask = false))
                Telegram.send(this, "Reading the briefing in the car.")
            }
            else -> Telegram.send(this, "That action isn't supported.")
        }
    }

    /**
     * The car for the Mini App (SPEC › Mini App): compact JSON, base64url without padding or line breaks.
     * Fields without a value are left out. Worst case (24-char names, 80-char route text) is about 570 URL characters in
     * Latin script and about 1,130 in Sinhala, under the 1,500 the Mini App allows.
     */
    private fun snapshot(drop: Set<String> = emptySet(), nonce: String? = null): String {
        val gpsOk = fixAt > 0 && SystemClock.elapsedRealtime() - fixAt < 10_000
        val j = JSONObject().put("v", 1).put("t", System.currentTimeMillis() / 1000).put("c", callSign(this))
        prefs.getString("name", null)?.takeIf { it.isNotBlank() }?.let { j.put("n", it) }
        prefs.getString("plate", null)?.takeIf { it.isNotBlank() }?.let { j.put("p", it) }
        j.put("s", if (kmh >= MOVING_KMH) "driving" else "parked")
        if (gpsOk) j.put("k", kmh.roundToInt())
        if (bearing >= 0) j.put("h", bearing)
        lastLoc?.let { j.put("la", Math.round(it.latitude * 1e5) / 1e5).put("lo", Math.round(it.longitude * 1e5) / 1e5) }
        weather.text.toString().takeIf { it.isNotBlank() }?.let { j.put("w", it) }
        if (todayKey.isNotEmpty()) j.put("tk", Math.round(todayMetres / 100.0) / 10.0).put("td", todaySeconds)
        j.put("g", gpsOk)
        if (pendingDest != null) j.put("d", pendingLabel.take(80))
        CarListener.turn?.let { j.put("nav", it.take(80)) }
        drop.forEach { j.remove(it) }
        nonce?.let { j.put("x", it) } // group launches only: proves an action came from a card this car posted
        if (nonce != null) prefs.getString("tg_bot", null)?.takeIf { it.isNotBlank() }?.let { j.put("b", it) } // the app's t.me link
        return Base64.encodeToString(j.toString().toByteArray(), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    private fun setDestination(q: String, label: String) {
        pendingDest = q
        pendingLabel = label.take(60)
        showTurn()
        speak("New destination from Telegram: $pendingLabel. Tap the route card to go.")
        Telegram.send(this, "Sent to the car: $pendingLabel. It's waiting on the route card.")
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
        return listOf(emptySet(), setOf("nav"), setOf("nav", "d"), setOf("nav", "d", "w"), setOf("nav", "d", "w", "n", "c"))
            .map { snapshot(it, x) }.firstOrNull { it.length <= 512 } ?: snapshot(setOf("nav", "d", "w", "n", "c", "p"), x)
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
            if (kmh >= MOVING_KMH) "Driving ${kmh.roundToInt()} km/h" else "Parked" + (lastLoc?.let { " · ${mapLink(it)}" } ?: ""),
            "Fuel: " + (Logbook.fuelLine(this) ?: "send /fuel 5000 in Fuel & Costs after a fill"),
            "Last trip: " + (Logbook.lastTripLine(this) ?: "none yet"),
            "Next: " + (Logbook.nextReminder(this) ?: "no reminders yet; /remind oil 5000km in Service & Reminders"),
            "Updated ${SimpleDateFormat("HH:mm", Locale.UK).format(Date())}",
        ).joinToString("\n")
    }

    private fun endTrip() {
        Logbook.endTrip(this)?.let { Telegram.send(this, it, "Trips") }
        speedAlerted = false
        warnedHazards.clear()
        Hq.driving = false
    }

    /** Speeding above the alert speed for 10 s (once a trip) and marked hazards within 300 m go to Alerts. */
    private fun watchRoad(l: Location, v: Float) {
        val now = SystemClock.elapsedRealtime()
        val limit = prefs.getInt("speed_alert", 100)
        if (v > limit) {
            if (overSince == 0L) overSince = now
            if (!speedAlerted && now - overSince >= 10_000) {
                speedAlerted = true
                Telegram.send(this, "Speeding: ${v.roundToInt()} km/h, alert set at $limit. ${mapLink(l)}", "Alerts")
            }
        } else overSince = 0L
        if (v < MOVING_KMH) return
        val h = Logbook.hazardNear(this, l.latitude, l.longitude)
        if (h >= 0 && warnedHazards.add(h)) {
            speak("Hazard ahead.", guidance = true)
            Telegram.send(this, "Hazard warning: a marked hazard is within 300 m. ${mapLink(l)}", "Alerts")
        }
    }

    private fun markHazard() {
        val l = lastLoc?.takeIf { it.provider == LocationManager.GPS_PROVIDER } ?: run { speak("I don't have a GPS fix yet."); return }
        Logbook.markHazard(this, l.latitude, l.longitude)
        warnedHazards.add(Logbook.hazardNear(this, l.latitude, l.longitude, 1f)) // no warning for the spot just marked
        speak("Hazard marked. I'll warn you here next time.")
    }

    /** A message in an HQ topic from Uvin. Replies go back to the same topic. */
    private fun onTopic(topic: String, m: JSONObject) {
        val t = m.optString("text").trim()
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
            cmd == "/where" -> Telegram.send(this, lastLoc?.let { "${if (kmh >= MOVING_KMH) "Driving ${kmh.roundToInt()} km/h" else "Parked"}. ${mapLink(it)}" } ?: "No GPS fix yet.", to)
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
            "spin", "brief", "status" -> fromApp(JSONObject().put("a", a).toString())
            // Anyone in HQ can see the card's link, so these wait for Uvin's own tap in the private chat.
            "home", "go", "say" -> askConfirm(JSONObject().put("a", a).apply { if (a != "home") put("q", q) })
            else -> Telegram.send(this, "That action isn't supported.")
        }
    }

    private var confirmId: String? = null
    private var confirmAction: JSONObject? = null
    private var confirmUntil = 0L

    private fun askConfirm(action: JSONObject) {
        val q = action.optString("q").filterNot { it.isISOControl() }.trim().take(200)
        val what = when (action.optString("a")) {
            "home" -> "Start the route home?"
            "go" -> if (q.isEmpty()) { Telegram.send(this, "Type a place to go to."); return } else "Send the car to: $q?"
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
        Telegram.send(this, "$what\nFrom the HQ card. Tap Confirm within 2 minutes.", markup = kb)
    }

    /** Confirm/Cancel from the private chat. One use: any answer, right or wrong, clears the pending action. */
    private fun onConfirm(data: String) {
        val id = confirmId
        val action = confirmAction
        val live = id != null && SystemClock.elapsedRealtime() < confirmUntil
        confirmId = null
        confirmAction = null
        when {
            live && data == "ok_$id" && action != null -> fromApp(action.toString())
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
            Telegram.send(this, "Recovered after a crash: $it", "System")
            prefs.edit().remove("last_crash").apply()
        }
    }

    // ---- Car power ---------------------------------------------------------------------------

    private val power = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    prefs.edit().putLong("screen_off_at", System.currentTimeMillis()).apply()
                    saveToday()
                    val wasLive = prefs.getLong("hq_live", 0L) != 0L
                    endTrip()
                    // The live location's stop leaves its own final pin in Parked; otherwise post the spot once.
                    if (!wasLive) lastLoc?.let { Telegram.send(c, "Parked. ${mapLink(it)}", "Parked") }
                    updateHq()
                    pollTelegram() // try to deliver before the player sleeps
                    recognizer?.cancel()
                    tts.stop()
                }
                Intent.ACTION_SCREEN_ON -> {
                    val off = prefs.getLong("screen_off_at", 0L)
                    if (off > 0 && System.currentTimeMillis() - off > 2 * 60_000) {
                        startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        runStartup()
                    }
                }
            }
        }
    }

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
        const val TAG = "AquaOne"
        const val MAPS = "com.google.android.apps.maps"
        const val MOVING_KMH = 5f
        const val GOOGLE_TTS = "com.google.android.tts"
        const val GOOGLE_APP = "com.google.android.googlequicksearchbox"
        /** The player's headlight (ILL) signal, found in the in-car diagnostics run: 1 on, 0 off. */
        const val LIGHTS_KEY = "carletter_night_mode"
        private const val MINI_APP = "https://uvindev.github.io/aqua-one/app/#s="
        private const val ASK = "ask"
        private val NAV = Regex("^(?:navigate to|take me to|go to) (.+)")
        private val WELCOME = Regex("^(?:this is|my name is|say hello to) (\\p{L}+)")
        private val NOT_NOW = setOf("no", "nowhere", "not now", "no thanks", "no thank you", "nothing", "cancel", "not yet")
        private val EXACT_COMMANDS = setOf("save this as home", "take me home", "play", "pause", "next", "previous",
            "status", "good morning", "who are you", "open settings", "show me the car", "mark hazard")
        private const val WEATHER_EVERY = 30 * 60_000L
        private val COMPASS = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        private val PHONE_LINK = listOf("zlink", "carbit", "phone link", "phonelink", "tlink", "autokit", "carplay")

        /** The co-pilot voice as System › Diagnostics shows it: starting, ready (engine, language) or the last error. */
        @Volatile var voiceState = "not started"
        /** Current GPS speed, shared with System for the no-keyboard-while-moving rule. */
        @Volatile var kmh = 0f
        /** Aqua One's own screens (cockpit, System, Apps) currently started; the pill stays hidden over them. */
        @Volatile var ownScreens = 0
        private var crashHook = false
        private var started = false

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
        fun callSign(c: Context) = prefs(c).getString("call_sign", null)?.takeIf { it.isNotBlank() } ?: "Aqua One"

        fun launchables(pm: PackageManager): List<ResolveInfo> {
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            return if (Build.VERSION.SDK_INT >= 33) pm.queryIntentActivities(i, PackageManager.ResolveInfoFlags.of(0))
            else @Suppress("DEPRECATION") pm.queryIntentActivities(i, 0)
        }

        fun findPhoneLink(pm: PackageManager): ResolveInfo? = launchables(pm).firstOrNull { r ->
            val label = r.loadLabel(pm).toString().lowercase(Locale.ROOT)
            PHONE_LINK.any { it in label }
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
                    if (link == null) { Toast.makeText(a, "That token didn't work, or there's no internet.", Toast.LENGTH_LONG).show(); return@runOnUiThread }
                    AlertDialog.Builder(a, R.style.AquaDialog)
                        .setTitle("Send this to @${link.first}")
                        .setMessage("/start ${link.second}\n\nFrom your own Telegram, in a private chat with the bot, within 10 minutes. Only that account can then control the car.")
                        .setPositiveButton("Done", null)
                        .show()
                }
            }.start()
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
