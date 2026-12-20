package com.iamuvin.copilot

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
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

    private class Session(val out: OutputStream, val key: ByteArray) {
        var sent = 0L
        var received = 0L
    }

    // Socket writes never run on the main thread (NetworkOnMainThreadException): one writer thread, in order.
    private val writer by lazy { HandlerThread("pixel-write").apply { start() }.let { Handler(it.looper) } }

    fun start() {
        if (running) return
        running = true
        instance = this
        Thread(::loop, "pixel-link").start()
    }

    fun stop() { running = false; kick() }

    /** Ends the live session (a new pairing QR makes it worthless). */
    fun kick() { try { socket?.close() } catch (e: Exception) { } }

    /** Queues one sealed message if connected; false otherwise (the caller falls back). */
    fun send(j: JSONObject): Boolean {
        val s = session ?: return false
        writer.post {
            try { synchronized(s) { s.sent++; s.out.write((seal(s.key, TO_PIXEL, s.sent, j.toString()) + "\n").toByteArray()); s.out.flush() } }
            catch (e: Exception) { try { s.out.close() } catch (x: Exception) { } } // this session's socket only, never a newer one
        }
        return true
    }

    private fun loop() {
        while (running) {
            val secret = secret(c)
            val gw = gateway()
            if (secret == null || gw == null) { state = if (secret == null) "not paired" else "no Wi-Fi gateway"; nap(10_000); continue }
            var cut: Runnable? = null
            try {
                Socket().use { s ->
                    socket = s
                    if (!running) return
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
                        nap(60_000); return@use
                    }
                    plain(JSONObject().put("t", "auth").put("mac", proof(secret, "player", nCar, nPixel)))
                    val ok = parse(readLine(inp) ?: return@use) ?: JSONObject()
                    if (ok.optString("t") != "ok") { state = "the Pixel refused: pair again"; nap(60_000); return@use }
                    s.soTimeout = 30_000 // the Pixel answers every ping (10 s): 30 s of silence means it's gone
                    if (!secret(c).contentEquals(secret)) return@use // re-paired during the handshake: the old secret proves nothing now
                    val sess = Session(out, sessionKey(secret, nCar, nPixel))
                    session = sess
                    device = ok.optString("device", "Pixel").take(40)
                    connected = true; state = "connected to $device"
                    MainActivity.prefs(c).edit().putBoolean("link_paired", true).apply()
                    main.post { onState(true) }
                    val pinger = Thread { while (running && session === sess) { nap(10_000); if (session === sess) send(JSONObject().put("t", "ping")) } }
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
            nap(5_000)
        }
    }

    /** The Wi-Fi network's default gateway: the Pixel when the car is on its hotspot. */
    private fun gateway(): InetAddress? {
        // QA on the emulator: debug builds may point at tools/qa/fake_pixel.py on the Mac (10.0.2.2). Release never does.
        if (BuildConfig.DEBUG) MainActivity.prefs(c).getString("link_host", null)?.let { return try { InetAddress.getByName(it) } catch (e: Exception) { null } }
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return null
        @Suppress("DEPRECATION") // the callback replacement needs a listener; one lookup per connect is enough
        val net = cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true } ?: return null
        return cm.getLinkProperties(net)?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }?.gateway
    }

    private fun nap(ms: Long) = try { Thread.sleep(ms) } catch (e: InterruptedException) { }

    companion object {
        const val PORT = 7014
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
