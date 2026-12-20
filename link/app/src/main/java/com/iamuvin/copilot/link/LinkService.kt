package com.iamuvin.copilot.link

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.CalendarContract
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The Pixel side of docs/LINK.md (v3): a ServerSocket on 7014, bound to the hotspot's address only, for one player
 * at a time. Location, sensors and the wake lock run only while a player is connected (battery). Type location,
 * plus microphone when MainActivity starts it: Android won't start a microphone service from BOOT_COMPLETED, so
 * after a reboot listen answers null until Uvin opens the app once.
 */
class LinkService : Service(), LocationListener, SensorEventListener {

    /**
     * One connected socket: plain lines until [seal], then every line sealed with the session key. Writes come from
     * several threads, so the send counter and the write share one lock: the car checks the counter's order.
     */
    private inner class Player(val s: Socket) {
        private val out: OutputStream by lazy { s.getOutputStream() } // lazy: constructing can't throw and strand the handshake slot
        val inp: InputStream by lazy { s.getInputStream().buffered() }
        private var key: ByteArray? = null
        private var sent = 0L
        private var got = 0L // the reader thread only

        fun seal(k: ByteArray) = synchronized(out) { key = k }

        fun write(line: String) = synchronized(out) {
            val k = key
            val wire = if (k == null) line else Wire.seal(k, Wire.TO_CAR, ++sent, line.removeSuffix("\n")) + "\n"
            out.write(wire.toByteArray()); out.flush()
        }

        /** The next line, opened once sealed, or null at the end. A bad seal throws: the caller drops the player. */
        fun read(): String? {
            val line = Wire.readLine(inp) ?: return null
            val k = synchronized(out) { key } ?: return line
            return Wire.open(k, Wire.FROM_CAR, ++got, line) ?: throw IOException("bad seal")
        }

        fun close() = try { s.close() } catch (e: IOException) { }
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var ioThread: HandlerThread
    private lateinit var io: Handler // sensor, location and battery callbacks, and every queued write
    private var serving = false // main thread
    @Volatile private var server: ServerSocket? = null
    private val lockout = Lockout()
    private val handshaking = AtomicBoolean(false) // at most one unauthenticated socket
    @Volatile private var stopped = false
    // Re-pairing (PairActivity) drops the player and voids handshakes in flight (pairing). Held here: prefs keep only a
    // weak reference to a listener. Locked with the install in session, so a stale handshake can't slip in between.
    private val repaired = SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
        if (k == "w_$K_PAIR") synchronized(this) { pairing++; player?.close() }
    }
    @Volatile private var pairing = 0 // written under synchronized(this)
    @Volatile private var player: Player? = null
    private var wake: PowerManager.WakeLock? = null
    private var recognizer: SpeechRecognizer? = null

