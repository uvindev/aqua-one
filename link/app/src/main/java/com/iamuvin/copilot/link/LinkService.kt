package com.iamuvin.copilot.link

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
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
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.CalendarContract
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.sqrt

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
        @Volatile var v10 = false // the car speaks 1.0.0 final (a ping with ts, a cid or an ack): it acks, so acts are resent

        fun seal(k: ByteArray) = synchronized(out) { key = k }

        @Volatile var writingSince = 0L // elapsedRealtime a write started, 0 when none: the stall watchdog reads it

        fun write(line: String) = synchronized(out) {
            val k = key
            val wire = if (k == null) line else Wire.seal(k, Wire.TO_CAR, ++sent, line.removeSuffix("\n")) + "\n"
            writingSince = SystemClock.elapsedRealtime()
            try { out.write(wire.toByteArray()); out.flush() } finally { writingSince = 0L }
        }

        /** The next line, opened once sealed, or null at the end. A bad seal throws: the caller drops the player. */
        fun read(): String? {
            val line = Wire.readLine(inp) ?: return null
            val k = synchronized(out) { key } ?: return line
            return Wire.open(k, Wire.FROM_CAR, ++got, line) ?: throw IOException("bad seal")
        }

        // Pixel Vision Live (LINK.md › Pixel Vision Live), this 7014 session only: K_objs from its nonces, the car's
        // vlive {tcp}, the pass counter (the datagram's seq and iv, from 1) and the 7017 socket.
        @Volatile var objsKey: ByteArray? = null
        @Volatile var vlive = false
        @Volatile var tcp = false
        val seq = AtomicLong(0)
        @Volatile var udp: DatagramSocket? = null

        fun close() { try { s.close() } catch (e: IOException) { }; udp?.close() }
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var ioThread: HandlerThread
    private lateinit var io: Handler // sensor, location and battery callbacks, and every queued write
    private var serving = false // main thread
    @Volatile var fgType = 0; private set // written on main: the last startForeground's types; notice() (io) and Ai read it
    @Volatile private var server: ServerSocket? = null
    private val lockout = Lockout()
    private val handshaking = AtomicBoolean(false) // at most one unauthenticated socket
    @Volatile private var stopped = false
    // Re-pairing (PairActivity) drops the player and voids handshakes in flight (pairing). Held here: prefs keep only a
    // weak reference to a listener. Locked with the install in session, so a stale handshake can't slip in between.
    private val repaired = SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
        if (k == "w_$K_PAIR") { // a new car: its owner's chat comes with its first tg
            synchronized(this) { pairing++; player?.close(); video?.close(); snap = null; places = null; acted = null; parkedNow = false; roads = null; spots = null }
            io.post { pending.clear(); io.removeCallbacks(resend) } // acts for the old car never reach the new one
            prefs(this).edit().remove(K_CHAT).apply()
            io.post(::live)
        }
        if (k in Ai.KEYS) main.post { ai.update() } // a Full Power switch or the Camera check's tick
        if (k == K_MUSIC || k == K_NP) np.post(::npStart) // follow the media sessions, or stop
    }
    @Volatile private var pairing = 0 // written under synchronized(this)
    @Volatile private var player: Player? = null
    @Volatile private var video: Video? = null // the live view connection (7016)
    private var wake: PowerManager.WakeLock? = null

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

    // io thread, kept across reconnects: Smooth Landing, the black box and the crash rule (LINK.md › 0.9 features).
    private val landing = Landing()
    private val crash = Crash()
    private val ring = Ring()
    @Volatile private var lat = Double.NaN // read on main for the crash message
    @Volatile private var lon = Double.NaN
    private var aStep = -1L // the 100 ms step the black box is filling
    private var aPeak = 0f // its highest |linear acceleration|, g

    // main thread: the crash countdown. 0 = none, -1 = the message is going, else its end in elapsedRealtime.
    @Volatile private var crashEnd = 0L
    private var crashWake: PowerManager.WakeLock? = null
    private var crashG = 0f
    private var crashKmh = 0f
    private var crashWall = 0L
    private var crashLat = Double.NaN
    private var crashLon = Double.NaN
    private var crashCsv = "" // the ring at the moment the rule fired: by the end of the countdown it holds only the stop
    private var crashSentAt = 0L // elapsedRealtime of a sent message, so a late cancel can follow it up
    private var crashId = 0L // the running countdown's id (its start, wall ms: crashWall); 0 = none
    private var crashSentId = 0L // the id of the message sent at crashSentAt; 0 once followed up

    /** A line for the Drive tab and when it came (elapsedRealtime). */
    class Note(val text: String, val at: Long)

    override fun onBind(intent: Intent?): IBinder? = null

    /** Full Power (0.10): Guardian Eye, Siren Alert, Pixel Vision. Main thread. */
    lateinit var ai: Ai; private set

    override fun onCreate() {
        super.onCreate()
        ioThread = HandlerThread("link-io").apply { start() }
        main.postDelayed(stallWatch, 2000)
        io = Handler(ioThread.looper)
        prefs(this).registerOnSharedPreferenceChangeListener(repaired)
        Thread({
            Vault.migrate(this) // Keystore can be slow: off the main thread
            // 1.0 dropped the Maps Static image: its cached picture of the car's surroundings and its quota keys go too.
            java.io.File(cacheDir, "map.png").delete()
            prefs(this).edit().remove("map_day").remove("map_n").remove("map_sig").apply()
            // Crashes, ANRs and low-memory kills since the last start (LINK.md › diag): queued for the car's next link, and
            // to the owner's chat now, as the car doesn't handle diag yet. Once, no retry (the car still gets them).
            val diag = try { LinkApp.collect(this) } catch (e: Exception) { Log.w(TAG, "diag: ${e.javaClass.simpleName}"); emptyList() }
            if (diag.isNotEmpty()) Tg.send(Vault.get(this, K_BOT)?.let { String(it) }, prefs(this).getLong(K_CHAT, 0L), diag.joinToString("\n"))
        }, "link-vault").start()
        sink = { send(it) }
        acts = { cid, line -> sendAct(cid, line) }
        ai = Ai(this)
        registerReceiver(hint, IntentFilter(TETHER_STATE_CHANGED).apply { addAction(Intent.ACTION_SCREEN_ON) }, RECEIVER_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISMISSED && running) { liveDismissed = true; return START_STICKY }
        if (intent?.action == ACTION_CRASH_CANCEL && running) { crashCancel(fromCar = false); return START_STICKY }
        // Talk, Home and Mute (C5 notification actions, and the Drive tab's Talk): one tap, any speed (DriveActs.ANY_SPEED).
        if (intent?.action == ACTION_TALK && running) { talk(); return START_STICKY }
        if (intent?.action == ACTION_HOME && running) { act("home"); return START_STICKY }
        if (intent?.action == ACTION_MUTE && running) { act("mute", if (snap?.optBoolean("mu") == true) "off" else "on"); return START_STICKY }
        look.release() // opening the app always looks for the hotspot again: the fallback if a broadcast never comes
        // Boot, every app open and a permission answer come through here: arms (or cancels) the Leave-by alarm, which a
        // reboot clears and which waits for the Calendar permission. Idempotent: done checks are in prefs.
        LeaveByReceiver.kick(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Link", NotificationManager.IMPORTANCE_LOW))
        if (!running && Build.VERSION.SDK_INT >= 36) Log.i(TAG, "live updates allowed: ${nm.canPostPromotedNotifications()}")
        // Microphone and camera only from the app in the foreground (MainActivity); boot and sticky restarts get location only.
        // Camera only when the app asks for Full Power (on the charger, not too hot): Android starts no camera service later.
        val loc = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        val micT = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        val camT = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        val mic = intent?.getBooleanExtra(EXTRA_MIC, false) == true &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val cam = intent?.getBooleanExtra(EXTRA_CAM, false) == true &&
            checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        // Best first; a refused type (permission just revoked) falls back to the next.
        val types = listOfNotNull(if (mic && cam) loc or micT or camT else null, if (cam) loc or camT else null,
            if (mic) loc or micT else null, loc).toIntArray()
        // Exactly these types already (most app opens): no startForeground, which would repost the notification. Equality,
        // not a subset: an app open off the charger calls it again without the camera, so Full Power's type goes with it.
        if (running && fgType == types[0]) { ai.update(); return START_STICKY }
        val sh = shown // read on main while io may be writing it: the check below reposts if io moved on meanwhile
        val started = types.any { t ->
            // fgType first: notice() picks the Talk action's target (the service, or the app without a microphone type) from it.
            try { fgType = t; startForeground(ID, notice(sh), t); true } catch (e: Exception) {
                Log.w(TAG, "link foreground refused: ${e.javaClass.simpleName}") // location not granted yet
                false
            }
        }
        if (!started) { stopSelf(); return START_NOT_STICKY }
        camType = (fgType and camT) != 0
        ai.update()
        io.post { if (shown != sh) nm.notify(ID, notice(shown)) }
        if (!serving) { serving = true; Thread(::serve, "link-accept").start() }
        running = true
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        hotspot = false
        sink = null
        acts = null
        synchronized(this) { stopped = true } // with the hand-back in session(): no player installed after this
        prefs(this).unregisterOnSharedPreferenceChangeListener(repaired)
        unregisterReceiver(hint)
        look.release() // serve() may be blocked in acquire: let it see stopped and exit
        try { server?.close() } catch (e: IOException) { }
        player?.close()
        video?.close()
        io.post(::stopSensors)
        ioThread.quitSafely()
        np.post(::npStop); npThread.quitSafely()
        main.removeCallbacks(stallWatch); writeThread.quitSafely()
        main.post { cutOff = null; stopHearing() } // no heard: the socket is closed
        ai.destroy()
        camType = false
        talking = false // the posted stopHearing() runs with cutOff cleared, so Talk's cut never resets it: no stuck Listening…
        super.onDestroy()
    }

    /**
     * Listens on the hotspot's address only, never 0.0.0.0. No hotspot: block with no timer until a [hint] (tethering
     * changed, screen on, or the app opened), so a parked Pixel with no hotspot gets no wakeups from this app. While
     * listening, accept wakes every 10 s, so a hotspot that goes away or comes back on a new subnet gets a fresh socket.
     */
    private fun serve() {
        while (!stopped) {
            look.drainPermits() // before the scan: a hint that lands during it still ends the wait below
            if (stopped) break // onDestroy's release may be the permit just drained
            val addr = hotspotAddress()
            if (addr == null) {
                look.acquire()
                // ponytail: the address can trail the broadcast; 5 looks a second apart, only after a hint, never periodic.
                for (i in 1..5) { if (stopped || hotspotAddress() != null) break; Thread.sleep(1000) }
                continue
            }
            try {
                ServerSocket(PORT, 50, addr).use { ss ->
                    server = ss
                    ss.soTimeout = 10_000
                    // The live camera view (LINK.md › 7016): the same address, checks and lockout; it lives and dies with 7014's.
                    val vs = try { ServerSocket(VIDEO_PORT, 1, addr) } catch (e: IOException) { Log.i(TAG, "video: no server (${e.javaClass.simpleName})"); null }
                    vs?.let { Thread({ acceptVideo(it) }, "link-video-accept").start() }
                    var checked = SystemClock.elapsedRealtime()
                    try { while (!stopped) {
                        val s = try { ss.accept() } catch (e: SocketTimeoutException) { null }
                        // Every 10 s however accept returned: a stream of connections can't pin a stale address.
                        val now = SystemClock.elapsedRealtime()
                        if (s == null || now - checked >= 10_000) {
                            checked = now
                            if (hotspotAddress() != addr) { s?.close(); break }
                        }
                        if (s == null || !admit(s)) continue
                        Thread({ session(s) }, "link-player").start()
                    } } finally { vs?.close() }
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
     * Both ports. A peer at one of the Pixel's own addresses is another app on this phone, not the car: refused uncounted,
     * so it can't trip the lockout (any own address, since it may bind its socket to one first). Then one handshake at a
     * time across 7014 and 7016, so parallel sockets can't multiply the guesses per lockout window. False: [s] is closed.
     */
    private fun admit(s: Socket): Boolean {
        if (try { NetworkInterface.getByInetAddress(s.inetAddress) != null } catch (e: IOException) { true } ||
            lockout.locked(SystemClock.elapsedRealtime()) || !handshaking.compareAndSet(false, true)) {
            try { s.close() } catch (e: IOException) { }
            return false
        }
        return true
    }

    /** 7016's accept loop, until serve() closes [vs] (the hotspot went, or the service stopped). */
    private fun acceptVideo(vs: ServerSocket) {
        while (true) {
            val s = try { vs.accept() } catch (e: IOException) { return }
            if (admit(s)) Thread({ videoSession(s) }, "link-video").start()
        }
    }

    /**
     * One live view connection: the 7014 handshake with the video label, then [Video] until it closes. Refused (closed
     * after ok) unless parked, linked, cool and switched on (LiveView.why); a new one replaces the old.
     */
    private fun videoSession(s: Socket) {
        val p = Player(s)
        var v: Video? = null
        try {
            val gen = pairing
            val k = handshake(p, Wire.VIDEO) ?: return
            liveWhy()?.let { Log.i(TAG, "video: refused ($it)"); return }
            p.s.soTimeout = 0 // the car sends only keyframe requests: quiet is normal; the 1 s gate tick ends a dead one
            val nv = Video(this, p.s, p.inp, k)
            v = nv // before the check below: finally closes it (and its thread) if it returns
            val old = synchronized(this) { if (pairing != gen || stopped) return; video.also { video = nv } }
            old?.close()
            Log.i(TAG, "video: car connected")
            nv.run()
        } catch (e: IOException) {
            Log.i(TAG, "video: gone (${e.javaClass.simpleName})")
        } finally {
            v?.close()
            p.close()
            synchronized(this) { if (video === v) video = null }
        }
    }

    /** Null while the live view may run, else why not (LINK.md › 7016: parked, linked, below MODERATE, switched on). */
    fun liveWhy(): String? = LiveView.why(prefs(this).getBoolean(K_LIVE, true), connected,
        parkedNow, kmhNow(), getSystemService(PowerManager::class.java).currentThermalStatus)

    /**
     * The hotspot's IPv4 address, by exclusion: an up interface, not loopback, point-to-point, Wi-Fi Direct (p2p*) or
     * Wi-Fi Aware (aware*), with a site-local address that isn't on any ConnectivityManager network (cellular, a Wi-Fi the
     * Pixel joined, a VPN's underlying Wi-Fi); the tethered hotspot isn't one. [UNVERIFIED on the 8a]: the log names the
     * interface it picked.
     */
    private fun hotspotAddress(): Inet4Address? {
        val cm = getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION") // allNetworks: the callback API can't give every network synchronously
        // Android 16+ registers the tethered hotspot itself as a LOCAL_NETWORK (seen on the 8a, Android 17: wlan1): it is
        // not one of the Pixel's own uplinks, so it must not count as "own", or the hotspot is never found.
        val own = cm.allNetworks.filter { n ->
            Build.VERSION.SDK_INT < 35 || cm.getNetworkCapabilities(n)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_LOCAL_NETWORK) != true
        }.flatMap { cm.getLinkProperties(it)?.linkAddresses.orEmpty() }.map { it.address }
        val nics = try { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() } catch (e: SocketException) { emptyList() }
        // ponytail: the first match wins; if USB or Bluetooth tethering is also on, it may pick that one instead.
        for (nic in nics) {
            if (nic.name.startsWith("p2p") || nic.name.startsWith("aware")) continue // a nearby peer's group, not the car's hotspot
            // point-to-point: cellular (IMS too) and VPNs. The flags ioctl throws if the interface vanished since the listing.
            val skip = try { !nic.isUp || nic.isLoopback || nic.isPointToPoint } catch (e: SocketException) { true }
            if (skip) continue
            val a = nic.inetAddresses.toList().filterIsInstance<Inet4Address>().firstOrNull { it.isSiteLocalAddress && it !in own } ?: continue
            if (a != lastHotspot) { lastHotspot = a; Log.i(TAG, "link: listening on ${nic.name}") } // the name, not the address
            hotspot = true
            return a
        }
        if (lastHotspot != null) { lastHotspot = null; Log.i(TAG, "link: no hotspot interface, not listening") }
        hotspot = false
        return null
    }
    private var lastHotspot: Inet4Address? = null // the accept thread only

    private val look = Semaphore(0) // a hint to look for the hotspot again; serve() blocks on it while there is none
    // Only a hint: the address still comes from hotspotAddress(), so a stray or spoofed broadcast costs one interface
    // scan. SCREEN_ON is protected; TETHER_STATE_CHANGED likely is too [UNVERIFIED]. Exported: tethering sends from the
    // network stack's uid, which a NOT_EXPORTED receiver refuses [UNVERIFIED on the 8a, like the action itself].
    private val hint = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = look.release()
    }

    /**
     * docs/LINK.md v3: the Pixel proves it holds the pairing secret first, then the car does; then the session is
     * sealed with the returned key ([label]: 7014's or 7016's). Every handshake that doesn't end in ok counts toward the
     * lockout, whichever port it came on.
     */
    private fun handshake(p: Player, label: String = Wire.LINK): ByteArray? {
        val link = label == Wire.LINK
        val kill = Runnable { p.close() } // a total deadline: a byte every 29 s can't hold the one handshake slot
        // postDelayed counts uptime, which stops in suspend: keep the CPU awake so the 5 s are wall-clock seconds.
        val awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aqua:handshake")
            .apply { setReferenceCounted(false); acquire(6_000) } // not counted: release after the timeout doesn't throw
        main.postDelayed(kill, 5000)
        var ok = false
        try {
            p.s.soTimeout = 30_000 // pings come every 10 s; a silent client can't hold the slot
            val hello = p.read()?.let { parse(it) }
            // LINK.md › Car on and off: GNSS starts on the hello, so the first fix is nearer by the time the session is sealed.
            if (link && hello?.optString("t") == "hello") io.post(::startFixes)
            val nCar = hello?.optString("n").orEmpty()
            val secret = Vault.get(this, K_PAIR)
            if (hello?.optString("t") != "hello" || hello.optInt("v") != 3 || !Wire.nonceOk(nCar) || secret?.size != 32) {
                Log.i(TAG, "link: bad hello")
                p.write(Wire.line("t" to "bad"))
                return null
            }
            val nPixel = Wire.nonce()
            p.write(Wire.line("t" to "chal", "n" to nPixel, "mac" to Wire.mac(secret, if (link) "pixel" else "video-pixel", nCar, nPixel)))
            val auth = p.read()?.let { parse(it) }
            val given = auth?.takeIf { it.optString("t") == "auth" }?.optString("mac").orEmpty()
            if (lockout.locked(SystemClock.elapsedRealtime())) return null // locked meanwhile: no comparison at all
            if (!Wire.same(given, Wire.mac(secret, if (link) "player" else "video-player", nCar, nPixel))) {
                Log.i(TAG, "link: bad proof")
                p.write(Wire.line("t" to "bad"))
                return null
            }
            p.write(Wire.line("t" to "ok", "v" to 3, "device" to "Pixel 8a"))
            ok = true
            if (link) p.objsKey = Wire.sessionKey(secret, nCar, nPixel, Wire.OBJS)
            return Wire.sessionKey(secret, nCar, nPixel, label)
        } finally {
            if (ok) lockout.good() else { lockout.bad(SystemClock.elapsedRealtime()); if (link) io.post(idle) } // GNSS off again, unless a car is on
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
            p.seal(handshake(p) ?: return)
            // A paired player replaces the old one; an unpaired connection never kicks it. Locked with the hand-back below.
            val old = synchronized(this) {
                if (pairing != gen || stopped) { Log.i(TAG, "link: re-paired or stopped during the handshake"); io.post(idle); return }
                player.also {
                    player = p; connected = true
                    io.removeCallbacks(idle)
                    // Within 10 min of going: the same flight, so a swiped-away Live Update stays away (LINK.md).
                    if (flight.linked(SystemClock.elapsedRealtime())) liveDismissed = false
                    io.post(::startSensors)
                }
            }
            old?.close()
            Log.i(TAG, "link: player connected")
            io.post(::live)
            np.post(::npStart) // np on link up (1.1 H)
            sendToken(p)
            LinkApp.drain(this) { p.write(Wire.line("t" to "diag", "line" to it)) } // throws if the socket died: kept
            while (true) {
                val m = parse(p.read() ?: break) ?: continue
                val t = m.optString("t")
                // Command ids (LINK.md › 1.0.0 final): ack every one, run each once. A line without a cid (an older car) just runs.
                val cid = m.optString("cid")
                if (t in CidSet.COMMANDS && CidSet.CID.matches(cid)) {
                    p.v10 = true
                    p.write(Wire.line("t" to "ack", "cid" to cid))
                    if (cids.seen(cid)) continue
                }
                when (t) {
                    // 1.0.0 final: pong {ts, px} on the reader thread (no io queue in the round trip), and dead after 6 s
                    // without a line. A ping without ts is an older car's 10 s ping: plain pong, the handshake's 30 s stay.
                    // Through the writer: the reader never blocks on a write, so the 6 s read rule can still fire.
                    "ping" -> if (!m.has("ts")) send(Wire.line("t" to "pong")) else {
                        send(Wire.line("t" to "pong", "ts" to m.optLong("ts"), "px" to SystemClock.elapsedRealtime()))
                        p.v10 = true
                        if (p.s.soTimeout != DEAD_MS && prefs(this).getBoolean(K_FAST, true)) { p.s.soTimeout = DEAD_MS; Log.i(TAG, "link: 1.0 liveness, dead after 6 s") }
                    }
                    "ack" -> { p.v10 = true; io.post { pending.remove(cid) } }
                    // Pixel Vision Live: the car has it on. Only with ours on too (Settings › Vision, vlive()) do the two passes
                    // run, to this session, and the 15 Hz objs stop; else nothing changes. tcp: objv on 7014 as well.
                    "vlive" -> {
                        val tcp = m.optBoolean("tcp")
                        if (!p.vlive || p.tcp != tcp) Log.i(TAG, "vision live: car asks, ${if (tcp) "UDP and TCP" else "UDP"}" +
                            if (prefs(this).getBoolean(Ai.K_LIVE, false)) "" else " (off here)")
                        p.tcp = tcp
                        if (!p.vlive) { p.vlive = true; main.post { ai.update() } }
                    }
                    // Music (1.0.0 final): Telegram or the Mini App's command, on this phone's own player. Acked above either way.
                    "media" -> m.optString("a").takeIf { it in Music.CAR }?.let { a -> main.post { media(this, a) } }
                    // 1.1 H: the car's music buttons and voice, on the session the last np described. Acked above.
                    "mc" -> { val a = m.optString("a"); val ms = m.optLong("ms", -1L); np.post { npCommand(a, ms) } }
                    "duck" -> { val on = m.optBoolean("on"); main.post { duck(on) } } // 1.1.5 blend: the car speaks over our music
                    // 1.1 I.5 My Roads: the car's answers to act roads and spots, for the Map tab. Memory only, never logged.
                    "roads" -> m.optJSONArray("r")?.let { a ->
                        if (!prefs(this).getBoolean(K_ROADS_CAR, false)) prefs(this).edit().putBoolean(K_ROADS_CAR, true).apply() // the car answers: show My Roads
                        roads = objs(a).mapNotNull { MyRoads.road(it.optString("n"), it.optInt("ph"), it.optInt("bu"), it.optInt("fl"), it.optInt("be")) }
                            .take(MyRoads.MAX_ROADS)
                    }
                    "spots" -> m.optJSONArray("s")?.let { a ->
                        val page = objs(a).mapNotNull {
                            MyRoads.spot(it.optString("id"), it.optString("k"), it.optDouble("la", Double.NaN), it.optDouble("lo", Double.NaN),
                                it.optLong("f"), it.optLong("l"), it.optInt("h"))
                        }
                        val n = m.optString("n")
                        spotPages.add(n, m.optInt("i", -1), m.optInt("of", 0), page)?.let { spots = n to it }
                    }
                    // 1.1.7 D Trip review: the car's newest warnings, [t, rule, mark] each. Memory only, never logged.
                    "warns" -> m.optJSONArray("w")?.let { a ->
                        if (!prefs(this).getBoolean(K_REVIEW_CAR, false)) prefs(this).edit().putBoolean(K_REVIEW_CAR, true).apply() // the car has it on: show Trip review
                        warns = (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { w -> w.optLong(0).takeIf { it > 0 }?.let { t ->
                            Warning(t, t, 0.0, 0.0, w.optString(1).take(16), "", null, w.optInt(2).coerceIn(-1, 1)) } } }.takeLast(30)
                    }
                    "listen" -> main.post(::listen)
                    "ask" -> ask(m)
                    "look" -> ai.look(m.opt("id").takeIf { it != JSONObject.NULL }) // 0.10: one back frame to Gemini
                    // LINK.md › Car sync: in memory only, never logged (coordinates, the name, the plate).
                    // parkedNow needs k too: the car sends k only with a fresh speed, and a dropout is not parked.
                    "snap" -> m.optJSONObject("snap")?.let {
                        snap = it; parkedNow = it.optString("s") == "parked" && it.has("k"); parked(it); io.post(::live)
                    }
                    "places" -> m.optJSONArray("p")?.let { places = it }
                    "acted" -> acted = Acted(m.optString("a"), m.optBoolean("ok"),
                        m.optString("why").takeIf { m.has("why") && !m.isNull("why") }?.take(200), SystemClock.elapsedRealtime())
                    "bye" -> { flight.gone(SystemClock.elapsedRealtime()); break } // the screen went off: the 60 s rule starts now
                    // The owner's chat for Crash Call and Leave-by (LINK.md › tg). Not secret, but only from the sealed car.
                    // 0 = the car has no Telegram link any more: forget the chat, so a crash never goes to a dropped account.
                    "tg" -> m.optLong("chat").let { c -> prefs(this).edit().apply { if (c != 0L) putLong(K_CHAT, c) else remove(K_CHAT) }.apply() }
                    // Uvin's decision 2 (2026-12-23): the countdown's id, so a late cancel never touches a newer one. None: an older car.
                    "crash_cancel" -> (if (m.has("id") && !m.isNull("id")) m.optLong("id") else null).let { id -> main.post { crashCancel(fromCar = true, id) } }
                    // What Captain said back to a talk (1.0), for the Drive tab. Memory only: it can repeat the driver's words.
                    "said" -> if (!m.isNull("text")) said = Note(m.optString("text").take(400), SystemClock.elapsedRealtime())
                    // Part I: a message's text only when the car asks. An unknown or expired id gets nothing: a JSON null would
                    // be read as the word "null", and the car already says "The Pixel didn't send the message." after 8 s.
                    "msg_read" -> m.optString("id").takeIf { MSG_ID.matches(it) }?.let { id ->
                        MsgListener.read(id)?.let { send(Wire.line("t" to "msg_text", "id" to id, "text" to it)) }
                    }
                    // Only after the driver's spoken yes on the car. Into the notification's own RemoteInput; never logged.
                    "msg_reply" -> m.optString("id").takeIf { MSG_ID.matches(it) }?.let { id ->
                        val t = if (m.isNull("text")) "" else m.optString("text").filter { !it.isISOControl() }.trim().take(200)
                        send(Wire.line("t" to "msg_sent", "id" to id, "ok" to (t.isNotEmpty() && MsgListener.reply(this, id, t))))
                    }
                } // unknown types are ignored (LINK.md)
            }
        } catch (e: IOException) {
            Log.i(TAG, "link: player gone (${e.javaClass.simpleName})")
        } finally {
            p.close()
            synchronized(this) {
                if (player === p) {
                    player = null; connected = false; parkedNow = false // the live view needs a parked snap from the next session
                    // Not off on one blip: the car counts as off after 60 s without a socket (LINK.md › Car on and off).
                    flight.gone(SystemClock.elapsedRealtime())
                    io.removeCallbacks(idle)
                    io.postDelayed(idle, Flight.OFF_AFTER)
                    if (p.vlive) main.post { ai.update() } // back to the 15 Hz camera until the next session's vlive
                    np.post(::npStop) // no np without a car
                    io.post(::live) // the car actions go with the link (C5); the flight itself waits the 60 s
                }
            }
        }
    }

    /** Sensors off once no player is linked and the car counts as off (never linked, or gone 60 s). io thread. */
    private val idle = Runnable {
        if (player == null && flight.off(SystemClock.elapsedRealtime())) stopSensors()
        live() // the Live Update drops back to plain at car off, not on the first blip
    }

    // ---- the notification: plain while waiting or parked, a promoted Live Update (status bar chip) in flight ----

    /** What the notification shows; equal to the last one means no repost. */
    private data class Shown(val flight: Boolean, val title: String, val text: String, val chip: String = "", val linked: Boolean = false, val mu: Boolean = false)
    @Volatile private var shown = Shown(false, "Aqua One Link", "Ready for the car on port $PORT.") // written on io
    @Volatile private var liveDismissed = false // swiped away this flight: not promoted again until a new flight (session)

    /**
     * From the current snap only. Never n or p. With the car's eta (C7) the chip reads "N min", recomputed at each snap,
     * so the notification reposts once a minute at most, not every 5 s. io thread.
     */
    private fun shown(): Shown {
        val s = snap
        val linked = connected || !flight.off(SystemClock.elapsedRealtime())
        val mu = s?.optBoolean("mu") == true
        if (!Rules.inFlight(linked && s != null, s?.optString("s"), s?.has("pt") == true)) {
            val text = when { !linked -> "Ready for the car on port $PORT."; s?.optString("s") == "parked" -> "Linked · parked"; else -> "Linked to the car" }
            return Shown(false, "Aqua One Link", text, linked = connected, mu = mu)
        }
        val to = s?.optString("d")?.takeIf { it.isNotBlank() } // the planned destination, while its card waits
        val traffic = Rules.traffic(if (s?.has("tf") == true) s.optInt("tf", -1) else -1)
        val eta = s?.optLong("eta", 0L) ?: 0L
        val min = if (eta > 0) "${Rules.etaMin(eta, System.currentTimeMillis())} min" else null
        // Never an empty state (Live Update rules): "<d> · N min" with an ETA, then traffic, else a plain line.
        val text = listOfNotNull(min?.let { if (to != null) "$to · $it" else it }, traffic).joinToString(" · ").replaceFirstChar { it.uppercase() }
            .ifEmpty { if (to != null) "On the way" else "No destination set" }
        return Shown(true, if (to != null) "Flight to $to" else "In flight", text, min.orEmpty(), connected, mu)
    }

    /** Posts only when what it shows changed, so 5 s snaps don't repost. io thread. */
    private fun live() {
        if (stopped) return // a post queued before onDestroy would leave a notification nothing removes
        val sh = shown()
        if (sh == shown || (sh.flight && liveDismissed)) return // swiped away: nothing until a new flight
        shown = sh
        getSystemService(NotificationManager::class.java).notify(ID, notice(sh))
        Log.i(TAG, "live: posted, flight=${sh.flight}") // never the title or text: they can carry the destination
    }

    private fun notice(sh: Shown): Notification {
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(if (sh.flight) R.drawable.ic_plane else R.drawable.ic_stat) // the chip shows this icon
            .setContentTitle(sh.title)
            .setContentText(sh.text)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        // Car on (C5): Talk, Home and Mute, the three a notification shows. Talk needs the microphone service type;
        // without it (started at boot) it opens the app, whose Talk button starts the service with the microphone.
        if (sh.linked) {
            val talk = if ((fgType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) != 0) service(5, ACTION_TALK)
                else PendingIntent.getActivity(this, 5, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            b.addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_mic), "Talk", talk).build())
                .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_home), "Home", service(6, ACTION_HOME)).build())
                .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_speaker),
                    if (sh.mu) "Unmute" else "Mute", service(7, ACTION_MUTE)).build())
        }
        if (!sh.flight || liveDismissed) return b.build()
        if (Build.VERSION.SDK_INT < 36 || Build.VERSION.SDK_INT_FULL < Build.VERSION_CODES_FULL.BAKLAVA_1) return b.build()
        b.setRequestPromotedOngoing(true)
            .setColor(0xFF4C6FFF.toInt()) // selected blue, as the accent only: setColorized(true) would make it ineligible
            .setShowWhen(false)
            // "N min" from the car's eta, in text: a ticking chronometer would move every second (rule 5). Else icon only.
            .setShortCriticalText(sh.chip)
            .setDeleteIntent(service(2, ACTION_DISMISSED))
        // Linked, the three car actions above fill the row; in the 60 s grace, Maps is the one action.
        if (!sh.linked) b.addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_map), "Open Google Maps",
            PendingIntent.getActivity(this, 1, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(MAPS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)).build())
        return b.build().also { if (!it.hasPromotableCharacteristics()) Log.w(TAG, "live: not promotable") }
    }

    private fun service(code: Int, action: String) =
        PendingIntent.getService(this, code, Intent(this, LinkService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

    private var duckFrom = -1 // the media volume before the car's voice; -1 when not ducked
    private var duckRun = 0 // a newer fade cancels an older one
    private val duckSafety = Runnable { duck(false) }

    /** 1.1.5 blend: fade this phone's media volume to about 35% while the car speaks ([on]), then back to where it was. */
    private fun duck(on: Boolean) {
        val am = getSystemService(android.media.AudioManager::class.java)
        val cur = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
        main.removeCallbacks(duckSafety)
        if (on) { if (duckFrom < 0) duckFrom = cur; main.postDelayed(duckSafety, Blend.SAFETY_MS) }
        val from = duckFrom.takeIf { it >= 0 } ?: return
        if (!on) duckFrom = -1
        val steps = Blend.steps(cur, if (on) Blend.low(from) else from)
        val run = ++duckRun
        val gap = (if (on) Blend.DOWN_MS else Blend.UP_MS) / maxOf(1, steps.size)
        steps.forEachIndexed { i, v -> main.postDelayed({ if (run == duckRun) am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, v, 0) }, gap * (i + 1)) }
    }

    /** C6 Find my car: the car's spot each time it reports parked, kept after car off. Only on a change (snaps come every 5 s). */
    private fun parked(s: JSONObject) {
        if (!s.has("pt") || !s.has("la") || !s.has("lo")) return
        val at = String.format(java.util.Locale.US, "%.5f,%.5f", s.optDouble("la"), s.optDouble("lo"))
        val p = prefs(this)
        if (p.getString(K_CAR_AT, null) != at) p.edit().putString(K_CAR_AT, at).apply()
    }

    /** Peer input, before and after auth. Throwable: org.json recurses, so deep nesting is a StackOverflowError. */
    private fun parse(line: String) = if (!Wire.shallow(line)) null else try { JSONObject(line) } catch (e: Throwable) { null }

    private fun objs(a: JSONArray) = (0 until a.length()).mapNotNull { a.optJSONObject(it) }

    // ---- 1.1 H: now playing to the car (LINK.md › 1.1 additions). The Pixel's own media session, any app, through
    // MsgListener's notification access (MsgListener itself never logs). Its own thread: the cover's JPEG never runs on io,
    // where the crash rule runs. Nothing about what plays is logged here either.
    private val npThread = HandlerThread("link-np").apply { start() }
    private val np = Handler(npThread.looper)
    private var npOn = false // np thread, as everything below: the sessions listener is registered
    private var npCtl: MediaController? = null // the followed session, the one the last np described: mc runs on it
    private var npLast: NowPlaying.Np? = null
    private var npAt = 0L // elapsedRealtime of the last np
    private val npSessions = MediaSessionManager.OnActiveSessionsChangedListener { npFollow(it.orEmpty()) }
    private val npCb = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = npQueue()
        override fun onMetadataChanged(metadata: MediaMetadata?) = npQueue()
        override fun onSessionDestroyed() = npFollow(npSessionsNow())
    }
    private val npTick = Runnable { npSend() }

    /** A car linked, Music control on and Now playing on (default off until seen on the Pixel). */
    private fun npWanted() = player != null && prefs(this).getBoolean(K_MUSIC, true) && prefs(this).getBoolean(K_NP, false)

    private fun npComponent() = ComponentName(this, MsgListener::class.java)

    private fun npSessionsNow(): List<MediaController> = try {
        getSystemService(MediaSessionManager::class.java).getActiveSessions(npComponent())
    } catch (e: SecurityException) { emptyList() }

    /** On link up and on a switch: follow the sessions and send np afresh (a new car gets the cover too), or stop. */
    private fun npStart() {
        if (!npWanted()) { npStop(); return }
        npLast = null; npAt = 0L
        if (!npOn) try {
            getSystemService(MediaSessionManager::class.java).addOnActiveSessionsChangedListener(npSessions, npComponent(), np)
            npOn = true
        } catch (e: SecurityException) { Log.i(TAG, "now playing: no notification access") } // np says none, mc still tries
        npFollow(npSessionsNow())
    }

    private fun npStop() {
        np.removeCallbacks(npTick)
        npCtl?.unregisterCallback(npCb); npCtl = null
        if (npOn) { getSystemService(MediaSessionManager::class.java).removeOnActiveSessionsChangedListener(npSessions); npOn = false }
        npLast = null
    }

    /** The playing session first, else the first (Music.pick); [MediaController.Callback] moves to it. */
    // ponytail: re-picked when the active list changes or the followed session ends, not on every other session's state.
    private fun npFollow(list: List<MediaController>) {
        if (!npWanted()) return
        val c = list.getOrNull(Music.pick(list.map { it.playbackState?.state ?: 0 }))
        if (c?.sessionToken != npCtl?.sessionToken) {
            npCtl?.unregisterCallback(npCb)
            npCtl = c
            c?.registerCallback(npCb, np)
        }
        npQueue()
    }

    /** One pending np, latest state wins, at most 2 a second. */
    private fun npQueue() { np.removeCallbacks(npTick); np.postDelayed(npTick, NowPlaying.wait(npAt, SystemClock.elapsedRealtime())) }

    /** np when the session, track, state or a position jump changed; on a new track its cover first, as npa chunks after it. */
    // ponytail: a cover that arrives after its track's first metadata waits for the next track; resend on art if the car needs it.
    private fun npSend() {
        if (!npWanted()) return
        val c = npCtl
        val now = SystemClock.elapsedRealtime()
        val ps = c?.playbackState
        val st = NowPlaying.st(ps?.state ?: 0)
        val md = c?.metadata
        val cur = if (c == null) NowPlaying.NONE else NowPlaying.of(appLabel(c.packageName),
            md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
            md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
            md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
            NowPlaying.pos(ps?.position ?: 0L, ps?.lastPositionUpdateTime ?: 0L, ps?.playbackSpeed ?: 1f, st == "play", now), st)
        val prev = npLast
        if (!NowPlaying.changed(prev, npAt, cur, now)) return
        val art = if (NowPlaying.withArt(prev, cur)) art(md) else emptyList()
        npLast = cur; npAt = now
        send(NowPlaying.line(cur, art.size))
        art.forEachIndexed { i, d -> send(NowPlaying.npa(cur.tid, i, art.size, d)) }
    }

    /** The cover as npa chunks: 256 px on the long side, JPEG, quality lowered until it fits 16; else none. np thread. */
    private fun art(md: MediaMetadata?): List<String> {
        val b = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON) ?: return emptyList()
        return try {
            val (w, h) = NowPlaying.scaled(b.width, b.height)
            val s = if (w == b.width && h == b.height) b else Bitmap.createScaledBitmap(b, w, h, true)
            val out = java.io.ByteArrayOutputStream()
            val chunks = NowPlaying.QUALITIES.firstNotNullOfOrNull { q ->
                out.reset()
                s.compress(Bitmap.CompressFormat.JPEG, q, out)
                NowPlaying.chunks(java.util.Base64.getEncoder().encodeToString(out.toByteArray()))
            }
            if (s !== b) s.recycle()
            chunks.orEmpty()
        } catch (e: RuntimeException) { emptyList() } // a hardware or recycled bitmap: no cover
    }

    /** The source app's label; its package name when Android hides the app from us (package visibility). */
    private fun appLabel(pkg: String) = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))).toString()
    } catch (e: PackageManager.NameNotFoundException) { pkg }

    /** mc (1.1 H): [a] on the session the last np described, else the first active one. Never logs what plays. np thread. */
    private fun npCommand(a: String, ms: Long) {
        val act = NowPlaying.mc(a, ms) ?: return
        if (!prefs(this).getBoolean(K_MUSIC, true)) return
        val t = (npCtl ?: npSessionsNow().firstOrNull() ?: return).transportControls
        when (act) { "play" -> t.play(); "pause" -> t.pause(); "next" -> t.skipToNext(); "previous" -> t.skipToPrevious(); "seek" -> t.seekTo(ms) }
        Log.i(TAG, "now playing: mc $act")
    }

    /** Queued on the io thread: never a socket write on the main thread. A failed write drops the player. Any thread. */
    // Socket writes run on their own thread (review 2026-12-22): a car that stops reading fills the send buffer, and a
    // blocked write must never hold up the sensor thread, where the crash rule runs. The watchdog ends a write stuck 6 s.
    private val writeThread = HandlerThread("link-write").apply { start() }
    private val writer = Handler(writeThread.looper)
    private val stallWatch = object : Runnable {
        override fun run() {
            val p = player
            val at = p?.writingSince ?: 0L
            if (p != null && at != 0L && SystemClock.elapsedRealtime() - at > 6000) { Log.i(TAG, "link: write stalled 6 s, closed"); p.close() }
            main.postDelayed(this, 2000)
        }
    }

    fun send(line: String) = writer.post {
        val p = player ?: return@post
        try { p.write(line) } catch (e: IOException) { p.close() }
    }

    private val objs = java.util.concurrent.atomic.AtomicReference<String?>(null)

    /**
     * objs, latest-wins (LINK.md › Objects): one slot on the io writer. A newer line replaces an unsent one; at most one
     * write is ever queued for it. Only to a 1.0.0-final car (it pings with ts): an older one has no use for 15 lines a
     * second. Road thread.
     */
    fun sendObjs(line: String) {
        if (objs.getAndSet(line) != null) return // a write is already queued: it takes this line instead
        writer.post {
            val l = objs.getAndSet(null) ?: return@post
            val p = player?.takeIf { it.v10 } ?: return@post
            try { p.write(l) } catch (e: IOException) { p.close() }
        }
    }

    /** The linked car asked for Vision Live on this session (vlive), with ours switched on. Any thread. */
    fun vlive() = player?.vlive == true && prefs(this).getBoolean(Ai.K_LIVE, false)

    private var udpFailed = false // logged once per failure run

    /**
     * One Vision Live pass (LINK.md › Pixel Vision Live): the next seq, sealed with K_objs, one datagram from the hotspot
     * address (the 7014 socket's own) to the car's 7017; with the car's tcp ask, the same plaintext as objv on 7014
     * (latest-wins, as objs). [o] is the `o` array. The detector's result thread only.
     */
    fun sendPass(tNs: Long, o: String) {
        if (!vlive()) return
        val p = player?.takeIf { it.vlive } ?: return
        val k = p.objsKey ?: return
        val seq = p.seq.incrementAndGet()
        val plain = Live.plain(seq, tNs, o)
        try {
            val u = p.udp ?: (if (p.s.isClosed) return else DatagramSocket(InetSocketAddress(p.s.localAddress, 0)).also { p.udp = it })
            val d = Wire.sealObjs(k, seq, plain)
            u.send(DatagramPacket(d, d.size, p.s.inetAddress, OBJS_PORT))
            if (udpFailed) { udpFailed = false; Log.i(TAG, "vision live: datagrams again") }
        } catch (e: IOException) {
            if (!udpFailed) { udpFailed = true; Log.i(TAG, "vision live: datagram not sent (${e.javaClass.simpleName})") }
        }
        if (p.tcp) sendObjs("{\"t\":\"objv\",\"p\":$plain}\n")
    }

    // io thread: acts sent and not acked yet, kept across a reconnect for their 5 s (Resend).
    private class Pend(val line: String, val first: Long) { var last = first; var n = 0 }
    private val pending = LinkedHashMap<String, Pend>()
    private val cids = CidSet() // the car's command ids: one set across reconnects, as the car resends across one

    /** A Pixel act with its [cid]: sent now, then resent by [resend] until the car acks it. Any thread. */
    private fun sendAct(cid: String, line: String) = io.post {
        pending[cid] = Pend(line, SystemClock.elapsedRealtime())
        send(line) // the writer thread: io (crash detection) never blocks on a socket
        io.removeCallbacks(resend)
        io.postDelayed(resend, 250)
    }

    /** Every 250 ms while an act waits for its ack. Only to a car that acks: an older one would run the act again. io thread. */
    private val resend = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            pending.values.removeAll { Resend.over(it.first, it.n, now) }
            val p = player?.takeIf { it.v10 && prefs(this@LinkService).getBoolean(K_FAST, true) }
            if (p != null) for (a in pending.values) {
                if (!Resend.due(a.first, a.last, a.n, now)) continue
                send(a.line)
                a.last = now; a.n++
            }
            if (pending.isNotEmpty()) io.postDelayed(this, 250)
        }
    }

    /** stat {th, fps} every 5 s while Full Power runs (LINK.md › Pixel status). io thread, with the sensors. */
    private val statTick = object : Runnable {
        override fun run() {
            val fps = ai.fps() // read every tick: the rate is over the last 5 s
            val live = if (vlive()) ai.liveStat() else null // read every tick too: its window is the last 5 s
            if (Ai.state.isNotEmpty() && prefs(this@LinkService).getBoolean(K_STAT, true)) {
                val th = getSystemService(PowerManager::class.java).currentThermalStatus
                // Vision Live adds cf, i50, i95, pps (LINK.md › Pixel status); pps 0 while it isn't running.
                send(if (live == null) Wire.line("t" to "stat", "th" to th, "fps" to fps)
                    else Wire.line("t" to "stat", "th" to th, "fps" to fps, "cf" to live[0], "i50" to live[1].toInt(), "i95" to live[2].toInt(), "pps" to live[3]))
            }
            io.postDelayed(this, 5000)
        }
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
        // 1.0: the car's intent ids, one comma list (Gemini then answers as JSON), and its Captain language. Both optional:
        // an older car sends neither. An array is read too.
        val ids = (m.optJSONArray("ids")?.let { a -> (0 until a.length()).mapNotNull { a.opt(it) as? String } }
            ?: m.optString("ids").split(',').map { it.trim() }).filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }
        val lang = m.optString("lang").takeIf { it.isNotEmpty() }
        Thread({
            val (text, err) = Gemini.ask(Vault.get(this, K_GEMINI)?.let { String(it) }, q, ctx, ids, lang)
            answer(id, text, err)
        }, "link-ask").start()
    }

    /** answer {id, text, err} for an ask or a look. Sealing grows a line by a third: 800 characters keeps even non-Latin text under the car's 4 KB cap. */
    fun answer(id: Any?, text: String?, err: String?) = send(Wire.line("t" to "answer", "id" to id, "text" to text?.take(800), "err" to err))

    // ---- the microphone: main thread only (SpeechRecognizer's rule), one owner (MicOwner) ----
    // A crash countdown's "cancel" over Talk and the car's listen (both TALK), over the siren classifier (0.10).

    val mic = MicOwner() // Ai takes it as Mic.SIREN
    private var recognizer: SpeechRecognizer? = null
    @Volatile private var speechNote: String? = null // why the last listen heard nothing, when it wasn't silence
    private var cutOff: (() -> Unit)? = null // tells the running recogniser's caller it was stopped, so a car listen still gets its heard

    /** The mic for [who]. Whoever held it (preempted, or the same rank replaced) is stopped; there is only one recogniser. */
    private fun takeMic(who: Int): Boolean {
        if (!mic.request(who)) return false
        // A preempted siren stops its recorder now; every other preempted owner used the recogniser stopped below.
        while (true) { if ((mic.preempted() ?: break) == Mic.SIREN) ai.preempted() }
        stopHearing()
        return true
    }

    private fun stopHearing() {
        val r = recognizer ?: return
        recognizer = null
        r.destroy()
        cutOff.also { cutOff = null }?.invoke()
    }

    private fun canHear() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
        SpeechRecognizer.isOnDeviceRecognitionAvailable(this) // on-device only: the network recogniser would send cabin audio to a server

    /** One listen. [done] gets the results, or null on an error; [cut] runs instead when someone else stops it. */
    private fun hear(max: Int, cut: (() -> Unit)?, done: (List<String>?) -> Unit) {
        val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        recognizer = r; cutOff = cut
        fun end(said: List<String>?) {
            if (recognizer !== r) return // stopped or replaced: its cut ran
            recognizer = null; cutOff = null
            r.destroy()
            done(said)
        }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(b: Bundle?) = end(b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION))
            override fun onError(error: Int) = end(null)
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rms: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(b: Bundle?) {}
            override fun onEvent(type: Int, b: Bundle?) {}
        })
        val ask = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, max)
        speechNote = null
        // The phone's own locale may have no on-device pack (en-LK on Uvin's Pixel: every listen failed at once, 2026-12-23),
        // so ask for a language that is installed; if none is, start the download and say so.
        r.checkRecognitionSupport(ask, mainExecutor, object : RecognitionSupportCallback {
            override fun onSupportResult(s: RecognitionSupport) {
                if (recognizer !== r) return
                val device = resources.configuration.locales[0].toLanguageTag()
                val lang = speechLang(device, s.installedOnDeviceLanguages)
                if (lang != null) { r.startListening(ask.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)); return }
                val get = speechLang(device, s.supportedOnDeviceLanguages) ?: "en-US"
                Log.i(TAG, "speech: no on-device pack for $device, downloading $get")
                if (get !in s.pendingOnDeviceLanguages) r.triggerModelDownload(Intent(ask).putExtra(RecognizerIntent.EXTRA_LANGUAGE, get))
                speechNote = "Getting offline English speech: try again in a minute"
                end(null)
            }
            override fun onError(error: Int) { if (recognizer === r) r.startListening(ask) } // unknown: the old way
        })
    }

    /** The car's listen. Refused (heard null) while a crash countdown holds the mic: the car listens for "cancel" itself. */
    private fun listen() {
        if (!canHear() || !takeMic(Mic.TALK)) { heard(null); return }
        hear(1, cut = { heard(null) }) { said -> freeMic(Mic.TALK); heard(said?.firstOrNull()?.takeIf { it.isNotBlank() }) }
    }

    /** C2 Talk: the driver's words to the car as act talk, which treats them as said in the car. Never logged. */
    private fun talk() {
        val why = when { !connected -> "Not linked to the car"; !canHear() -> "No on-device speech or microphone"; !takeMic(Mic.TALK) -> "Microphone busy"; else -> null }
        if (why != null) { talkNote = Note(why, SystemClock.elapsedRealtime()); return }
        talking = true
        hear(1, cut = { talking = false }) { said ->
            talking = false
            freeMic(Mic.TALK)
            val t = said?.firstOrNull()?.trim()?.take(200)
            talkNote = Note(if (t.isNullOrEmpty()) speechNote ?: "Didn't catch that" else "\u201c$t\u201d", SystemClock.elapsedRealtime())
            if (!t.isNullOrEmpty()) act("talk", t)
        }
    }

    /** Gives the mic back, then lets the siren classifier take it again if Full Power still wants it. Main thread. */
    private fun freeMic(who: Int) { mic.release(who); ai.update() }

    private fun heard(text: String?) = send(Wire.line("t" to "heard", "text" to text?.take(200)))

    // ---- sensors and location: io thread, only while a player is connected ----

    /**
     * On every sealed connect: bat, place and next go again (a player that rebooted has none). The wake lock stays
     * through the 60 s grace after the socket goes, so the off timer runs on time.
     */
    private fun startSensors() {
        // isHeld, not null: after the 12 h timeout the lock is still set but no longer held, so a later connect takes it again.
        if (wake?.isHeld != true) wake = (wake ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aqua:link")).apply { acquire(12 * 3600_000L) } // a long drive
        grav = null; lastImu.clear(); lastBaro = 0L; lastBat = 0L; batSent = ""
        placeAt = 0L; placeLoc = null; placeSent = null; nextSent = null; roadSent = null; roadLoc = null
        io.removeCallbacks(calendarTick)
        io.post(calendarTick)
        io.removeCallbacks(statTick)
        ai.fps() // a new window: the first stat's rate isn't spread over the time the car was off
        io.postDelayed(statTick, 5000)
        startFixes()
        main.post { ai.car(true) } // Full Power runs only with the car on
        val sm = getSystemService(SensorManager::class.java)
        sm.unregisterListener(this)
        fun on(type: Int, us: Int) = sm.getDefaultSensor(type)?.let { sm.registerListener(this, it, us, io) }
        on(Sensor.TYPE_LINEAR_ACCELERATION, SensorManager.SENSOR_DELAY_GAME) // 50 Hz: bumps need it
        on(Sensor.TYPE_GRAVITY, SensorManager.SENSOR_DELAY_UI) // ~15 Hz: only the "up" reference for Imu.classify
        on(Sensor.TYPE_PRESSURE, 1_000_000) // 1 Hz, a hint only: baro still goes every 5 s (lastBaro)
        unregisterBattery()
        // Battery is a protected system broadcast: it still arrives with NOT_EXPORTED. The sticky intent sends the first bat.
        registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED), null, io, RECEIVER_NOT_EXPORTED)
        batteryOn = true
    }

    private var fixing = false // io thread

    /** 1 Hz location and the satellite count, once. From the player's hello (before the handshake ends) or a sealed connect. */
    private fun startFixes() {
        if (fixing || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val lm = getSystemService(LocationManager::class.java)
        val provider = if (lm.hasProvider(LocationManager.FUSED_PROVIDER)) LocationManager.FUSED_PROVIDER else LocationManager.GPS_PROVIDER
        val req = LocationRequest.Builder(1000).setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).build()
        lm.requestLocationUpdates(provider, req, io::post, this)
        lm.registerGnssStatusCallback(io::post, gnss)
        fixing = true
    }

    /** Satellites used in the fix, for the Car tab; -1 when unknown. */
    private val gnss = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(s: GnssStatus) { sats = (0 until s.satelliteCount).count { s.usedInFix(it) } }
        override fun onStopped() { sats = -1 }
    }

    private fun stopSensors() {
        io.removeCallbacks(calendarTick)
        io.removeCallbacks(statTick)
        getSystemService(LocationManager::class.java).run { removeUpdates(this@LinkService); unregisterGnssStatusCallback(gnss) }
        fixing = false; fixAcc = -1f; sats = -1
        getSystemService(SensorManager::class.java).unregisterListener(this)
        unregisterBattery()
        wake?.let { if (it.isHeld) it.release() }
        wake = null
        main.post { ai.car(false) }
    }

    private var batteryOn = false
    private var plugged: Boolean? = null // io thread
    private val battery = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level < 0 || scale <= 0) return
            val pct = level * 100 / scale
            val chg = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            if (chg != plugged) { plugged = chg; main.post { ai.update() } } // Full Power starts and stops with the charger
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
        fixAcc = l.accuracy
        lat = l.latitude; lon = l.longitude
        if (l.hasSpeed()) {
            val el = SystemClock.elapsedRealtime()
            kmh = l.speed * 3.6f; kmhAt = el
            landing.speed(el, kmh)?.let { send(Wire.line("t" to "stop", "score" to it)) }
        }
        send(Wire.line(
            "t" to "fix", "lat" to l.latitude, "lon" to l.longitude, "acc" to l.accuracy,
            "spd" to (if (l.hasSpeed()) l.speed else null),
            "brg" to (if (l.hasBearing()) l.bearing else null),
            "alt" to (if (l.hasAltitude()) l.altitude else null),
            "ts" to l.time,
        ))
        place(l)
        road(l)
    }

    private var roadAt = 0L
    private var roadLoc: Location? = null
    private var roadSent: String? = null

    /**
     * 1.1.7: the street name for the car's road line (Google's map data through the Geocoder; the public OpenStreetMap
     * server the car asks often times out). Moving only: every 15 s at most, after 100 m; sent when it changes.
     */
    private fun road(l: Location) {
        val now = System.currentTimeMillis()
        if (!Geocoder.isPresent() || !l.hasSpeed() || l.speed < 1.5f || now - roadAt < 15_000) return
        if (roadLoc?.let { it.distanceTo(l) < 100f } == true) return
        roadAt = now; roadLoc = l
        Geocoder(this).getFromLocation(l.latitude, l.longitude, 1, object : Geocoder.GeocodeListener {
            override fun onGeocode(list: MutableList<Address>) {
                val name = list.firstOrNull()?.thoroughfare?.let { NowPlaying.cut(it, 40) }?.ifBlank { null } ?: return
                io.post { if (name != roadSent) { roadSent = name; send(Wire.line("t" to "road", "name" to name)) } }
            }
            override fun onError(msg: String?) {}
        })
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
                    here = name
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
                val el = SystemClock.elapsedRealtime()
                val v = e.values
                val a = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]) / SensorManager.GRAVITY_EARTH
                val step = el / 100
                if (step != aStep) { if (aStep >= 0) blackBox(el, aPeak); aStep = step; aPeak = 0f }
                aPeak = max(aPeak, a)
                val g = grav ?: return
                Imu.forward(v, g)?.let { landing.accel(el, it) }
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

    // ---- black box and Crash Call (LINK.md › 0.9 features) ----

    /** One 100 ms step: the ring and the crash rule. Speed counts as unknown once the last fix is over 3 s old. io thread. */
    private fun blackBox(el: Long, peak: Float) {
        val v = if (kmhAt != 0L && el - kmhAt < 3000) kmh else -1f
        ring.add(System.currentTimeMillis(), v, lat, lon, peak)
        val f = crash.feed(el, v, peak) ?: return
        val csv = ring.csv() // the impact is still in the last 60 s now, not after the countdown
        main.post { crashStart(f.g, f.kmh, csv) }
    }

    /** The 60 s countdown: a loud notification, the car's countdown, a voice "cancel", and a wake lock of its own. */
    private fun crashStart(g: Float, kmhBefore: Float, csv: String) {
        if (crashEnd != 0L) return // one at a time: a countdown or a send is running
        crashEnd = SystemClock.elapsedRealtime() + CRASH_MS
        takeMic(Mic.CRASH) // held for the whole countdown: a Talk or a car listen running now stops (the car gets heard null)
        crashG = g; crashKmh = kmhBefore; crashWall = System.currentTimeMillis(); crashLat = lat; crashLon = lon; crashCsv = csv
        crashId = crashWall
        // Not tied to the link's lock: the player may die in the crash, and sensors stop 60 s after its socket goes.
        crashWake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aqua:crash")
            .apply { acquire(CRASH_MS + SEND_MS + 60_000L) }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CRASH_CHANNEL, "Crash Call", NotificationManager.IMPORTANCE_HIGH))
        nm.notify(CRASH_ID, crashNotice("Possible crash", "A Telegram message goes in 60 s unless you cancel.", counting = true))
        // ms: the time left, so the car counts to the same end instead of starting late and drifting.
        send(Wire.line("t" to "crash", "g" to Math.round(g * 10) / 10.0, "kmh" to Math.round(kmhBefore), "ms" to CRASH_MS, "id" to crashId))
        main.postDelayed(crashFire, CRASH_MS)
        // Linked, the car says a line with "cancel" in it: the Pixel's free-form recognizer would hear it and cancel itself.
        main.postDelayed(crashListenNext, if (player != null) CAR_LINE_MS else 0L)
        Log.i(TAG, "crash: countdown started") // never the place
    }

    /**
     * Cancelled here (notification, voice) or on the car ([id]: the countdown it means,
     * null from an older car); each side tells the other. CrashCancel decides. main thread.
     */
    private fun crashCancel(fromCar: Boolean, id: Long? = null) {
        val now = SystemClock.elapsedRealtime()
        val current = if (crashEnd != 0L) crashId else 0L
        // Here: null, as an older car's: the running countdown, else the message just sent (a tap that lands after the send).
        when (CrashCancel.what(if (fromCar) id else null, current, crashSentId, crashSentAt, now)) {
            CrashCancel.IGNORE -> { Log.i(TAG, "crash: cancel ignored"); return }
            CrashCancel.FALSE_ALARM -> { falseAlarm(); return }
        }
        val was = crashId
        crashEnd = 0L // counting or sending: the send loop stops at its next check
        main.removeCallbacks(crashFire)
        stopCrashListen()
        getSystemService(NotificationManager::class.java).cancel(CRASH_ID)
        crashWake?.let { if (it.isHeld) it.release() }
        crashWake = null
        if (!fromCar) send(Wire.line("t" to "crash_cancel", "id" to was))
        Log.i(TAG, "crash: cancelled ${if (fromCar) "on the car" else "on the Pixel"}")
    }

    /**
     * The crash message already went and the driver cancelled: "False alarm, I'm OK" to the owner chat, retried every
     * 20 s for 10 min, under a wake lock of its own (the countdown's may be gone). Once per message. main thread.
     */
    private fun falseAlarm() {
        crashSentAt = 0L; crashSentId = 0L
        val token = Vault.get(this, K_BOT)?.let { String(it) }
        val chat = prefs(this).getLong(K_CHAT, 0L)
        if (token.isNullOrEmpty() || chat == 0L) return
        val awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aqua:false-alarm")
            .apply { setReferenceCounted(false); acquire(SEND_MS + 60_000L) }
        Log.i(TAG, "crash: cancelled after the message, sending the false alarm")
        Thread({
            try {
                val until = SystemClock.elapsedRealtime() + SEND_MS
                while (!Tg.send(token, chat, CrashCancel.TEXT)) {
                    if (SystemClock.elapsedRealtime() + 20_000 > until) { Log.i(TAG, "crash: false alarm not sent"); break }
                    Thread.sleep(20_000)
                }
            } catch (e: InterruptedException) { } finally { awake.release() }
        }, "link-crash").start()
    }

    /** No cancel: save the ring, then Telegram to the owner, retried every 20 s for 10 min. Never a call. */
    private val crashFire = Runnable {
        if (crashEnd <= 0L) return@Runnable
        crashEnd = -1L
        stopCrashListen()
        val text = crashText()
        val csv = crashCsv
        val id = crashId
        getSystemService(NotificationManager::class.java).notify(CRASH_ID,
            crashNotice("Sending the crash message", "To your Telegram, with where the car is.", counting = false))
        Thread({
            saveBlackBox(csv)
            val token = Vault.get(this, K_BOT)?.let { String(it) }
            val chat = prefs(this).getLong(K_CHAT, 0L)
            var ok = false
            val until = SystemClock.elapsedRealtime() + SEND_MS
            while (crashEnd == -1L && !token.isNullOrEmpty() && chat != 0L) {
                ok = Tg.send(token, chat, text)
                if (ok || SystemClock.elapsedRealtime() + 20_000 > until) break
                Thread.sleep(20_000)
            }
            main.post {
                if (ok) { crashSentAt = SystemClock.elapsedRealtime(); crashSentId = id }
                if (crashEnd != -1L) { if (ok) falseAlarm(); return@post } // cancelled mid-send: correct it
                crashEnd = 0L
                val why = when { token.isNullOrEmpty() -> "No Telegram bot on the Pixel."; chat == 0L -> "The car hasn't sent the Telegram chat yet."; else -> "No signal for 10 minutes." }
                getSystemService(NotificationManager::class.java).notify(CRASH_ID,
                    if (ok) crashNotice("Crash message sent", "Telegram has it. Call 1990 if you need help.", counting = false)
                    else crashNotice("Couldn't send the crash message", "$why Call 1990 if you need help.", counting = false))
                crashWake?.let { if (it.isHeld) it.release() }
                crashWake = null
                Log.i(TAG, "crash: message ${if (ok) "sent" else "not sent"}")
            }
        }, "link-crash").start()
    }

    private fun crashText(): String {
        val at = java.text.SimpleDateFormat("HH:mm", java.util.Locale.UK).format(java.util.Date(crashWall))
        val where = if (crashLat.isNaN()) "an unknown place" else
            String.format(java.util.Locale.US, "https://maps.google.com/?q=%.5f,%.5f", crashLat, crashLon)
        return String.format(java.util.Locale.US, "Possible crash %s at %s. %d km/h before, peak %.1f g", at, where, Math.round(crashKmh), crashG)
    }

    /** filesDir/blackbox/<ts>.csv, the newest 10 kept. Off the main thread. */
    private fun saveBlackBox(csv: String) = try {
        val dir = java.io.File(filesDir, "blackbox").apply { mkdirs() }
        java.io.File(dir, "$crashWall.csv").writeText(csv)
        dir.listFiles()?.sortedByDescending { it.name }?.drop(10)?.forEach { it.delete() }
    } catch (e: IOException) { Log.w(TAG, "crash: black box not saved") }

    private fun crashNotice(title: String, text: String, counting: Boolean): Notification {
        val dial = PendingIntent.getActivity(this, 4, Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:1990"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE) // opens the dialer: never places the call
        val b = Notification.Builder(this, CRASH_CHANNEL)
            .setSmallIcon(R.drawable.ic_alert)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(Notification.CATEGORY_ALARM)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_alert), "Call 1990", dial).build())
        if (counting) b.setOngoing(true).setShowWhen(true).setWhen(System.currentTimeMillis() + CRASH_MS)
            .setUsesChronometer(true).setChronometerCountDown(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_check), "Cancel",
                PendingIntent.getService(this, 3, Intent(this, LinkService::class.java).setAction(ACTION_CRASH_CANCEL),
                    PendingIntent.FLAG_IMMUTABLE)).build())
        return b.build()
    }

    /** "Cancel" by voice on the Pixel, on-device, again until the countdown ends. Needs the microphone service type. */
    private val crashListenNext = Runnable { crashListen() }
    private fun crashListen() {
        if (crashEnd <= 0L || mic.holder != Mic.CRASH || (fgType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) == 0 || !canHear()) return
        hear(3, null) { said ->
            // The word alone, not inside a sentence: the car's own line contains "cancel".
            if (said?.any { it.trim().trimEnd('.', '!').equals("cancel", ignoreCase = true) } == true) crashCancel(fromCar = false)
            else main.postDelayed(crashListenNext, 500)
        }
    }

    private fun stopCrashListen() {
        main.removeCallbacks(crashListenNext)
        if (mic.holder == Mic.CRASH) { stopHearing(); freeMic(Mic.CRASH) }
    }

    companion object {
        /** The on-device speech language to ask for: the phone's own if it has a pack, else an English one; null if none. */
        fun speechLang(device: String, have: List<String>): String? =
            (listOf(device, "en-GB", "en-US", "en-IN")).firstOrNull { want -> have.any { it.equals(want, true) } }
                ?: have.firstOrNull { it.startsWith("en", true) }

        const val TAG = "AquaLink"
        const val PORT = 7014
        const val VIDEO_PORT = 7016
        const val OBJS_PORT = 7017 // Pixel Vision Live datagrams, Pixel → car
        private const val CHANNEL = "link"
        private const val ID = 7014
        const val K_PAIR = "pair_secret"
        const val K_GEMINI = "gemini_key"
        const val K_BOT = "bot_token"
        const val K_MAPS = "maps_key"
        const val K_BOT_SENT = "bot_sent"
        const val K_CHAT = "tg_chat" // the owner's Telegram chat, from the car's tg
        const val K_CAR_AT = "car_at" // "lat,lng" where the car last parked (C6 Walk to car); private prefs, never logged
        private const val K_RECENT = "recent" // the last 10 pinned go's sent from the Pixel (C3), "@lat,lng Name"
        private const val CRASH_CHANNEL = "crash"
        private const val CRASH_ID = 7015
        private const val CRASH_MS = 60_000L
        private const val SEND_MS = 10 * 60_000L
        private const val CAR_LINE_MS = 15_000L // the car's countdown line has been said by then
        private const val ACTION_CRASH_CANCEL = "com.iamuvin.copilot.link.CRASH_CANCEL"
        @Volatile var running = false // MainActivity's status line
        @Volatile var camType = false // the camera service type is held: Full Power can run (Settings, MainActivity)
        @Volatile var connected = false
        @Volatile var hotspot = false // the hotspot interface was found on the last look
        @Volatile var fixAcc = -1f // the last fix's accuracy in metres while fixes run, else -1
        @Volatile var sats = -1
        @Volatile var here: String? = null // the Pixel's own geocoded place name
        val flight = Flight()

        // The car's latest state (LINK.md › Car sync), for the screens. Memory only: never logged or stored.
        @Volatile var snap: JSONObject? = null
        // True only after a snap saying parked on the current 7014 session: the live view's gate fails closed (no snap, a
        // dropped link or a re-pair all read as not parked). snap itself outlives a drop, for the 60 s grace and Find my car.
        @Volatile var parkedNow = false
        @Volatile var places: JSONArray? = null
        @Volatile var acted: Acted? = null
        class Acted(val a: String, val ok: Boolean, val why: String?, val at: Long)
        @Volatile var said: Note? = null // the car's reply to the last talk
        // 1.1 I.5 My Roads: the car's last roads line, and the last complete spots answer (road name to spots). Memory only.
        @Volatile var roads: List<MyRoads.Road>? = null
        @Volatile var spots: Pair<String, List<MyRoads.Spot>>? = null
        val spotPages = MyRoads.Pages() // MainActivity starts it before act spots; the reader thread fills it
        @Volatile var warns: List<Warning>? = null // 1.1.7 D: the car's newest warnings for Trip review
        @Volatile var talkNote: Note? = null // what the Pixel heard, or why it couldn't listen
        @Volatile var talking = false

        // In the companion so MainActivity's driving() can read the Pixel's own speed before the car's first snap.
        @Volatile private var kmh = -1f // the last fix speed, km/h; written on io, read by the AI threads too
        @Volatile private var kmhAt = 0L // elapsedRealtime of that fix

        /** The last fix speed in km/h, or -1 when the last fix with a speed is over 3 s old (as the black box reads it). */
        /** 0.10 test mode (TestMode): parked checks of the AI. "Car on" = linked or inside the 60 s grace. */
        val test = TestMode()
        fun carOn() = connected || !flight.off(SystemClock.elapsedRealtime())
        fun testOn() = test.on(SystemClock.elapsedRealtime(), kmhNow() >= 5f, carOn())

        fun kmhNow(): Float { val at = kmhAt; return if (at != 0L && SystemClock.elapsedRealtime() - at < 3000) kmh else -1f }

        @Volatile private var sink: ((String) -> Unit)? = null
        private val MSG_ID = Regex("^[0-9a-f]{12}$")

        /** A line to the car if the service runs (queued on io; dropped with no player). For MsgListener. */
        fun toCar(line: String) { sink?.invoke(line) }
        private var actAt = 0L // under the companion's lock

        /**
         * A control on the Pixel: act {a, q} to the car, at most one a second (LINK.md › 1.0; the car gates too).
         * False when nothing was sent: no link, or inside the second (a refused act doesn't move the window).
         */
        fun act(a: String, q: String = ""): Boolean {
            val s = acts ?: return false
            if (!connected) return false
            synchronized(this) {
                val now = SystemClock.elapsedRealtime()
                if (actAt != 0L && now - actAt < 1000) return false
                actAt = now
            }
            val cid = Wire.nonce().take(16) // 16 random hex: resends carry the same one, the car runs it once
            s(cid, Wire.line("t" to "act", "a" to a, "q" to q, "cid" to cid))
            return true
        }
        @Volatile private var acts: ((String, String) -> Unit)? = null

        const val K_MUSIC = "music_ctl" // the car's media and the Drive tab's music buttons
        const val K_NP = "now_playing" // 1.1 H: np and the cover to the car (also needs K_MUSIC); off until seen on the Pixel
        const val K_ROADS_CAR = "roads_car" // a car has sent roads: My Roads shows only from then on (car 1.1.1 doesn't answer yet)
        const val K_ROADS = "my_roads" // 1.1 I.5: the Map tab's My Roads section; off until seen with a 1.1 car
        const val K_REVIEW_CAR = "review_car" // 1.1.7 D: a car has sent warns (its trip_review switch is on): Trip review shows from then on
        const val K_MAP_DARK = "map_dark" // 1.1 F.3: the Map tab's map follows the phone's dark theme; off until seen with tiles
        const val K_STAT = "stat" // stat to the car while Full Power runs
        const val K_FAST = "link_fast" // 1.0.0 final: the 6 s dead rule and act resends (to a car that acks)
        const val K_LIVE = "live_view" // 1.0.0 final: the parked live camera view on 7016
        private const val DEAD_MS = 6000 // 1.0.0 final: no line from the car for 6 s = dead
        private var mediaDenied = false // main thread: "no notification access" logged once

        /**
         * [a] (Music.action) on the Pixel's own media session, through MsgListener's notification access: the car's media
         * and the Drive tab. Never the car's player. Null when done, else why not. Never logs what is playing. Main thread.
         */
        fun media(c: Context, a: String): String? {
            if (!prefs(c).getBoolean(K_MUSIC, true)) return "Music control is off in Settings"
            val list = try {
                c.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(c, MsgListener::class.java))
            } catch (e: SecurityException) {
                if (!mediaDenied) { mediaDenied = true; Log.i(TAG, "media: no notification access") }
                return "Allow notification access: Settings › Messages to the car"
            }
            val mc = list.getOrNull(Music.pick(list.map { it.playbackState?.state ?: 0 })) ?: return "Nothing playing on the Pixel"
            val playing = Music.playing(mc.playbackState?.state ?: 0)
            val t = mc.transportControls
            when (Music.action(a, playing)) {
                "play" -> t.play(); "pause" -> t.pause(); "next" -> t.skipToNext(); "previous" -> t.skipToPrevious()
                else -> return null
            }
            Log.i(TAG, "media: $a on the ${if (playing) "playing" else "top"} session of ${list.size}")
            return null
        }

        /** act go, and a pinned one ("@lat,lng Name") goes into the recent list. */
        fun go(c: Context, q: String): Boolean {
            if (!act("go", q)) return false
            if (q.startsWith("@")) synchronized(this) {
                val p = prefs(c)
                val list = recents(c)
                p.edit().putString(K_RECENT, JSONArray(Rules.recent(list, q, 10)).toString()).apply()
            }
            return true
        }

        fun recents(c: Context): List<String> = try {
            JSONArray(prefs(c).getString(K_RECENT, "[]")).let { a -> (0 until a.length()).map { a.getString(it) } }
        } catch (e: Exception) { emptyList() }

        /** Start Talk in the service (one path with the notification's action). */
        fun talk(c: Context) = c.startService(Intent(c, LinkService::class.java).setAction(ACTION_TALK))

        fun prefs(c: Context) = c.getSharedPreferences("link", MODE_PRIVATE)

        private const val EXTRA_MIC = "mic"
        private const val EXTRA_CAM = "cam"
        private const val ACTION_DISMISSED = "com.iamuvin.copilot.link.LIVE_DISMISSED"
        private const val ACTION_TALK = "com.iamuvin.copilot.link.TALK"
        private const val ACTION_HOME = "com.iamuvin.copilot.link.HOME"
        private const val ACTION_MUTE = "com.iamuvin.copilot.link.MUTE"
        private const val MAPS = "com.google.android.apps.maps"
        // AOSP tethering's sticky broadcast (TetheringManager, a system API, so no public constant). Not in the SDK's
        // broadcast list: [UNVERIFIED on the 8a] until `dumpsys activity broadcasts` shows it after a hotspot toggle.
        private const val TETHER_STATE_CHANGED = "android.net.conn.TETHER_STATE_CHANGED"

        /**
         * [mic] and [cam] only from the app in the foreground: Android refuses those service types from the background.
         * A running service gets a plain startService: onStartCommand may then return without startForeground (nothing
         * to repost), which startForegroundService would punish with a ForegroundServiceDidNotStartInTimeException.
         */
        fun start(c: Context, mic: Boolean = false, cam: Boolean = false) = Intent(c, LinkService::class.java)
            .putExtra(EXTRA_MIC, mic).putExtra(EXTRA_CAM, cam).let {
            if (running) c.startService(it) else c.startForegroundService(it)
        }
    }
}
