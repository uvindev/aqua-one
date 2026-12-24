package com.iamuvin.copilot

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.DownloadManager
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.location.GnssStatus
import android.location.LocationManager
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionService
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Long-press the clock. Setup actions, the diagnostics log (HARDWARE.md › Diagnostics), update, resets. */
class SystemActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var summary: TextView
    @Volatile private var satsInView = -1
    @Volatile private var satsUsed = -1
    private lateinit var updateStatus: TextView
    private val stamp = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val observers = mutableListOf<ContentObserver>()
    @Volatile private var running = false

    private lateinit var voiceButton: TextView
    private lateinit var langButton: TextView
    private lateinit var offlineVoice: TextView
    private lateinit var telegramButton: TextView
    private lateinit var notifyButton: TextView
    private var voiceTts: TextToSpeech? = null
    private var diagTts: TextToSpeech? = null
    private val d get() = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(TextView(this).apply {
            text = "System"
            textSize = 38f
            typeface = resources.getFont(R.font.exo2_600)
        })
        left.addView(label("${MainActivity.callSign(this)} ${BuildConfig.VERSION_NAME}"))

        left.addView(label("Setup", top = 20))
        left.addView(action("Driver, plate and call sign") {
            MainActivity.showSetup(this, first = false) { toast("Saved.") }
        })
        voiceButton = action("Co-pilot voice: tap to hear the next one") { nextVoice() }
        left.addView(voiceButton)
        langButton = action(langLabel()) { nextLang() }
        left.addView(langButton)
        telegramButton = action(telegramLabel()) { telegramAction() }
        left.addView(telegramButton)
        left.addView(action("Get the bot token: @BotFather in Telegram") { botFather() })
        // Aqua One Link (docs/LINK.md): the code shows until the Pixel accepts it, then this reads "paired".
        pixelButton = action(pixelLabel()) { pixelAction() }
        left.addView(pixelButton)
        telegramButton.setOnLongClickListener {
            if (Vault.has(this, "tg_token")) { Telegram.unlink(this); telegramButton.text = telegramLabel(); toast("Telegram unlinked.") }
            true
        }
        left.addView(action("Allow location and microphone") {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.RECORD_AUDIO), 1)
        })
        notifyButton = action(notifyLabel()) { open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        left.addView(notifyButton)
        left.addView(action("Auto-launch on start-up") {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        left.addView(action("Make Aqua One the Home app") { open(Intent(Settings.ACTION_HOME_SETTINGS)) })
        left.addView(action("Developer options") { open(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) })
        left.addView(action("Allow updates to install") {
            open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
        })

        left.addView(label("Offline", top = 20))
        offlineVoice = action("Offline voice: checking…") {
            val i = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
            try { startActivity(Intent(i).setPackage(MainActivity.GOOGLE_TTS)) } catch (e: Exception) { open(i) }
        }
        left.addView(offlineVoice)
        left.addView(action("Offline maps: download Sri Lanka") {
            packageManager.getLaunchIntentForPackage(MainActivity.MAPS)?.let { open(it) } ?: toast("Google Maps isn't installed.")
        })
        left.addView(note("In Google Maps: profile picture › Offline maps › Select your own map, cover Sri Lanka, Download. Navigation then works with no signal."))
        left.addView(action("Offline speech recognition") { open(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) })
        left.addView(note("Choose Google › Offline speech recognition › English (UK). Without it, voice commands need internet."))

        left.addView(label("Under CarPlay", top = 20))
        left.addView(action("Internet under CarPlay: Bluetooth bridge") { open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) })
        left.addView(note("CarPlay takes the Wi-Fi. On the iPhone, turn on Personal Hotspot. Here, open the iPhone in Bluetooth and turn on Internet access. Diagnostics shows \"network bluetooth, internet yes\" when it works."))
        left.addView(note("While CarPlay is on screen, the co-pilot pill floats on top: tap to talk, hold to come back. Navigation from Aqua One runs in Google Maps underneath, offline, and she speaks every turn over your music."))

        // 1.0.0 final: each new part has its own switch (System › Features), on by default.
        left.addView(label("Features", top = 20))
        left.addView(flag("link_fast", "Fast link: 2 s ping, 6 s dead, resends, one act per 3 s"))
        left.addView(flag("wifi_lock", "Wi-Fi locks while the cockpit is on"))
        left.addView(flag("conn_dot", "Connections dot and CarPlay line on the cockpit"))
        left.addView(flag("tg_expire", "Telegram: drop waiting messages over 1 h (alerts, trip reports and GPX files wait until sent)"))
        left.addView(flag("live_retry", "Live Mini App: retry a failed send once"))
        left.addView(flag("selftest_auto", "Self-test after every start"))
        left.addView(flag("speech_levels", "Speech levels: safety cuts in, turns wait, chat drops after 8 s and waits out calls"))
        left.addView(flag("focus_burst", "Speech holds the music once per burst (400 ms after the last line)"))
        left.addView(flag("touch_asks", "A line within 2 s of a touch always speaks (no 60 s repeat rule)"))
        left.addView(flag("duck_watch", "Watch whether music ducks or pauses for speech"))
        left.addView(flag("music_pixel", "Telegram and Mini App music go to the Pixel"))
        left.addView(flag("art_fade", "Cover art crossfades on a new track", on = false))
        left.addView(flag("jank_watch", "Jank meter (Diagnostics)"))
        left.addView(flag("pixel_diag", "Pixel problems to HQ › System"))
        left.addView(flag("exit_reasons", "Why the car app last stopped, to HQ › System"))
        left.addView(flag("vision_objs", "Pixel Vision objects on the car (Vision paused after 0.5 s without them)"))
        left.addView(flag("captain_live", "Captain Live: keep your distance, the car ahead moving, bike or person close by"))
        left.addView(flag("live_view", "Live camera view from the Pixel, parked only (tap the card)"))
        left.addView(flag("vision_live", "Pixel Vision Live: 30 passes a second over UDP 7017 (off: the 15 Hz objs)", on = false))
        left.addView(flag("road_view", "Road View in flight (needs Vision Live; draws after its own self-test passes)", on = false))
        left.addView(flag("night_map", "Night map: dark Road map at night, satellite under a 35% shade, day pick kept", on = false))
        left.addView(flag("pixel_music", "Pixel music: the Pixel's player on the music card and the Now Playing panel (Music tile), controlled over the link", on = false))
        left.addView(flag("road_marks", "Voice marks: pothole, bump, rough road, dog here; remove that"))
        left.addView(flag("blend", "Blend: with music playing, Captain speaks over it without taking audio focus (the head unit would pause it)"))
        left.addView(flag("blend_duck", "Blend: the Pixel fades its music down while Captain speaks, and back"))
        left.addView(flag("jolt_log", "Jolt log: every Pixel bump and jolt with speed and g, sent with the trip GPX (for the speed bump threshold)"))
        left.addView(flag("my_roads", "My Roads: on roads driven 3+ days in 30, warn every known spot ahead once a trip", on = false))
        left.addView(flag("map_memory", "Map remembers the day and night Road/Satellite picks after a restart", on = false))
        // 1.1.7 self-learning, each off until green in the car.
        left.addView(flag("learn_bumps", "Speed bumps learn themselves: your bump marks set the jolt size, then bumps felt on 2 days warn", on = false))
        left.addView(flag("usual_speed", "Usual speed: \"You usually slow down ahead\" and \"faster than usual here\", from your drives", on = false))
        left.addView(flag("dest_guess", "Start-up guess: \"Office?\" from 3 or more trips at this weekday and time, yes sets the course", on = false))
        left.addView(flag("trip_review", "Trip review on the Pixel: Right or Wrong on each warning; 2 Wrongs drop a spot, a rule wrong half the time gets a higher bar", on = false))

        left.addView(label("Update", top = 20))
        left.addView(action("Check for update") { checkUpdate() })
        updateStatus = TextView(this).apply { setTextColor(getColor(R.color.text2)); textSize = 14f }
        left.addView(updateStatus)

        left.addView(label("Reset", top = 20))
        left.addView(action("Hard reset (hold)", color = R.color.alert) { toast("Hold to erase everything Aqua One stores.") }.apply {
            setOnLongClickListener { confirmReset(); true }
        })
        left.addView(action("Factory reset the player") { open(Intent(Settings.ACTION_SETTINGS)) })
        left.addView(TextView(this).apply {
            text = "In Settings: System › Reset options › Erase all data"
            setTextColor(getColor(R.color.text3))
            textSize = 13f
        })
        left.addView(TextView(this).apply {
            text = "Designed and built by IAMUVIN · iamuvin.com"
            setTextColor(getColor(R.color.text3))
            textSize = 13f
            setPadding(0, dp(28), 0, 0)
        })
        left.addView(TextView(this).apply { // Open-Meteo's non-commercial terms ask for this credit (SPEC.md › 0.9)
            text = "Weather data by Open-Meteo.com"
            setTextColor(getColor(R.color.text3))
            textSize = 13f
        })

        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        right.addView(label("Diagnostics"))
        right.addView(action("Run self-test") {
            if (MainActivity.runSelfTest { log(it) }) toast("Self-test running: about 10 s.") else toast("The cockpit isn't running.")
        })
        summary = TextView(this).apply {
            textSize = 13f
            setTextColor(getColor(R.color.text))
            fontFeatureSettings = "tnum"
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        right.addView(summary, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        logView = TextView(this).apply {
            textSize = 13f
            setTextColor(getColor(R.color.text2))
            setTextIsSelectable(true)
        }
        logScroll = ScrollView(this).apply {
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            addView(logView)
        }
        right.addView(logScroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            addView(ScrollView(this@SystemActivity).apply { addView(left) }, LinearLayout.LayoutParams(0, -1, 1f))
            addView(right, LinearLayout.LayoutParams(0, -1, 1.25f).apply { marginStart = dp(24) })
        }
        setContentView(row)
        startDiagnostics()
        takeBotToken()
    }

    /**
     * `adb shell am start -n com.iamuvin.copilot/.SystemActivity --es bot_token <token>`: saves the token to prefs
     * and starts linking (the /start code dialog). The token is never logged or shown, and is removed from the intent.
     */
    override fun onNewIntent(intent: Intent) { // a second am start while System is already open
        super.onNewIntent(intent)
        setIntent(intent)
        takeBotToken()
    }

    /** Keystore work off the main thread; the toast comes back to it. */
    private fun store(name: String, value: String, saved: String) = Thread {
        val ok = Vault.put(this, name, value)
        runOnUiThread { toast(if (ok) saved else "Couldn't save the key. Diagnostics › Secure store says why.") }
    }.start()

    private fun takeBotToken() {
        // `--es tomtom_key <key>`: the optional live-traffic key, provisioned like the bot token, never in the APK.
        intent.getStringExtra("tomtom_key")?.trim()?.let { k ->
            intent.removeExtra("tomtom_key")
            if (Regex("[A-Za-z0-9]{20,64}").matches(k)) store("tomtom_key", k, "Live traffic key saved.")
            else toast("That isn't a TomTom key.")
        }
        // `--es google_key <key>`: Google Routes (traffic in Sri Lanka), restricted in Google Cloud to this app's package + SHA-1.
        intent.getStringExtra("google_key")?.trim()?.let { k ->
            intent.removeExtra("google_key")
            if (Regex("AIza[0-9A-Za-z_-]{35}").matches(k)) store("google_key", k, "Google traffic key saved.")
            else toast("That isn't a Google API key.")
        }
        val token = intent.getStringExtra("bot_token")?.trim() ?: return
        intent.removeExtra("bot_token")
        if (!MainActivity.TOKEN.matches(token)) { toast("That isn't a bot token."); return }
        MainActivity.linkTelegram(this, token) { telegramButton.text = telegramLabel() }
    }

    override fun onStart() {
        super.onStart()
        telegramButton.text = telegramLabel()
        notifyButton.text = notifyLabel() // back from the settings screen
        notifyButton.setTextColor(getColor(if (notifyGranted()) R.color.text else R.color.signal))
        MainActivity.ownScreens++
        // System broadcast from the download provider, so it must be exported; finishUpdate() re-checks everything.
        registerReceiver(downloaded, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), RECEIVER_EXPORTED)
        finishUpdate()
    }

    override fun onDestroy() {
        stopDiagnostics()
        voiceTts?.shutdown()
        diagTts?.shutdown()
        super.onDestroy()
    }

    private lateinit var pixelButton: TextView
    private fun pixelLabel(): String {
        val p = MainActivity.prefs(this)
        return when {
            PixelLink.secret(this) == null -> "Link the Pixel"
            p.getBoolean("link_paired", false) -> "Pixel: paired (tap to pair again)"
            else -> "Pixel: scan the QR with the Pixel's camera"
        }
    }
    private var pairing = false

    /** A QR of a fresh 256-bit link secret (docs/LINK.md): the Pixel's camera opens it in Aqua One Link. Parked only. */
    private fun pixelAction() {
        if (MainActivity.kmh >= MainActivity.MOVING_KMH) { toast("Available when the car is stopped."); return }
        if (pairing) return // one pairing at a time: a second tap mid-way would show a QR for a secret already replaced
        pairing = true
        Thread { // Keystore work off the main thread
            val k = PixelLink.newPairing(this)
            runOnUiThread { pairing = false; if (!isFinishing && !isDestroyed) showPairing(k?.let(PixelLink::deepLink), k?.let { PixelLink.fingerprint(java.util.Base64.getUrlDecoder().decode(it)) }.orEmpty()) }
        }.start()
    }

    private fun showPairing(link: String?, code: String) {
        pixelButton.text = pixelLabel()
        if (link == null) { toast("Couldn't make a pairing key. The old pairing is removed. Diagnostics › Secure store says why."); return }
        val img = android.widget.ImageView(this).apply {
            setImageBitmap(MainActivity.qrBitmap(link, 360)); setPadding(24, 24, 24, 24); setBackgroundColor(0xFFFFFFFF.toInt())
            contentDescription = "Pairing QR code for Aqua One Link"
        }
        AlertDialog.Builder(this, R.style.AquaDialog).setTitle("Pair the Pixel")
            .setMessage("Join the car to the Pixel's hotspot, then point the Pixel's camera at this code and confirm in Aqua One Link. Car code $code: the Pixel shows the same code. Show it only in the car: the QR is the key.")
            .setView(img).setPositiveButton("Done") { _, _ -> pixelButton.text = pixelLabel() }.create().apply {
                window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) // no screenshot, recording or recents snapshot of the key
                show()
            }
    }

    private fun telegramLabel() = when {
        Telegram.linked(this) -> "Telegram: linked to ${Telegram.linkedName(this) ?: "you"} (hold to unlink)"
        Telegram.token(this) != null -> "Telegram: waiting for /start and the code"
        else -> "Link Telegram"
    }

    private fun notifyGranted() =
        packageName in Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()

    private fun notifyLabel() =
        if (notifyGranted()) "Music and next-turn access: granted" else "Music and next-turn access: missing, tap to allow"

    /** Paste the @BotFather token once; then /start from your own account links the chat. */
    private fun telegramAction() {
        if (MainActivity.kmh >= MainActivity.MOVING_KMH) { toast("Available when the car is stopped."); return }
        val field = android.widget.EditText(this).apply {
            hint = "Bot token from @BotFather"
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            MainActivity.clipboardToken(this@SystemActivity)?.let { setText(it) } // copied from @BotFather: no typing
        }
        val pad = dp(24)
        val box = LinearLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(field, LinearLayout.LayoutParams(-1, -2)) }
        AlertDialog.Builder(this, R.style.AquaDialog)
            .setTitle("Link Telegram")
            .setMessage("Copy the token from @BotFather in Telegram (Get the bot token, below) and it fills in here. The next screen shows a code to send the bot.")
            .setView(box)
            .setPositiveButton("Link") { _, _ ->
                MainActivity.linkTelegram(this, field.text.toString().trim()) { telegramButton.text = telegramLabel() }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Opens @BotFather in the Telegram app, or Telegram's Play listing to install it first. */
    private fun botFather() {
        if (MainActivity.kmh >= MainActivity.MOVING_KMH) { toast("Available when the car is stopped."); return }
        val tg = "org.telegram.messenger"
        val installed = packageManager.getLaunchIntentForPackage(tg) != null
        val i = if (installed) Intent(Intent.ACTION_VIEW, Uri.parse("tg://resolve?domain=BotFather"))
        else Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$tg"))
        if (!installed) toast("Install Telegram, sign in, open @BotFather, send /mybots, pick the bot, API Token, Copy.")
        try { startActivity(i) } catch (e: Exception) { open(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$tg"))) }
    }

    /** Each tap moves to the next offline en-GB voice, saves it and plays a sample line. */
    private fun nextVoice() {
        val t = voiceTts ?: run {
            voiceTts = TextToSpeech(this) { if (it == TextToSpeech.SUCCESS) nextVoice() }
            return
        }
        val vs = MainActivity.gbVoices(t)
        if (vs.isEmpty()) { toast("No offline English (UK) voice. Download it in Speech Services by Google."); return }
        val p = MainActivity.prefs(this)
        val saved = vs.indexOfFirst { it.name == p.getString("voice", null) }
        val v = if (saved < 0) vs[0] else vs[(saved + 1) % vs.size]
        p.edit().putString("voice", v.name).apply()
        t.voice = v
        t.setSpeechRate(0.95f)
        // Same channel as the co-pilot: media reaches the amplifier on this head unit (the assistant channel did not).
        t.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
        voiceButton.text = "Co-pilot voice ${vs.indexOf(v) + 1} of ${vs.size}${if (v.name in MainActivity.FEMALE_GB) ", female" else ""}"
        t.speak("Hello, I'm ${MainActivity.callSign(this)}. In 200 metres, turn left.", TextToSpeech.QUEUE_FLUSH, null, "sample")
    }

    private fun langLabel() = "Captain language: " + if (MainActivity.prefs(this).getString("lang", "en") == "si") "Sinhala" else "English"

    /**
     * Each tap flips English and Sinhala (0.11: Sinhala for the fixed safety lines, Sinhala.kt). Sinhala needs the
     * player's Sinhala TTS voice; without one it says so and stays English.
     */
    private fun nextLang() {
        val t = voiceTts ?: run {
            voiceTts = TextToSpeech(this) { if (it == TextToSpeech.SUCCESS) nextLang() }
            return
        }
        val p = MainActivity.prefs(this)
        val si = Locale.forLanguageTag("si-LK")
        val want = if (p.getString("lang", "en") == "si") "en" else "si"
        t.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
        if (want == "si" && t.isLanguageAvailable(si) < TextToSpeech.LANG_AVAILABLE) {
            p.edit().putString("lang", "en").apply()
            MainActivity.applyVoice(t, this)
            t.speak("Sinhala voice not installed on the player.", TextToSpeech.QUEUE_FLUSH, null, "lang")
        } else {
            p.edit().putString("lang", want).apply()
            if (want == "si") { t.setLanguage(si); t.speak(Sinhala.of(Sinhala.SEAT_BELT), TextToSpeech.QUEUE_FLUSH, null, "lang") }
            else { MainActivity.applyVoice(t, this); t.speak("Captain speaks English.", TextToSpeech.QUEUE_FLUSH, null, "lang") }
        }
        langButton.text = langLabel()
    }

    // Diagnostics run from open until System is closed, so they keep logging while CarPlay covers the screen.
    override fun onStop() {
        MainActivity.ownScreens--
        unregisterReceiver(downloaded)
        super.onStop()
    }


    // ---- UI helpers ---------------------------------------------------------------------------

    private fun label(s: String, top: Int = 0) = TextView(this).apply {
        text = s
        isAllCaps = true
        letterSpacing = 0.18f
        textSize = 12f
        typeface = resources.getFont(R.font.exo2_500)
        setTextColor(getColor(R.color.text3))
        setPadding(0, dp(top), 0, dp(4))
    }

    private fun action(s: String, color: Int = R.color.text, onClick: () -> Unit) = TextView(this).apply {
        text = s
        textSize = 18f
        typeface = resources.getFont(R.font.exo2_500)
        setTextColor(getColor(color))
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(64)
        setPadding(dp(20), 0, dp(16), 0)
        setBackgroundResource(R.drawable.bg_tile)
        // iOS Settings row: glass, a quiet chevron at the end
        setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, getDrawable(R.drawable.ic_chevron)?.mutate()?.apply { setTint(getColor(R.color.text3)) }, null)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    /** An on/off switch row for a pref that defaults to [on]. */
    private fun flag(key: String, what: String, on: Boolean = true): TextView {
        val p = MainActivity.prefs(this)
        fun shown() = "$what: " + if (p.getBoolean(key, on)) "on" else "off"
        return action(shown()) {}.apply { setOnClickListener { p.edit().putBoolean(key, !p.getBoolean(key, on)).apply(); text = shown() } }
    }

    private fun note(s: String) = TextView(this).apply {
        text = s
        setTextColor(getColor(R.color.text3))
        textSize = 13f
        setPadding(dp(4), dp(6), dp(4), 0)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun open(i: Intent) {
        try { startActivity(i) } catch (e: Exception) { toast("This player doesn't offer that screen.") }
    }

    // ---- Diagnostics --------------------------------------------------------------------------

    private fun log(s: String) {
        val line = "${stamp.format(Date())}  $s"
        if (BuildConfig.DEBUG) Log.d(MainActivity.TAG, "diag $line") // release keeps settings values on screen only
        ui.post {
            logView.append(line + "\n")
            logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun startDiagnostics() {
        running = true
        val m = resources.displayMetrics
        log("Display ${m.widthPixels}×${m.heightPixels} px, ${m.densityDpi} dpi (density ${m.density})")
        if (Build.VERSION.SDK_INT >= 30) windowManager.maximumWindowMetrics.bounds.let { log("Real screen ${it.width()}×${it.height()} px") }
        log("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
        fun granted(p: String) = if (checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED) "granted" else "missing"
        log("Location ${granted(Manifest.permission.ACCESS_FINE_LOCATION)}, microphone ${granted(Manifest.permission.RECORD_AUDIO)}")
        log("Notification access ${if (notifyGranted()) "granted" else "missing"}, overlay ${if (Settings.canDrawOverlays(this)) "granted" else "missing"}")
        log("Offline voice (Vosk): ${Ears.state}")
        Logbook.gpsLogTail(this, 8).forEach { log("gps.log $it") }
        java.io.File(filesDir, "starts.log").takeIf { it.exists() }?.readLines()?.forEach { log("start $it") } // the last 20 key-ons
        diagTts?.shutdown()
        diagTts = TextToSpeech(this) { status ->
            val t = diagTts ?: return@TextToSpeech
            if (status == TextToSpeech.SUCCESS) {
                val offline = MainActivity.gbVoices(t)
                val female = offline.firstOrNull { it.name in MainActivity.FEMALE_GB }
                ui.post {
                    offlineVoice.text = if (female != null) "Offline voice: ready, female en-GB (${female.name.removePrefix("en-gb-x-").removeSuffix("-local")})"
                    else "Offline voice: tap to install English (UK)"
                    offlineVoice.setTextColor(getColor(if (female != null) R.color.text else R.color.signal))
                }
                log("TTS engine ${t.defaultEngine}, offline en-GB voices: ${offline.joinToString { it.name }.ifEmpty { "none" }}")
                // Debug only: one sample per voice in cache/, to check pitch (which voices are female) off-device.
                if (BuildConfig.DEBUG) offline.forEach { v ->
                    t.voice = v
                    t.synthesizeToFile("Good morning. All systems go. Cleared for departure.", null, File(cacheDir, "voice-${v.name}.wav"), v.name)
                }
            } else log("TTS engine failed to start ($status)")
        }
        try {
            val bt = getSystemService(BluetoothManager::class.java)?.adapter
            if (bt == null) log("Bluetooth adapter: absent")
            else log("Bluetooth adapter: present, ${if (bt.isEnabled) "on" else "off"}, paired: ${bt.bondedDevices.orEmpty().joinToString { it.name ?: it.address }.ifEmpty { "none" }}")
        } catch (e: SecurityException) {
            log("Bluetooth: permission denied ($e)")
        }
        log("Phone link app: ${MainActivity.findPhoneLink(packageManager)?.loadLabel(packageManager) ?: "none found"}")
        log("Night bit: ${nightBit()}")

        watch(Settings.System.CONTENT_URI, "system") { Settings.System.getString(contentResolver, it) }
        watch(Settings.Global.CONTENT_URI, "global") { Settings.Global.getString(contentResolver, it) }
        watch(Settings.Secure.CONTENT_URI, "secure") { Settings.Secure.getString(contentResolver, it) }

        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_CONFIGURATION_CHANGED)
        }
        registerReceiver(events, f)
        Thread(::pollProps).start()
        watchUnderCarPlay()
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
            getSystemService(LocationManager::class.java).registerGnssStatusCallback(gnss, ui)
        ui.post(refreshSummary)
        log("Watching settings, properties, keys and broadcasts…")
    }

    private fun stopDiagnostics() {
        running = false
        ui.removeCallbacks(refreshSummary)
        getSystemService(LocationManager::class.java).unregisterGnssStatusCallback(gnss)
        CarListener.diag = null
        net?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
        net = null
        audioCb?.let { getSystemService(AudioManager::class.java).unregisterAudioPlaybackCallback(it) }
        audioCb = null
        observers.forEach { contentResolver.unregisterContentObserver(it) }
        observers.clear()
        try { unregisterReceiver(events) } catch (e: IllegalArgumentException) { /* never registered */ }
    }

    // ---- Summary: one card with every check, so one photo of the screen shows them all ----------

    private val gnss = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            satsInView = status.satelliteCount
            satsUsed = (0 until status.satelliteCount).count { status.usedInFix(it) }
        }
    }

    private val refreshSummary = object : Runnable {
        override fun run() {
            summary.text = summaryText()
            ui.postDelayed(this, 1000)
        }
    }

    /** Stored but not readable (not loaded yet after a start, or the Keystore refused) shows as such, not passed off as on. */
    private fun key(name: String) = when { !Vault.has(this, name) -> "off (no key)"; Vault.get(this, name) == null -> "off (can't read it)"; else -> "on" }

    private fun summaryText(): String {
        val lm = getSystemService(LocationManager::class.java)
        fun on(p: String) = try { if (lm.isProviderEnabled(p)) "on" else "off" } catch (e: Exception) { "absent" }
        val sats = if (satsInView < 0) "no GNSS status yet" else "$satsInView in view, $satsUsed used in fix"
        val recognisers = services(Intent(RecognitionService.SERVICE_INTERFACE)).ifEmpty { "none" }
        val lights = Settings.System.getString(contentResolver, MainActivity.LIGHTS_KEY)
        val gms = try { packageInfo("com.google.android.gms").versionName ?: "?" }
            catch (e: PackageManager.NameNotFoundException) { "not installed" }
        return listOf(
            "GPS provider ${on(LocationManager.GPS_PROVIDER)}, network provider ${on(LocationManager.NETWORK_PROVIDER)}",
            "Satellites: $sats",
            "Last fix: gps ${fixAge(lm, LocationManager.GPS_PROVIDER)}, network ${fixAge(lm, LocationManager.NETWORK_PROVIDER)}",
            "Speech services: $recognisers",
            "voice_recognition_service: ${Settings.Secure.getString(contentResolver, "voice_recognition_service") ?: "(not set)"}",
            "Voice: ${MainActivity.voiceState}",
            "Sound: ${MainActivity.soundState}",
            "Speed sources: ${MainActivity.speedSources.joinToString().ifEmpty { "not started" }}",
            "Speed readings: ${MainActivity.speedSeen}",
            "Car speed: CAN/head unit ${CarSpeed.canState}; OBD ${CarSpeed.obdState}",
            "GPS signal: ${MainActivity.gpsSignal} (30+ dB-Hz is good; under 25 with 0 used: antenna weak, loose or covered)",
            "Internet: ${MainActivity.netRoute} · Telegram " + (Telegram.lastContactAt.takeIf { it > 0 }
                ?.let { "reached ${(System.currentTimeMillis() - it) / 1000} s ago" } ?: "not reached yet"),
            "Live Mini App (Supabase, encrypted): ${Live.state}",
            "Live last sent: " + (Live.sentWall.takeIf { it > 0 }?.let { "${stamp.format(Date(it))}, ${Live.lastResult}" } ?: "not yet"),
            "Pixel link: ${PixelLink.state}",
            "Connections: ${MainActivity.connections}",
            "Wi-Fi lock: ${MainActivity.wifiLock}",
            "Music during speech: ${MainActivity.musicDuck}",
            "Jank: ${MainActivity.jankLine}",
            "Vision: ${MainActivity.visionLine}",
            "Road View: ${MainActivity.roadState}",
            "Secure store: " + Vault.NAMES.joinToString { "$it ${key(it)}" } + " (can't read it for minutes on end: System › Hard reset (hold) clears the store and every setting)",
            "Road: " + (Roads.road?.let { r -> listOfNotNull(r.name, r.ref, r.limit?.let { "limit $it" }).joinToString(" · ").ifEmpty { "no named road" } } ?: "not looked up yet") +
                ", TomTom " + key("tomtom_key") + ", Google traffic " + key("google_key"),
            "Offline voice (Vosk): ${Ears.state}",
            "Microphone ${if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) "granted" else "missing"}",
            "Headlights ${MainActivity.LIGHTS_KEY}: ${lights ?: "(missing)"}${when (lights) { "1" -> " (on)"; "0" -> " (off)"; else -> "" }}",
            "Notification access ${if (notifyGranted()) "granted" else "missing"}",
            "Play services $gms",
            "Aqua One ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        ).plus(MainActivity.selfTestLines).joinToString("\n")
    }

    private fun fixAge(lm: LocationManager, provider: String): String {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return "no permission"
        val l = try { lm.getLastKnownLocation(provider) } catch (e: Exception) { null } ?: return "never"
        return "${(System.currentTimeMillis() - l.time) / 1000L} s ago" // wall clock: emulator fixes carry odd elapsed times
    }

    private fun services(i: Intent): String {
        val found = if (Build.VERSION.SDK_INT >= 33) packageManager.queryIntentServices(i, PackageManager.ResolveInfoFlags.of(0))
        else @Suppress("DEPRECATION") packageManager.queryIntentServices(i, 0)
        return found.joinToString { it.serviceInfo.packageName }
    }

    private fun packageInfo(pkg: String) = if (Build.VERSION.SDK_INT >= 33) packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
        else @Suppress("DEPRECATION") packageManager.getPackageInfo(pkg, 0)

    private var net: ConnectivityManager.NetworkCallback? = null
    private var audioCb: AudioManager.AudioPlaybackCallback? = null

    /**
     * What CarPlay changes on this player: internet, audio streams, and what the phone-link app exposes
     * (notifications, media session). Other apps' notifications log the package only, never their text.
     */
    private fun watchUnderCarPlay() {
        val link = MainActivity.findPhoneLink(packageManager)?.activityInfo?.packageName
        CarListener.diag = { pkg, title, ongoing ->
            log("notification $pkg${if (ongoing) " (ongoing)" else ""}${if (pkg == link && title != null) ": $title" else ""}")
        }
        val cm = getSystemService(ConnectivityManager::class.java)
        net = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
                val kind = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "bluetooth"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                    else -> "other"
                }
                log("network $kind, internet ${if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) "yes" else "no"}")
            }
            override fun onLost(n: Network) = log("network lost")
        }.also { cm.registerDefaultNetworkCallback(it) }
        audioCb = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                log("audio playing: ${configs.joinToString { "usage ${it.audioAttributes.usage}" }.ifEmpty { "none" }}")
            }
        }.also { getSystemService(AudioManager::class.java).registerAudioPlaybackCallback(it, ui) }
        try {
            val msm = getSystemService(android.media.session.MediaSessionManager::class.java)
            val sessions = msm.getActiveSessions(android.content.ComponentName(this, CarListener::class.java))
            log("media sessions: ${sessions.joinToString { it.packageName }.ifEmpty { "none" }}")
        } catch (e: SecurityException) {
            log("media sessions: needs music and next-turn access")
        }
    }

    private fun watch(uri: Uri, table: String, read: (String) -> String?) {
        val o = object : ContentObserver(ui) {
            override fun onChange(selfChange: Boolean, changed: Uri?) {
                val key = changed?.lastPathSegment ?: return
                val value = try { read(key) } catch (e: SecurityException) { "(protected)" }
                log("settings $table/$key = $value")
            }
        }
        contentResolver.registerContentObserver(uri, true, o)
        observers += o
    }

    private val propLine = Regex("""^\[(.+?)]: \[(.*)]$""")

    private fun props(): Map<String, String> = try {
        val p = Runtime.getRuntime().exec("getprop")
        val map = p.inputStream.bufferedReader().useLines { lines ->
            lines.mapNotNull { propLine.find(it)?.destructured?.let { (k, v) -> k to v } }.toMap()
        }
        p.destroy()
        map
    } catch (e: Exception) {
        emptyMap()
    }

    private fun pollProps() {
        var last = props()
        log("getprop: ${last.size} properties, polling every 1.5 s")
        while (running) {
            Thread.sleep(1500)
            val now = props()
            if (now.isEmpty()) continue
            for ((k, v) in now) if (last[k] != v) log("prop $k = $v")
            for (k in last.keys - now.keys) log("prop $k removed")
            last = now
        }
    }

    private fun nightBit() = if (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) "night" else "day"

    private val events = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val extra = when (i.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val dev: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
                        i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    else @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    try { " ${dev?.name ?: dev?.address}" } catch (e: SecurityException) { "" }
                }
                Intent.ACTION_CONFIGURATION_CHANGED -> " uiMode ${nightBit()}"
                else -> ""
            }
            log("broadcast ${i.action?.substringAfterLast('.')}$extra")
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN)
            log("key ${KeyEvent.keyCodeToString(event.keyCode)} scan ${event.scanCode}")
        return super.dispatchKeyEvent(event)
    }

    // ---- Self-update from GitHub Releases ---------------------------------------------------------
    // The pending download lives in prefs, so leaving System mid-download doesn't lose it.

    private fun checkUpdate() {
        if (!packageManager.canRequestPackageInstalls()) {
            // Granting this on Android 11 restarts the app, so ask before downloading, not after.
            updateStatus.text = "Allow updates to install, then check again."
            open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        updateStatus.text = "Checking…"
        Thread {
            val msg = try {
                val c = URL("$RELEASES/version.json").openConnection() as HttpURLConnection
                c.connectTimeout = 3000
                c.readTimeout = 3000
                val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                val code = j.getInt("versionCode")
                if (code <= BuildConfig.VERSION_CODE) "Up to date (${BuildConfig.VERSION_NAME})."
                else {
                    val sha = j.getString("sha256").lowercase(Locale.ROOT)
                    runOnUiThread { download(code, sha) }
                    Telegram.send(this, "Updating to ${j.optString("versionName", "$code")} from ${BuildConfig.VERSION_NAME}.", "System")
                    "Downloading ${j.optString("versionName", "$code")}…"
                }
            } catch (e: Exception) {
                Log.i(MainActivity.TAG, "update check: $e")
                "No connection to the update server right now."
            }
            runOnUiThread { updateStatus.text = msg }
        }.start()
    }

    private fun download(code: Int, sha: String) {
        // Versioned name: a CDN-cached copy of an older APK can never answer for this version.
        // Clear any old copy so DownloadManager doesn't rename the new one beside it.
        File(getExternalFilesDir(null), "aqua-one-$code.apk").delete()
        val id = getSystemService(DownloadManager::class.java).enqueue(
            DownloadManager.Request(Uri.parse("$RELEASES/aqua-one-$code.apk"))
                .setTitle("Aqua One update")
                .setMimeType(APK)
                .setDestinationInExternalFilesDir(this, null, "aqua-one-$code.apk"))
        MainActivity.prefs(this).edit().putLong("upd_id", id).putString("upd_sha", sha).putInt("upd_code", code).apply()
    }

    private val downloaded = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1) == MainActivity.prefs(c).getLong("upd_id", -1)) finishUpdate()
        }
    }

    /** Runs on the completion broadcast, and on every visit in case it finished while System was closed. */
    private fun finishUpdate() {
        val p = MainActivity.prefs(this)
        val id = p.getLong("upd_id", -1)
        if (id < 0) return
        val dm = getSystemService(DownloadManager::class.java)
        // The broadcast can be spoofed; trust DownloadManager's own status, then the file itself.
        var local: String? = null
        val status = dm.query(DownloadManager.Query().setFilterById(id)).use {
            if (!it.moveToFirst()) return@use DownloadManager.STATUS_FAILED
            local = it.getString(it.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
            it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
        }
        if (status != DownloadManager.STATUS_SUCCESSFUL && status != DownloadManager.STATUS_FAILED) return // still running
        val code = p.getInt("upd_code", 0)
        val sha = p.getString("upd_sha", "").orEmpty()
        p.edit().remove("upd_id").remove("upd_sha").remove("upd_code").apply()
        if (status == DownloadManager.STATUS_FAILED) { updateStatus.text = "Download didn't finish. Check again on Wi-Fi."; return }
        // Verify the exact file DownloadManager wrote for this id, the same one its URI hands the installer.
        val file = local?.let { Uri.parse(it).path }?.let(::File)
        Thread {
            val ok = file != null && try { sha256(file) == sha && isAquaOne(file, code) } catch (e: Exception) { false }
            runOnUiThread {
                if (!ok) {
                    file?.delete()
                    updateStatus.text = "Download didn't verify. Not installed."
                    Telegram.send(this, "Update $code didn't verify and wasn't installed.", "System")
                    return@runOnUiThread
                }
                updateStatus.text = "Installing…"
                open(Intent(Intent.ACTION_VIEW).setDataAndType(dm.getUriForDownloadedFile(id), APK)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }.start()
    }

    /** The hash proves the bytes arrived intact; this proves they are Aqua One at the promised version. */
    private fun isAquaOne(file: File, code: Int): Boolean {
        val pm = packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) pm.getPackageArchiveInfo(file.path, PackageManager.PackageInfoFlags.of(0))
        else @Suppress("DEPRECATION") pm.getPackageArchiveInfo(file.path, 0)
        val v = if (Build.VERSION.SDK_INT >= 28) info?.longVersionCode else @Suppress("DEPRECATION") info?.versionCode?.toLong()
        return info?.packageName == packageName && v == code.toLong()
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { s ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    // ---- Hard reset ---------------------------------------------------------------------------

    private fun confirmReset() {
        AlertDialog.Builder(this, R.style.AquaDialog)
            .setTitle("Erase Aqua One?")
            .setMessage("Name, plate, home and every setting are erased. Aqua One restarts as on first install.")
            .setPositiveButton("Erase") { _, _ -> getSystemService(ActivityManager::class.java).clearApplicationUserData() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    companion object {
        // GitHub Releases: "latest" always points at the newest release's version.json and APKs.
        private const val RELEASES = "https://github.com/uvindev/aqua-one/releases/latest/download"
        private const val APK = "application/vnd.android.package-archive"
    }
}