    // io-thread state, reset on every connect.
    private var grav: FloatArray? = null
    private val lastImu = HashMap<String, Long>()
    private var lastBaro = 0L
    private var lastBat = 0L
    private var batSent = ""
    private var placeAt = 0L
    private var placeLoc: Location? = null
    private var placeSent: String? = null
    private var nextSent: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ioThread = HandlerThread("link-io").apply { start() }
        io = Handler(ioThread.looper)
        prefs(this).registerOnSharedPreferenceChangeListener(repaired)
        Thread({ Vault.migrate(this) }, "link-vault").start() // Keystore can be slow: off the main thread
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Link", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Aqua One Link")
            .setContentText("Ready for the car on port $PORT.")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        // Microphone only from the app in the foreground (MainActivity); boot and sticky restarts get location only.
        val loc = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        val mic = intent?.getBooleanExtra(EXTRA_MIC, false) == true &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val types = if (mic) intArrayOf(loc or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, loc) else intArrayOf(loc)
        val started = types.any { t ->
            try { startForeground(ID, n, t); true } catch (e: Exception) {
                Log.w(TAG, "link foreground refused: ${e.javaClass.simpleName}") // location not granted yet
                false
            }
        }
        if (!started) { stopSelf(); return START_NOT_STICKY }
        if (!serving) { serving = true; Thread(::serve, "link-accept").start() }
        running = true
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        synchronized(this) { stopped = true } // with the hand-back in session(): no player installed after this
        prefs(this).unregisterOnSharedPreferenceChangeListener(repaired)
        try { server?.close() } catch (e: IOException) { }
        player?.close()
        io.post(::stopSensors)
        ioThread.quitSafely()
        main.post { recognizer?.destroy(); recognizer = null }
        super.onDestroy()
    }

    /**
     * Listens on the hotspot's address only, never 0.0.0.0. No hotspot: look again every 10 s. Accept wakes every
     * 10 s too, so a hotspot that goes away or comes back on a new subnet gets a fresh socket.
     */
    private fun serve() {
        while (!stopped) {
            val addr = hotspotAddress()
            if (addr == null) { Thread.sleep(10_000); continue }
            try {
                ServerSocket(PORT, 50, addr).use { ss ->
                    server = ss
                    ss.soTimeout = 10_000
                    var checked = SystemClock.elapsedRealtime()
                    while (!stopped) {
                        val s = try { ss.accept() } catch (e: SocketTimeoutException) { null }
                        // Every 10 s however accept returned: a stream of connections can't pin a stale address.
                        val now = SystemClock.elapsedRealtime()
                        if (s == null || now - checked >= 10_000) {
                            checked = now
                            if (hotspotAddress() != addr) { s?.close(); break }
                        }
                        if (s == null) continue
                        // A peer at one of the Pixel's own addresses is another app on this phone, not the car: refuse it
                        // uncounted, so it can't trip the lockout. Any own address, since it may bind its socket to one first.
                        if (try { NetworkInterface.getByInetAddress(s.inetAddress) != null } catch (e: IOException) { true }) {
                            s.close(); continue
                        }
                        // One handshake at a time, so parallel sockets can't multiply the guesses per lockout window.
                        if (lockout.locked(SystemClock.elapsedRealtime()) || !handshaking.compareAndSet(false, true)) {
                            s.close(); continue
                        }
                        Thread({ session(s) }, "link-player").start()
                    }
                }
            } catch (e: IOException) {
                Log.i(TAG, "link server closed: ${e.javaClass.simpleName}")
                if (!stopped) Thread.sleep(10_000) // the address went away between the lookup and the bind
            } finally {
                server = null
            }
        }
    }

    /**
     * The hotspot's IPv4 address, by exclusion: an up interface, not loopback, point-to-point, Wi-Fi Direct (p2p*) or
     * Wi-Fi Aware (aware*), with a site-local address that isn't on any ConnectivityManager network (cellular, a Wi-Fi the
     * Pixel joined, a VPN's underlying Wi-Fi); the tethered hotspot isn't one. [UNVERIFIED on the 8a]: the log names the
     * interface it picked.
     */
    private fun hotspotAddress(): Inet4Address? {
        val cm = getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION") // allNetworks: the callback API can't give every network synchronously
        val own = cm.allNetworks.flatMap { cm.getLinkProperties(it)?.linkAddresses.orEmpty() }.map { it.address }
        val nics = try { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() } catch (e: SocketException) { emptyList() }
        // ponytail: the first match wins; if USB or Bluetooth tethering is also on, it may pick that one instead.
        for (nic in nics) {
            if (nic.name.startsWith("p2p") || nic.name.startsWith("aware")) continue // a nearby peer's group, not the car's hotspot
            // point-to-point: cellular (IMS too) and VPNs. The flags ioctl throws if the interface vanished since the listing.
            val skip = try { !nic.isUp || nic.isLoopback || nic.isPointToPoint } catch (e: SocketException) { true }
            if (skip) continue
            val a = nic.inetAddresses.toList().filterIsInstance<Inet4Address>().firstOrNull { it.isSiteLocalAddress && it !in own } ?: continue
            if (a != lastHotspot) { lastHotspot = a; Log.i(TAG, "link: listening on ${nic.name}") } // the name, not the address
            return a
        }
        if (lastHotspot != null) { lastHotspot = null; Log.i(TAG, "link: no hotspot interface, not listening") }
        return null
    }
    private var lastHotspot: Inet4Address? = null // the accept thread only

    /**
     * docs/LINK.md v3: the Pixel proves it holds the pairing secret first, then the car does; then the session is
     * sealed. Every handshake that doesn't end in ok counts toward the lockout.
     */
    private fun handshake(p: Player): Boolean {
        val kill = Runnable { p.close() } // a total deadline: a byte every 29 s can't hold the one handshake slot
        // postDelayed counts uptime, which stops in suspend: keep the CPU awake so the 5 s are wall-clock seconds.
        val awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aqua:handshake")
            .apply { setReferenceCounted(false); acquire(6_000) } // not counted: release after the timeout doesn't throw
        main.postDelayed(kill, 5000)
        var ok = false
        try {
            p.s.soTimeout = 30_000 // pings come every 10 s; a silent client can't hold the slot
            val hello = p.read()?.let { parse(it) }
            val nCar = hello?.optString("n").orEmpty()
            val secret = Vault.get(this, K_PAIR)
            if (hello?.optString("t") != "hello" || hello.optInt("v") != 3 || !Wire.nonceOk(nCar) || secret?.size != 32) {
                Log.i(TAG, "link: bad hello")
                p.write(Wire.line("t" to "bad"))
                return false
            }
            val nPixel = Wire.nonce()
            p.write(Wire.line("t" to "chal", "n" to nPixel, "mac" to Wire.mac(secret, "pixel", nCar, nPixel)))
            val auth = p.read()?.let { parse(it) }
            val given = auth?.takeIf { it.optString("t") == "auth" }?.optString("mac").orEmpty()
            if (lockout.locked(SystemClock.elapsedRealtime())) return false // locked meanwhile: no comparison at all
            if (!Wire.same(given, Wire.mac(secret, "player", nCar, nPixel))) {
                Log.i(TAG, "link: bad proof")
                p.write(Wire.line("t" to "bad"))
                return false
            }
            p.write(Wire.line("t" to "ok", "v" to 3, "device" to "Pixel 8a"))
            p.seal(Wire.sessionKey(secret, nCar, nPixel))
            ok = true
            return true
        } finally {
            if (ok) lockout.good() else lockout.bad(SystemClock.elapsedRealtime())
            main.removeCallbacks(kill)
            awake.release()
            handshaking.set(false)
        }
    }

    /** One connection: the handshake first, then messages until it closes or goes quiet for 30 s. */
    private fun session(s: Socket) {
        val p = Player(s)
        try {
            val gen = pairing // before the handshake reads the secret: a re-pair meanwhile voids it
            if (!handshake(p)) return
            // A paired player replaces the old one; an unpaired connection never kicks it. Locked with the hand-back below.
            val old = synchronized(this) {
                if (pairing != gen || stopped) { Log.i(TAG, "link: re-paired or stopped during the handshake"); return }
                player.also { player = p; connected = true; io.post(::startSensors) }
            }
            old?.close()
            Log.i(TAG, "link: player connected")
            sendToken(p)
            while (true) {
                val m = parse(p.read() ?: break) ?: continue
                when (m.optString("t")) {
                    "ping" -> p.write(Wire.line("t" to "pong"))
                    "listen" -> main.post(::listen)
                    "ask" -> ask(m)
                } // unknown types are ignored (LINK.md)
            }
        } catch (e: IOException) {
            Log.i(TAG, "link: player gone (${e.javaClass.simpleName})")
        } finally {
            p.close()
            synchronized(this) { if (player === p) { player = null; connected = false; io.post(::stopSensors) } }
        }
    }

    /** Peer input, before and after auth. Throwable: org.json recurses, so deep nesting is a StackOverflowError. */
    private fun parse(line: String) = if (!Wire.shallow(line)) null else try { JSONObject(line) } catch (e: Throwable) { null }

    /** Queued on the io thread: never a socket write on the main thread. A failed write drops the player. */
    private fun send(line: String) = io.post {
        val p = player ?: return@post
        try { p.write(line) } catch (e: IOException) { p.close() }
    }

    private fun sendToken(p: Player) {
        val prefs = prefs(this)
        if (prefs.getBoolean(K_BOT_SENT, false)) return
        val bot = Vault.get(this, K_BOT)?.let { String(it) }
        if (bot.isNullOrEmpty()) return
        p.write(Wire.line("t" to "token", "bot" to bot)) // throws if the socket died: then it stays unsent
        prefs.edit().putBoolean(K_BOT_SENT, true).apply()
    }

    private fun ask(m: JSONObject) {
        val id = m.opt("id").takeIf { it != JSONObject.NULL }
        val q = m.optString("q")
        val ctx = m.optString("ctx")
        Thread({
            val (text, err) = Gemini.ask(Vault.get(this, K_GEMINI)?.let { String(it) }, q, ctx)
            // Sealing grows a line by a third: 800 characters keeps even non-Latin text under the car's 4 KB cap.
            send(Wire.line("t" to "answer", "id" to id, "text" to text?.take(800), "err" to err))
        }, "link-ask").start()
    }

    // ---- listen: main thread only (SpeechRecognizer's rule) ----

    private fun listen() {
        recognizer?.destroy() // a new listen replaces one still running
        recognizer = null
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            !SpeechRecognizer.isRecognitionAvailable(this)) { heard(null); return }
        // On-device only: the network recognizer would send cabin audio to a server.
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) { heard(null); return }
        val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(b: Bundle?) = done(r, b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
            override fun onError(error: Int) = done(r, null)
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rms: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(b: Bundle?) {}
            override fun onEvent(type: Int, b: Bundle?) {}
        })
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1))
    }

    private fun done(r: SpeechRecognizer, text: String?) {
        if (recognizer !== r) return // replaced; its successor answers
        r.destroy()
        recognizer = null
        heard(text?.takeIf { it.isNotBlank() })
    }

    private fun heard(text: String?) = send(Wire.line("t" to "heard", "text" to text?.take(200)))

    // ---- sensors and location: io thread, only while a player is connected ----

    private fun startSensors() {
        if (wake == null) wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aqua:link").apply { acquire(12 * 3600_000L) } // a long drive
        grav = null; lastImu.clear(); lastBaro = 0L; lastBat = 0L; batSent = ""
        placeAt = 0L; placeLoc = null; placeSent = null; nextSent = null
        io.removeCallbacks(calendarTick)
        io.post(calendarTick)
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            val lm = getSystemService(LocationManager::class.java)
            val provider = if (lm.hasProvider(LocationManager.FUSED_PROVIDER)) LocationManager.FUSED_PROVIDER else LocationManager.GPS_PROVIDER
            val req = LocationRequest.Builder(1000).setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).build()
            lm.removeUpdates(this)
            lm.requestLocationUpdates(provider, req, io::post, this)
        }
        val sm = getSystemService(SensorManager::class.java)
        sm.unregisterListener(this)
        for (type in intArrayOf(Sensor.TYPE_LINEAR_ACCELERATION, Sensor.TYPE_GRAVITY, Sensor.TYPE_PRESSURE))
            sm.getDefaultSensor(type)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME, io) }
        unregisterBattery()
        // Battery is a protected system broadcast: it still arrives with NOT_EXPORTED. The sticky intent sends the first bat.
        registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED), null, io, RECEIVER_NOT_EXPORTED)
        batteryOn = true
    }

    private fun stopSensors() {
        io.removeCallbacks(calendarTick)
        getSystemService(LocationManager::class.java).removeUpdates(this)
        getSystemService(SensorManager::class.java).unregisterListener(this)
        unregisterBattery()
        wake?.let { if (it.isHeld) it.release() }
        wake = null
    }

    private var batteryOn = false
    private val battery = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level < 0 || scale <= 0) return
            val pct = level * 100 / scale
            val chg = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val now = System.currentTimeMillis()
            val key = "$pct/$chg"
            // ponytail: a change inside the minute waits for the next change, fine for a slow-moving battery level.
            if (key == batSent || (lastBat != 0L && now - lastBat < 60_000)) return
            lastBat = now; batSent = key
            send(Wire.line("t" to "bat", "pct" to pct, "chg" to chg))
        }
    }

    private fun unregisterBattery() {
        if (batteryOn) unregisterReceiver(battery)
        batteryOn = false
    }

    override fun onLocationChanged(l: Location) {
        send(Wire.line(
            "t" to "fix", "lat" to l.latitude, "lon" to l.longitude, "acc" to l.accuracy,
            "spd" to (if (l.hasSpeed()) l.speed else null),
            "brg" to (if (l.hasBearing()) l.bearing else null),
            "alt" to (if (l.hasAltitude()) l.altitude else null),
            "ts" to l.time,
        ))
        place(l)
    }

    /** At most once a minute, after moving 300 m; sent only when the name changes. */
    private fun place(l: Location) {
        val now = System.currentTimeMillis()
        if (!Geocoder.isPresent() || now - placeAt < 60_000) return
        if (placeLoc?.let { it.distanceTo(l) <= 300f } == true) return
        placeAt = now
        Geocoder(this).getFromLocation(l.latitude, l.longitude, 1, object : Geocoder.GeocodeListener {
            override fun onGeocode(list: MutableList<Address>) {
                val name = list.firstOrNull()?.let(::placeName) ?: return
                io.post {
                    placeLoc = l // only after a name, so a failed lookup retries a minute later even when parked
                    if (name != placeSent) { placeSent = name; send(Wire.line("t" to "place", "name" to name)) }
                }
            }
            override fun onError(msg: String?) {} // offline: try again after the next minute
        })
    }

    private fun placeName(a: Address) = (a.locality ?: a.subLocality ?: a.thoroughfare)?.take(80)

    /** `next`, once a minute while connected: the next calendar event with a location within 3 h. */
    private val calendarTick = object : Runnable {
        override fun run() { nextEvent(); io.postDelayed(this, 60_000) }
    }

    /**
     * Only the start and a geocoded place name leave the Pixel: never the title, attendees or the typed location
     * (it can hold a person's name). A bare `next` clears the player's when the event goes.
     */
    private fun nextEvent() {
        if (checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .also { ContentUris.appendId(it, now); ContentUris.appendId(it, now + 3 * 3600_000L) }.build()
        val loc = CalendarContract.Instances.EVENT_LOCATION
        val begin = CalendarContract.Instances.BEGIN
        val event = try {
            contentResolver.query(uri, arrayOf(begin, loc), "$begin >= ? AND $loc IS NOT NULL AND $loc != ''",
                arrayOf(now.toString()), "$begin ASC")?.use { c -> if (c.moveToFirst()) c.getLong(0) to c.getString(1) else null }
        } catch (e: Exception) { return } // the provider can refuse; try again next minute
        if (event == null || !Geocoder.isPresent()) {
            if (nextSent != "") { nextSent = ""; send(Wire.line("t" to "next")) }
            return
        }
        val (at, where) = event
        Geocoder(this).getFromLocationName(where, 1, object : Geocoder.GeocodeListener {
            override fun onGeocode(list: MutableList<Address>) {
                val a = list.firstOrNull() ?: return
                val name = placeName(a) ?: return
                io.post {
                    val key = "$name|$at|${a.latitude}|${a.longitude}"
                    if (key != nextSent) { nextSent = key; send(Wire.line("t" to "next", "place" to name, "lat" to a.latitude, "lon" to a.longitude, "at" to at)) }
                }
            }
            override fun onError(msg: String?) {} // offline: try again next minute
        })
    }

    override fun onSensorChanged(e: SensorEvent) {
        val now = System.currentTimeMillis()
        when (e.sensor.type) {
            Sensor.TYPE_GRAVITY -> grav = e.values.copyOf()
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                val g = grav ?: return
                // ponytail: reports the first sample over a threshold, not the true peak; hold 200 ms if scores need peaks.
                for ((ev, peak) in Imu.classify(e.values, g)) {
                    if (now - (lastImu[ev] ?: 0L) < 3000) continue
                    lastImu[ev] = now
                    send(Wire.line("t" to "imu", "ev" to ev, "g" to peak))
                }
            }
            Sensor.TYPE_PRESSURE -> if (now - lastBaro >= 5000) {
                lastBaro = now
                val alt = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, e.values[0])
                send(Wire.line("t" to "baro", "alt" to Math.round(alt * 10) / 10.0))
            }
        }
    }

    override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}

    companion object {
        const val TAG = "AquaLink"
        const val PORT = 7014
        private const val CHANNEL = "link"
        private const val ID = 7014
        const val K_PAIR = "pair_secret"
        const val K_GEMINI = "gemini_key"
        const val K_BOT = "bot_token"
        const val K_BOT_SENT = "bot_sent"
        @Volatile var running = false // MainActivity's status line
        @Volatile var connected = false

        fun prefs(c: Context) = c.getSharedPreferences("link", MODE_PRIVATE)

        private const val EXTRA_MIC = "mic"

        /** [mic] only from the app in the foreground: Android refuses a microphone service started from the background. */
        fun start(c: Context, mic: Boolean = false) =
            c.startForegroundService(Intent(c, LinkService::class.java).putExtra(EXTRA_MIC, mic))
    }
}
