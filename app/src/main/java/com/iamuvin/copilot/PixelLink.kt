package com.iamuvin.copilot

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom

/**
 * The player's side of Aqua One Link (docs/LINK.md): a TCP client to the Pixel at the Wi-Fi gateway, port 7014,
 * newline-delimited JSON. Pairs with a 6-digit code made here and typed on the Pixel. One thread reads; writes are
 * serialised. Every message reaches [onMessage] on the main thread. Silent when there's no Pixel: the car works as before.
 */
class PixelLink(private val c: Context, private val onMessage: (JSONObject) -> Unit, private val onState: (Boolean) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    @Volatile private var socket: Socket? = null
    @Volatile private var out: OutputStream? = null
    @Volatile var connected = false
        private set
    @Volatile var device = ""
        private set

    fun start() {
        if (running) return
        running = true
        Thread(::loop, "pixel-link").start()
    }

    fun stop() {
        running = false
        try { socket?.close() } catch (e: Exception) { }
    }

    // Socket writes never run on the main thread (NetworkOnMainThreadException): one writer thread, in order.
    private val writer by lazy { android.os.HandlerThread("pixel-write").apply { start() }.let { Handler(it.looper) } }

    /** Queues one message if connected; false otherwise (the caller falls back). */
    fun send(j: JSONObject): Boolean {
        val o = out ?: return false
        val line = (j.toString() + "\n").toByteArray()
        writer.post { try { synchronized(this) { o.write(line); o.flush() } } catch (e: Exception) { try { socket?.close() } catch (x: Exception) { } } }
        return true
    }

    private fun loop() {
        while (running) {
            val code = code(c).takeIf { MainActivity.prefs(c).getBoolean("link_on", false) }
            val gw = gateway()
            if (code == null || gw == null) { state = "not linked" + if (code == null) "" else ", no Wi-Fi gateway"; nap(10_000); continue }
            try {
                Socket().use { s ->
                    socket = s
                    if (!running) return
                    s.connect(InetSocketAddress(gw, PORT), 3000)
                    s.soTimeout = 30_000 // the Pixel answers every ping (10 s): 30 s of silence means it's gone
                    out = s.getOutputStream()
                    // Mutual challenge-response (docs/LINK.md v2): the code never crosses the network, and the Pixel proves
                    // it knows it before the car trusts a byte. Anything else answering at the gateway is dropped.
                    val inp = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8), 4096)
                    val n1 = nonce()
                    send(JSONObject().put("t", "hello").put("v", 2).put("n", n1))
                    val chal = JSONObject(inp.readLine()?.take(4096) ?: return@use)
                    val n2 = chal.optString("n")
                    if (chal.optString("t") != "chal" || !Regex("^[0-9a-f]{32}$").matches(n2) || !same(chal.optString("mac"), mac(code, "pixel", n1, n2))) {
                        state = "something at the gateway isn't the paired Pixel"; nap(60_000); return@use
                    }
                    send(JSONObject().put("t", "auth").put("mac", mac(code, "player", n1, n2)))
                    val first = JSONObject(inp.readLine()?.take(4096) ?: return@use)
                    if (first.optString("t") != "ok") { state = "the Pixel refused the code: pair again"; nap(60_000); return@use }
                    device = first.optString("device", "Pixel").take(40)
                    MainActivity.prefs(c).edit().putBoolean("link_paired", true).apply()
                    connected = true; state = "connected to $device"
                    main.post { onState(true) }
                    val pinger = Thread {
                        while (running && connected) { nap(10_000); if (connected) send(JSONObject().put("t", "ping")) }
                    }.apply { isDaemon = true; start() }
                    while (running) {
                        val line = inp.readLine() ?: break
                        if (line.length > 4096) continue // LINK.md: lines are 4 KB at most
                        val j = try { JSONObject(line) } catch (e: Exception) { continue }
                        if (j.optString("t") == "pong") continue
                        main.post { onMessage(j) }
                    }
                    pinger.interrupt()
                }
            } catch (e: Exception) {
                state = "no Pixel (${e.javaClass.simpleName})"
            } finally {
                out = null; socket = null
                if (connected) { connected = false; main.post { onState(false) } }
            }
            nap(5_000)
        }
    }

    /** The Wi-Fi network's default gateway: the Pixel when the player is on its hotspot. */
    private fun gateway(): InetAddress? {
        // QA on the emulator: debug builds may point at tools/qa/fake_pixel.py on the Mac (10.0.2.2). Release never does.
        if (BuildConfig.DEBUG) MainActivity.prefs(c).getString("link_host", null)?.let { return try { InetAddress.getByName(it) } catch (e: Exception) { null } }
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return null
        val net = cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true } ?: return null
        return cm.getLinkProperties(net)?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }?.gateway
    }

    private fun nap(ms: Long) = try { Thread.sleep(ms) } catch (e: InterruptedException) { }

    private fun nonce() = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }

    companion object {
        const val PORT = 7014
        @Volatile var state = "not started" // System › Diagnostics

        /** The pairing code: made once, kept in prefs, shown in System until the Pixel accepts it. */
        fun code(c: Context): String? = MainActivity.prefs(c).getString("link_code", null)

        /** HMAC-SHA256(code, "role:n1:n2") as hex: each side's proof that it knows the pairing code. */
        fun mac(code: String, role: String, n1: String, n2: String): String {
            val m = javax.crypto.Mac.getInstance("HmacSHA256")
            m.init(javax.crypto.spec.SecretKeySpec(code.toByteArray(), "HmacSHA256"))
            return m.doFinal("$role:$n1:$n2".toByteArray()).joinToString("") { "%02x".format(it) }
        }

        /** Constant-time comparison of two proofs. */
        fun same(a: String, b: String) = java.security.MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

        fun newCode(c: Context): String {
            val code = String.format("%06d", SecureRandom().nextInt(1_000_000))
            MainActivity.prefs(c).edit().putString("link_code", code).putBoolean("link_on", true).putBoolean("link_paired", false).apply()
            Log.i(MainActivity.TAG, "link: new pairing code made") // never the code itself
            return code
        }
    }
}
