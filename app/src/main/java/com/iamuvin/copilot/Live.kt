package com.iamuvin.copilot

import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The live Mini App: the car's snapshot, AES-256-GCM encrypted on the car, broadcast on a public Supabase Realtime
 * channel through its REST endpoint (no tables, no SDK). Supabase only ever sees ciphertext on a random channel id;
 * the channel id and the key are made on the car and reach the Mini App only inside its link fragment (#…&c=…&k=…).
 * Neither is logged. Every 5 s while driving, every 60 s parked, at once on a big change, only when online.
 */
object Live {
    private const val ENDPOINT = "https://zsyamtmlxhvgkeublkas.supabase.co/realtime/v1/api/broadcast"
    // The publishable key is public by design (Supabase › API keys): it only lets a client use public channels.
    private const val KEY = "sb_publishable_KMZVsWdFppyX5I4vCnFWPQ_l5Da_zP5" // gitleaks:allow (publishable: public by design)
    const val EVENT = "s"

    @Volatile var state = "not started" // System › Diagnostics
    @Volatile private var busy = false
    @Volatile var force = false // a big change (parked, trip end, hazard): send on the next tick
    /** Wall time of the last broadcast tried (0 = none), its result ("HTTP 200", "offline"), and whether it was 2xx. */
    @Volatile var sentWall = 0L
    @Volatile var lastResult = "none yet"
    @Volatile var lastOk = false
    private var sentAt = 0L
    private var failingSince = 0L
    private var lastFailAt = 0L
    private var lastT = 0L // the Mini App drops t <= the shown t: every broadcast gets a strictly newer one
    private var warnedDay = ""
    private val rnd = SecureRandom()
    private val b64 = Base64.getUrlEncoder().withoutPadding()

    /** The channel id (16 random bytes) and AES-256 key, made once on this car and kept in its prefs. */
    fun ids(c: Context): Pair<String, String> {
        val p = MainActivity.prefs(c)
        val ch = p.getString("live_ch", null)
        val k = p.getString("live_k", null)
        if (ch != null && k != null) return ch to k
        val n = ByteArray(16).also(rnd::nextBytes)
        val key = ByteArray(32).also(rnd::nextBytes)
        val out = b64.encodeToString(n) to b64.encodeToString(key)
        p.edit().putString("live_ch", out.first).putString("live_k", out.second).apply()
        return out
    }

    /** What the Mini App link carries after the snapshot: the channel and the key, in the fragment only. */
    fun fragment(c: Context) = ids(c).let { (ch, k) -> "&c=$ch&k=$k" }

    /** New ids: the old links stop decrypting (System › unlink Telegram, or a wipe). */
    fun reset(c: Context) { MainActivity.prefs(c).edit().remove("live_ch").remove("live_k").apply() }

    /** Called every second on the UI thread with the snapshot JSON builder; sends when due. */
    fun tick(c: Context, driving: Boolean, online: Boolean, json: () -> String) {
        val now = SystemClock.elapsedRealtime()
        val due = force || now - sentAt >= if (driving) 5_000 else 60_000
        if (!online || busy || !due || !Telegram.linked(c)) return
        force = false
        sentAt = now
        busy = true
        val body = json()
        // Part 5: a failed broadcast is retried once after 1-3 s of jitter (here only: sendNow's car-off window has no room).
        Thread { try { if (!send(c, body) && MainActivity.prefs(c).getBoolean("live_retry", true)) { Thread.sleep(1000L + rnd.nextInt(2001)); send(c, body) } } finally { busy = false } }.start()
    }

    /** Car off: send now on this (background) thread, after any send in flight, before the player sleeps. */
    fun sendNow(c: Context, body: String): Boolean {
        val t0 = SystemClock.elapsedRealtime()
        while (busy && SystemClock.elapsedRealtime() - t0 < 7_000) Thread.sleep(100)
        busy = true
        try { return send(c, body) } finally { busy = false; sentAt = SystemClock.elapsedRealtime() }
    }

    /** True when Supabase took it (2xx) or there was nothing to send (not linked). */
    @Synchronized private fun send(c: Context, snapshot: String): Boolean {
        if (!Telegram.linked(c)) return true
        val o = JSONObject(snapshot)
        lastT = maxOf(o.optLong("t"), lastT + 1) // two sends in one second (a forced one) must both count
        val plain = o.put("t", lastT).toString()
        val (ch, k) = ids(c)
        val msg = JSONObject().put("topic", ch).put("event", EVENT).put("private", false)
            .put("payload", JSONObject().put("c", seal(Base64.getUrlDecoder().decode(k), ch, plain.toByteArray())))
        val code = try {
            val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("apikey", KEY)
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(JSONObject().put("messages", JSONArray().put(msg)).toString().toByteArray()) }
            // Read the answer to the end and keep the connection: a new TLS handshake every 5 s costs the hotspot ~3 MB/h.
            conn.responseCode.also { code -> (if (code < 400) conn.inputStream else conn.errorStream)?.use { it.readBytes() } }
        } catch (e: Exception) { // never an error on screen
            state = "offline (${e.javaClass.simpleName})"; failingSince = 0L
            sentWall = System.currentTimeMillis(); lastResult = "offline"; lastOk = false
            return false
        }
        val wall = System.currentTimeMillis()
        sentWall = wall; lastResult = "HTTP $code"; lastOk = code in 200..299
        if (code in 200..299) { state = "sent ${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.UK).format(wall)}"; failingSince = 0L; return true }
        state = "Supabase answered $code"
        Log.i(MainActivity.TAG, "live: HTTP $code") // the code only: never the channel or the key
        // A free project pauses after a quiet week (broadcasts don't count as activity): say so once a day, after an hour.
        if (failingSince == 0L || wall - lastFailAt > 10 * 60_000) failingSince = wall // an hour of failures in a row, not since ever
        lastFailAt = wall
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.UK).format(wall)
        if (wall - failingSince > 3600_000 && warnedDay != day) {
            warnedDay = day
            Telegram.send(c, "Live Mini App: Supabase has refused updates for an hour (HTTP $code). If the project is paused, restore it in the Supabase dashboard.", "System")
        }
        return false
    }

    /** base64url(iv ‖ ciphertext ‖ tag), AES-256-GCM, 12-byte random IV, the channel id as associated data. */
    fun seal(key: ByteArray, ch: String, plain: ByteArray): String {
        val iv = ByteArray(12).also(rnd::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(ch.toByteArray())
        return b64.encodeToString(iv + cipher.doFinal(plain))
    }

    /** The reverse of [seal]; used by the unit test (the Mini App decrypts with WebCrypto). Throws on any tampering. */
    fun open(key: ByteArray, ch: String, sealed: String): ByteArray {
        val all = Base64.getUrlDecoder().decode(sealed)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, all, 0, 12))
        cipher.updateAAD(ch.toByteArray())
        return cipher.doFinal(all, 12, all.size - 12)
    }
}
