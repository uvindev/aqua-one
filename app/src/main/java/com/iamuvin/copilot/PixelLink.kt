package com.iamuvin.copilot

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The car's side of Aqua One Link (docs/LINK.md v3): a TCP client to the Pixel at the Wi-Fi gateway, port 7014.
 * Paired once by a QR of a 256-bit secret; every connection proves it both ways (the Pixel first, so nothing unproven
 * at the gateway is ever trusted), then every line is AES-256-GCM sealed with a session key, a random IV, and the
 * direction and a counter as associated data. Messages reach [onMessage] on the main thread. Silent with no Pixel.
 */
class PixelLink(private val c: Context, private val onMessage: (JSONObject) -> Unit, private val onState: (Boolean) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    @Volatile private var socket: Socket? = null
    @Volatile private var session: Session? = null
    @Volatile var connected = false
        private set
    @Volatile var device = ""
        private set
    @Volatile private var paused = false // screen off (ACC off): no connection until resume()
    @Volatile private var fails = 0 // reconnect backoff step ([Backoff]): 0.5, 1, 2 s
    private val napLock = Object()
    private var woken = false // guarded by napLock: a wake that came while the loop wasn't napping still counts
    /** The Wi-Fi network the socket is bound to (null: none, as on a debug host over another route). */
    @Volatile var net: Network? = null
        private set
    /** elapsedRealtime when the loop first found the Wi-Fi gateway after the last resume (start log). */
    @Volatile var gatewayAt = 0L
    /** Round trip and clock offset from pong {ts, px} (1.0.0 final): [ClockSync.rttMs], [ClockSync.offsetMs]. */
    val clock = ClockSync()
    /** The Pixel's last stat (LINK.md › Pixel status): thermal 0-6 and vision fps, at [statAt] (elapsedRealtime; 0 = none). */
    @Volatile var thermal = -1
    @Volatile var fps = -1.0
    @Volatile var statAt = 0L
    /** Vision Live's stat fields (LINK.md › Pixel status): camera fps, inference ms p50 and p95, detection passes a second; -1 = not sent. */
    @Volatile var cf = -1.0
    @Volatile var i50 = -1.0
    @Volatile var i95 = -1.0
    @Volatile var pps = -1.0
    /** The newest objs line, latest-wins (never queued to the main thread at 15 Hz); null until one arrives. */
    @Volatile var objs: JSONObject? = null
    /** Pixel Vision's objects on the car's clock (Part 4), fed on the reader thread; [onObjs] runs there after each objs (Captain Live). */
    val vision = VisionTrack()
    @Volatile var onObjs: ((Long) -> Unit)? = null

    // ---- Pixel Vision Live (LINK.md › Pixel Vision Live 1.0.0, UDP 7017): asked for after ok when vision_live is on ----
    /** Both transports' one input (one seq rule) and the UDP/TCP choice; reset with each session. */
    val vin = VliveIn()
    val transport = Transport()
    /** What Road View draws, fed with every accepted pass once the clock is synced. */
    val scene = RoadScene()
    /** Accepted passes (car elapsedRealtime), and each one's age on arrival in ms (Pixel now − t) for Diagnostics and the self-test. */
    val passes = Window()
    val arrivalAges = Window()
    /** When a pass was last accepted (car elapsedRealtime); 0 = none this session. */
    @Volatile var passAt = 0L
    /** This session asked for Vision Live (vision_live on at ok). */
    @Volatile var live = false
    /** elapsedRealtime the TCP fallback was last logged on, 0 = not this session (the self-test's "TCP fallback active and logged"). */
    @Volatile var tcpLoggedAt = 0L
    /** Runs after each pass that reached [scene] (Road View wakes its render thread). */
    @Volatile var onScene: (() -> Unit)? = null
    /** Pixel time now in ns (car time + the clock offset), for the prediction to draw time. */
    fun pixelNowNs() = SystemClock.elapsedRealtimeNanos() + clock.offsetMs * 1_000_000L
    /** The Pixel's address on the live 7014 socket (LiveCam's 7016 goes to the same peer), or null. */
    val peer: InetAddress? get() = if (connected) socket?.inetAddress else null
    /** The Pixel has shown it acks (an ack, or a pong with px): only then are commands resent (an older one would run each resend). */
    @Volatile private var acks = false
    private val cids = CidSet() // the Pixel's act cids: one set across reconnects, as the Pixel resends across one

    private val pending = LinkedHashMap<String, Resend.Pend>() // cid → an unacked command; guarded by itself

    private class Session(val out: OutputStream, val key: ByteArray, val objsKey: ByteArray) {
        var sent = 0L
        var received = 0L
        @Volatile var udp: DatagramSocket? = null
    }

    // Socket writes never run on the main thread (NetworkOnMainThreadException): one writer thread, in order.
    // [stop] quits it, so a destroyed cockpit leaves no idle thread behind.
    private val writerThread = HandlerThread("pixel-write").apply { start() }
    private val writer = Handler(writerThread.looper)

    fun start() {
        if (running) return
        running = true
        instance = this
        Thread(::loop, "pixel-link").start()
    }

    fun stop() { running = false; kick(); wake(); writerThread.quitSafely() } // queued writes still go out first

    /** Ends the live session (a new pairing QR makes it worthless). */
    fun kick() { try { socket?.close() } catch (e: Exception) { } }

    /** Cuts the loop's current nap and restarts the backoff at 0.5 s (Wi-Fi came up or changed, screen on). */
    fun wake() { fails = 0; synchronized(napLock) { woken = true; napLock.notifyAll() } }

    /** Screen on: the old socket is dead after the sleep, so drop it at once and reconnect now. */
    fun resume() { paused = false; gatewayAt = 0L; kick(); wake() }

    /** Screen off: a sealed bye (docs/LINK.md, car on and off), then no connection until [resume]. */
    fun bye() {
        paused = true
        if (send(BYE)) writer.post { kick() } else kick() // the writer is in order: the bye goes out before the close
    }

    /** Queues one sealed message if connected; false otherwise (the caller falls back). */
    fun send(j: JSONObject): Boolean = send(j.toString())

    /**
     * A car → Pixel command (listen, ask, look, msg_read, msg_reply, crash_cancel, media; LINK.md › Command ids) with a
     * fresh cid (or the cid [j] already carries: a retry the Pixel must run at most once), resent with the same cid until
     * acked (Fast link on). False with no session: the caller falls back.
     * [expired] runs on the writer thread if the resend window closes without an ack (crash_cancel is owed again).
     */
    fun command(j: JSONObject, expired: (() -> Unit)? = null): Boolean {
        val cid = j.optString("cid").ifEmpty { hex(ByteArray(8).also(SecureRandom()::nextBytes)) }
        val body = j.put("cid", cid).toString()
        synchronized(pending) { pending[cid] = Resend.Pend(body, SystemClock.elapsedRealtime(), expired) } // before the write: an ack can't beat it
        if (!send(body)) { synchronized(pending) { pending.remove(cid) }; return false }
        writer.removeCallbacks(resend); writer.postDelayed(resend, 250)
        return true
    }

    /** Every 250 ms while a command waits for its ack ([Resend]); a tick with no session doesn't count. Writer thread. */
    private val resend = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val again = Resend.may(fast(), session != null, acks)
            val gone = synchronized(pending) {
                Resend.tick(pending, again, now) { send(it) }.also { if (pending.isNotEmpty()) writer.postDelayed(this, 250) }
            }
            gone.forEach { it.expired?.invoke() }
        }
    }

    /** One ping now with ts (the self-test's round trips). False with no session or Fast link off (the Pixel would then go to 6 s). */
    fun ping(): Boolean = fast() && send("{\"t\":\"ping\",\"ts\":${SystemClock.elapsedRealtime()}}")

    private fun fast() = MainActivity.prefs(c).getBoolean("link_fast", true)

    /** The same for a JSON line built without org.json (places, [placesLine]). Brackets inside strings go: [unbracket]. */
    fun send(body: String): Boolean {
        val s = session ?: return false
        writer.post {
            try { synchronized(s) { s.sent++; s.out.write((seal(s.key, TO_PIXEL, s.sent, unbracket(body)) + "\n").toByteArray()); s.out.flush() } }
            catch (e: Exception) { try { s.out.close() } catch (x: Exception) { } } // this session's socket only, never a newer one
        }
        return true
    }

    private fun loop() {
        while (running) {
            if (paused) { state = "paused (screen off)"; nap(60_000); continue }
            val secret = secret(c)
            val gw = gateway()
            if (secret == null) { state = "not paired"; nap(10_000); continue }
            if (gw == null) { state = "no Wi-Fi gateway"; nap(backoff()); continue } // the Wi-Fi callback wakes it
            if (gatewayAt == 0L) gatewayAt = SystemClock.elapsedRealtime()
            var cut: Runnable? = null
            try {
                Socket().use { s ->
                    socket = s
                    if (!running) return
                    if (paused) return@use
                    net = wifi()?.also { it.bindSocket(s) } // over the Wi-Fi, never a default route elsewhere (Bluetooth tethering, mobile)
                    s.connect(InetSocketAddress(gw, PORT), 3000)
                    s.soTimeout = 5_000
                    // The whole handshake has 5 s, not 5 s per read. It closes only its own socket, never a later one.
                    cut = Runnable { if (session == null) try { s.close() } catch (e: Exception) { } }.also { writer.postDelayed(it, 5_000) }
                    val inp = s.getInputStream().buffered()
                    val out = s.getOutputStream()
                    fun plain(j: JSONObject) { out.write((j.toString() + "\n").toByteArray()); out.flush() }
                    val nCar = ByteArray(16).also(SecureRandom()::nextBytes)
                    plain(JSONObject().put("t", "hello").put("v", 3).put("n", hex(nCar)))
                    val chal = parse(readLine(inp) ?: return@use) ?: JSONObject()
                    val nPixel = chal.optString("n").takeIf { Regex("^[0-9a-f]{32}$").matches(it) }?.let(::unhex)
                    if (chal.optString("t") != "chal" || nPixel == null || !same(chal.optString("mac"), proof(secret, "pixel", nCar, nPixel))) {
                        state = if (chal.optString("t") == "bad") "the Pixel isn't paired: show the QR again" else "something at the gateway isn't the paired Pixel"
                        hold(60_000); return@use
                    }
                    plain(JSONObject().put("t", "auth").put("mac", proof(secret, "player", nCar, nPixel)))
                    val ok = parse(readLine(inp) ?: return@use) ?: JSONObject()
                    if (ok.optString("t") != "ok") { state = "the Pixel refused: pair again"; hold(60_000); return@use }
                    // 1.0.0 final: a ping every 2 s with ts, dead after 6 s without a line. Fast link off: 10 s pings, 30 s, as before.
                    val fast = fast()
                    s.soTimeout = if (fast) 6_000 else 30_000
                    if (!secret(c).contentEquals(secret)) return@use // re-paired during the handshake: the old secret proves nothing now
                    val sess = Session(out, sessionKey(secret, nCar, nPixel), sessionKey(secret, nCar, nPixel, VliveWire.LABEL))
                    vision.reset() // this session's Pixel may not run Vision: no "Vision paused" until its first objs
                    vin.reset(); scene.clear(); passes.clear(); arrivalAges.clear(); passAt = 0L; tcpLoggedAt = 0L; cf = -1.0; i50 = -1.0; i95 = -1.0; pps = -1.0
                    // This session's Pixel may be another app or a rebooted one: no resends until it shows it acks, no old clock offset.
                    acks = false; clock.reset()
                    session = sess
                    device = ok.optString("device", "Pixel").take(40)
                    connected = true; state = "connected to $device"
                    fails = 0
                    MainActivity.prefs(c).edit().putBoolean("link_paired", true).apply()
                    main.post { onState(true) }
                    // Vision Live: asked for on every session while the switch is on; a Pixel without it ignores the line and
                    // keeps the 15 Hz objs, which still feed everything below.
                    live = MainActivity.prefs(c).getBoolean("vision_live", false)
                    val peer = s.inetAddress
                    if (live) Thread({ udpLoop(sess, peer) }, "vision-live").apply { isDaemon = true; start() }
                    val heard = longArrayOf(SystemClock.elapsedRealtime())
                    // The first ping 2 s after ok: the snap and places go first. The pinger closes this socket (never a newer
                    // one) after 6 s with no line, as a backstop to the read timeout.
                    val pinger = Thread {
                        while (running && session === sess) {
                            hold(if (fast) 2_000 else 10_000)
                            if (session !== sess) break
                            if (fast && SystemClock.elapsedRealtime() - heard[0] > 6_000) { try { s.close() } catch (e: Exception) { }; break }
                            send(if (fast) "{\"t\":\"ping\",\"ts\":${SystemClock.elapsedRealtime()}}" else "{\"t\":\"ping\"}")
                        }
                    }.apply { isDaemon = true; start() }
                    try {
                        while (running) {
                            val line = readLine(inp) ?: break
                            val now = SystemClock.elapsedRealtime()
                            heard[0] = now
                            sess.received++
                            val body = open(sess.key, FROM_PIXEL, sess.received, line) // a bad tag or counter ends the connection
                            val j = parse(body) ?: continue
                            when (j.optString("t")) {
                                "pong" -> if (j.has("px")) { acks = true; clock.pong(j.optLong("ts"), j.optLong("px"), now) } else acks = false
                                "ack" -> { acks = true; synchronized(pending) { pending.remove(j.optString("cid")) } }
                                "stat" -> {
                                    thermal = j.optInt("th", -1); fps = j.optDouble("fps", -1.0)
                                    cf = j.optDouble("cf", -1.0); i50 = j.optDouble("i50", -1.0); i95 = j.optDouble("i95", -1.0); pps = j.optDouble("pps", -1.0)
                                    statAt = now
                                }
                                // The TCP fallback's copy of a pass (only after the car asked): the same input and seq rule as UDP.
                                "objv" -> if (live) j.optJSONObject("p")?.let { vin.tcp(it.toString()) }?.let { pass(it, now) }
                                "objs" -> {
                                    objs = j
                                    // At most 12 parsed (VisionTrack.MAX); System › Features › Pixel Vision objects off: only the line is kept.
                                    if (MainActivity.prefs(c).getBoolean("vision_objs", true)) {
                                        val a = j.optJSONArray("o")
                                        val o = (0 until minOf(a?.length() ?: 0, VisionTrack.MAX)).mapNotNull { i -> a?.optJSONObject(i)?.let {
                                            Obj(it.optInt("id", -1), it.optString("k"), it.optDouble("d"), it.optDouble("x"), it.optDouble("v", 0.0)) } }
                                        vision.feed(j.optLong("ts"), clock.offsetMs, clock.count > 0, o, now)
                                        onObjs?.invoke(now)
                                    }
                                }
                                else -> {
                                    // Command ids: an act with a cid is acked at once, every time, and runs once (the last 64).
                                    // An act without one (an older Pixel) just runs.
                                    val cid = j.optString("cid")
                                    if (j.optString("t") == "act" && CidSet.CID.matches(cid)) {
                                        send("{\"t\":\"ack\",\"cid\":\"$cid\"}")
                                        if (cids.seen(cid)) continue
                                    }
                                    main.post { onMessage(j) }
                                }
                            }
                        }
                    } finally { pinger.interrupt(); sess.udp?.close() }
                }
            } catch (e: Exception) {
                state = "no Pixel (${e.javaClass.simpleName})"
            } finally {
                cut?.let(writer::removeCallbacks)
                session = null; socket = null
                if (connected) { connected = false; main.post { onState(false) } }
            }
            nap(backoff())
        }
    }

    /**
     * The 7017 receiver for one session: bound to the Pixel's Wi-Fi network, every datagram checked by [VliveIn] (source =
     * the 7014 peer, size, seq, seal, s, JSON), and every 500 ms at most the TCP fallback rule ([Transport]). Ends with the
     * session (its socket closes) or the switch going off.
     */
    private fun udpLoop(sess: Session, peer: InetAddress) {
        try {
            DatagramSocket(null).use { ds ->
                sess.udp = ds
                if (session !== sess) return
                ds.reuseAddress = true
                net?.bindSocket(ds) // the Pixel's Wi-Fi only, as 7014
                ds.bind(InetSocketAddress(VliveWire.PORT))
                ds.soTimeout = 500
                transport.start(SystemClock.elapsedRealtime())
                send("{\"t\":\"vlive\",\"tcp\":false}")
                Log.i(MainActivity.TAG, "vision: transport UDP")
                val buf = ByteArray(VliveWire.MAX + 1) // one byte over: a longer datagram reads as too long
                val pk = DatagramPacket(buf, buf.size)
                while (running && session === sess && MainActivity.prefs(c).getBoolean("vision_live", false)) {
                    pk.setLength(buf.size)
                    val got = try { ds.receive(pk); true } catch (e: SocketTimeoutException) { false }
                    val now = SystemClock.elapsedRealtime()
                    if (got) {
                        val before = vin.udpAt
                        val fromPeer = pk.address == peer
                        if (!fromPeer && vin.drops[VliveIn.SRC] == 0L) Log.i(MainActivity.TAG, "vision: a datagram from ${pk.address?.hostAddress}, not the 7014 peer ${peer.hostAddress}: dropped (each one is counted)")
                        val p = vin.udp(sess.objsKey, buf, pk.length, fromPeer, now)
                        if (vin.udpAt != before && transport.datagram() == false) { send("{\"t\":\"vlive\",\"tcp\":false}"); Log.i(MainActivity.TAG, "vision: transport UDP") }
                        if (p != null) pass(p, now)
                    }
                    val runs = statAt > 0 && now - statAt < 15_000 && pps > 0
                    if (transport.tick(now, vin.udpAt, runs && connected) == true) {
                        send("{\"t\":\"vlive\",\"tcp\":true}"); tcpLoggedAt = now
                        Log.i(MainActivity.TAG, "vision: transport TCP")
                    }
                }
                // Switched off mid-session: the contract has no "vlive off", and this Pixel has stopped its 15 Hz objs for
                // the session, so a new session (no vlive) brings them back at once.
                if (running && session === sess) { Log.i(MainActivity.TAG, "vision: Vision Live switched off, reconnecting for the 15 Hz objs"); kick() }
            }
        } catch (e: Exception) {
            if (session === sess) Log.i(MainActivity.TAG, "vision: 7017 receiver stopped (${e.javaClass.simpleName})")
        }
    }

    /** One accepted pass, from either transport (reader or receiver thread): the tracker path, Captain Live and Road View. */
    private fun pass(p: Pass, now: Long) {
        passAt = now
        passes.add(now)
        val synced = clock.count > 0
        if (synced) { arrivalAges.add(now, (pixelNowNs() - p.t) / 1e6); scene.feed(p, now); onScene?.invoke() }
        if (!MainActivity.prefs(c).getBoolean("vision_objs", true)) return
        // Z from our bumper is the gap; closing = −vZ (VisionTrack and Captain Live's own frame: d ahead, v closing).
        vision.feed(p.t / 1_000_000L, clock.offsetMs, synced, p.o.map { Obj(it.id, it.k, it.z, it.x, -it.vz) }, now)
        onObjs?.invoke(now)
    }

    /** 0.5, 1, 2 s, then 2 s until a connection or a wake resets it (the screen is on whenever the loop runs). */
    private fun backoff(): Long = Backoff.ms(fails++, fast())

    /** The Wi-Fi network's default gateway: the Pixel when the car is on its hotspot. */
    private fun gateway(): InetAddress? {
        // QA on the emulator: debug builds may point at tools/qa/fake_pixel.py on the Mac (10.0.2.2). Release never does.
        if (BuildConfig.DEBUG) MainActivity.prefs(c).getString("link_host", null)?.let { return try { InetAddress.getByName(it) } catch (e: Exception) { null } }
        val net = wifi() ?: return null
        return c.getSystemService(ConnectivityManager::class.java)?.getLinkProperties(net)?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }?.gateway
    }

    /** The Wi-Fi network (the Pixel's hotspot), or null. */
    private fun wifi(): Network? {
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return null
        @Suppress("DEPRECATION") // the callback replacement needs a listener; one lookup per connect is enough
        return cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }

    /** The loop's sleep: [wake] cuts it short. */
    private fun nap(ms: Long) = synchronized(napLock) {
        if (!woken) try { napLock.wait(ms) } catch (e: InterruptedException) { }
        woken = false
    }

    /** A sleep no wake cuts short: the 60 s after a wrong or refusing Pixel, and the pinger. */
    private fun hold(ms: Long) = try { Thread.sleep(ms) } catch (e: InterruptedException) { }

    companion object {
        const val PORT = 7014
        private const val BYE = "{\"t\":\"bye\"}"
        private const val MAX_LINE = 4096
        const val FROM_PIXEL: Byte = 0x01
        const val TO_PIXEL: Byte = 0x02
        @Volatile var state = "not started" // System › Diagnostics
        @Volatile private var instance: PixelLink? = null

        /** The paired link secret (32 bytes), or null. Stored base64url, wrapped with the Android Keystore (Vault). */
        fun secret(c: Context): ByteArray? = Vault.get(c, "link_secret")
            ?.let { try { Base64.getUrlDecoder().decode(it).takeIf { b -> b.size == 32 } } catch (e: Exception) { null } }

        /**
         * A new secret (base64url, as stored), for the QR of [deepLink] and the car code; the old secret goes, and so does
         * any live session. Null if the Keystore couldn't store it: the old secret is still revoked, and there is no QR to show.
         */
        fun newPairing(c: Context): String? {
            val k = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))
            val stored = Vault.put(c, "link_secret", k)
            if (!stored) Vault.remove(c, "link_secret")
            MainActivity.prefs(c).edit().putBoolean("link_paired", false).apply()
            instance?.kick()
            if (!stored) { Log.w(MainActivity.TAG, "link: pairing secret not stored, old one revoked"); return null }
            Log.i(MainActivity.TAG, "link: new pairing secret made") // never the secret
            return k
        }

        fun deepLink(k: String) = "aquaone-link://pair?k=$k"

        /**
         * The `places` line (docs/LINK.md, car sync): Home first as "home", then saved places by name, at most 18 in all,
         * coordinates rounded to 5 decimals (about 1 m), names with [ ] { } as ( ) and cut to 40 code points, so the body
         * carries only its own brackets (the parse limit counts brackets inside strings too). 18 is what fits under 4 KB
         * sealed with 40-character names in a 3-byte UTF-8 script (LogicTest.carSyncSize). [saved] is name to "lat,lng";
         * a value that doesn't parse is skipped. Built by hand so a JVM test can measure the exact bytes (org.json is a stub there).
         */
        fun placesLine(home: String?, saved: List<Pair<String, String>>): String {
            fun at(v: String?): Pair<Double, Double>? {
                val p = v?.split(',')?.takeIf { it.size == 2 } ?: return null
                val la = p[0].trim().toDoubleOrNull() ?: return null
                val lo = p[1].trim().toDoubleOrNull() ?: return null
                return if (la in -90.0..90.0 && lo in -180.0..180.0) Math.round(la * 1e5) / 1e5 to Math.round(lo * 1e5) / 1e5 else null
            }
            fun str(s: String) = buildString {
                append('"')
                val b = s.replace('[', '(').replace('{', '(').replace(']', ')').replace('}', ')')
                val n = if (b.codePointCount(0, b.length) <= 40) b else b.substring(0, b.offsetByCodePoints(0, 40))
                for (ch in n) when {
                    ch == '"' || ch == '\\' -> append('\\').append(ch)
                    ch < ' ' -> append(String.format(java.util.Locale.ROOT, "\\u%04x", ch.code))
                    else -> append(ch)
                }
                append('"')
            }
            val all = listOfNotNull(at(home)?.let { "home" to it }) +
                saved.filter { it.first != "home" }.sortedBy { it.first }.mapNotNull { (n, v) -> at(v)?.let { n to it } }
            return all.take(18).joinToString(",", "{\"t\":\"places\",\"p\":[", "]}") { (n, c) -> "{\"n\":${str(n)},\"la\":${c.first},\"lo\":${c.second}}" }
        }

        /**
         * Both sides refuse a line with more than 32 `[` or `{`, counting those inside strings ([parse]), so free text
         * (a road name, a destination, a reply) could get a whole line dropped. Inside JSON strings, `[` `{` become `(`
         * and `]` `}` become `)`; the line's own brackets stay. Same mapping as [placesLine], same byte length.
         */
        fun unbracket(json: String): String {
            val b = StringBuilder(json.length)
            var inStr = false; var esc = false
            for (ch in json) b.append(when {
                esc -> { esc = false; ch }
                inStr && ch == '\\' -> { esc = true; ch }
                ch == '"' -> { inStr = !inStr; ch }
                inStr && (ch == '[' || ch == '{') -> '('
                inStr && (ch == ']' || ch == '}') -> ')'
                else -> ch
            })
            return b.toString()
        }

        /** Shown under the QR and on the Pixel's confirm screen: the first 6 hex digits of SHA-256(secret), upper case. */
        fun fingerprint(secret: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(secret)).take(6).uppercase()

        /**
         * A peer's JSON line, or null. org.json parses recursively, so deep nesting could overflow the stack
         * (an Error, which would kill the app): more than 32 brackets is refused unparsed, and any Throwable reads as null.
         */
        fun parse(line: String): JSONObject? {
            if (line.count { it == '[' || it == '{' } > 32) return null
            return try { JSONObject(line) } catch (e: Throwable) { null }
        }

        /** One line of at most 4 KB; longer drops the connection before it can fill memory. Null at end of stream. */
        fun readLine(inp: InputStream): String? {
            val b = ByteArrayOutputStream()
            while (true) {
                val ch = inp.read()
                if (ch < 0) return if (b.size() == 0) null else b.toString("UTF-8")
                if (ch == '\n'.code) return b.toString("UTF-8")
                if (b.size() >= MAX_LINE) throw IOException("line over 4 KB")
                b.write(ch)
            }
        }

        private fun hmac(key: ByteArray, msg: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(msg) }

        /** Each side's proof: HMAC-SHA256(secret, "role:nCarHex:nPixelHex") as hex. */
        fun proof(secret: ByteArray, role: String, nCar: ByteArray, nPixel: ByteArray) = hex(hmac(secret, "$role:${hex(nCar)}:${hex(nPixel)}".toByteArray()))

        /** K = HMAC-SHA256(secret, [label] ‖ nCar ‖ nPixel): "aqua-link-v3" on 7014, "aqua-video-v1" on 7016 (LiveCam). */
        fun sessionKey(secret: ByteArray, nCar: ByteArray, nPixel: ByteArray, label: String = "aqua-link-v3") = hmac(secret, label.toByteArray() + nCar + nPixel)

        /** Constant-time comparison of two proofs. */
        fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

        private fun aad(dir: Byte, counter: Long) = byteArrayOf(dir) + ByteBuffer.allocate(8).putLong(counter).array()

        /** base64(iv ‖ AES-256-GCM(K, iv, json, aad = direction ‖ counter)); [iv] is random unless a test fixes it. */
        fun seal(key: ByteArray, dir: Byte, counter: Long, plain: String, iv: ByteArray = ByteArray(12).also(SecureRandom()::nextBytes)): String {
            val gcm = Cipher.getInstance("AES/GCM/NoPadding")
            gcm.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            gcm.updateAAD(aad(dir, counter))
            return Base64.getEncoder().encodeToString(iv + gcm.doFinal(plain.toByteArray()))
        }

        /** The json in a sealed line, checked against the expected direction and counter; throws otherwise. */
        fun open(key: ByteArray, dir: Byte, counter: Long, line: String): String {
            val all = Base64.getDecoder().decode(line.trim())
            if (all.size < 12 + 16) throw IOException("short")
            val gcm = Cipher.getInstance("AES/GCM/NoPadding")
            gcm.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, all, 0, 12))
            gcm.updateAAD(aad(dir, counter))
            return String(gcm.doFinal(all, 12, all.size - 12))
        }

        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
