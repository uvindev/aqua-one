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
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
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
    @Volatile private var fails = 0 // reconnect backoff step: 0.5, 1, 2, 4 s
    private val napLock = Object()
    private var woken = false // guarded by napLock: a wake that came while the loop wasn't napping still counts
    /** The Wi-Fi network the socket is bound to (null: none, as on a debug host over another route). */
    @Volatile var net: Network? = null
        private set
    /** elapsedRealtime when the loop first found the Wi-Fi gateway after the last resume (start log). */
    @Volatile var gatewayAt = 0L

    private class Session(val out: OutputStream, val key: ByteArray) {
        var sent = 0L
        var received = 0L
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
                    s.soTimeout = 30_000 // the Pixel answers every ping (10 s): 30 s of silence means it's gone
                    if (!secret(c).contentEquals(secret)) return@use // re-paired during the handshake: the old secret proves nothing now
                    val sess = Session(out, sessionKey(secret, nCar, nPixel))
                    session = sess
                    device = ok.optString("device", "Pixel").take(40)
                    connected = true; state = "connected to $device"
                    fails = 0
                    MainActivity.prefs(c).edit().putBoolean("link_paired", true).apply()
                    main.post { onState(true) }
                    val pinger = Thread { while (running && session === sess) { hold(10_000); if (session === sess) send(JSONObject().put("t", "ping")) } }
                        .apply { isDaemon = true; start() }
                    try {
                        while (running) {
                            val line = readLine(inp) ?: break
                            sess.received++
                            val body = open(sess.key, FROM_PIXEL, sess.received, line) // a bad tag or counter ends the connection
                            val j = parse(body) ?: continue
                            if (j.optString("t") != "pong") main.post { onMessage(j) }
                        }
                    } finally { pinger.interrupt() }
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

    /** 0.5, 1, 2, 4 s, then 4 s until a connection or a wake resets it (the screen is on whenever the loop runs). */
    private fun backoff(): Long = 500L shl minOf(fails++, 3)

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

        /** K = HMAC-SHA256(secret, "aqua-link-v3" ‖ nCar ‖ nPixel). */
        fun sessionKey(secret: ByteArray, nCar: ByteArray, nPixel: ByteArray) = hmac(secret, "aqua-link-v3".toByteArray() + nCar + nPixel)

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
        private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
