package com.iamuvin.copilot.link

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Captain Aqua on the Gemini API free tier (docs/LINK.md). The key goes in the x-goog-api-key header only: it is
 * bound to a service account, so there's no Android app restriction and no X-Android-* header. Never retries;
 * on any failure the player speaks its offline line. Logs status codes only: never the key, prompt or answer.
 */
object Gemini {
    private const val URL_ = "https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent"
    private const val SYSTEM = "You are Captain Aqua, the friendly co-pilot of IAMUVIN Airlines, which is a car. " +
        "Answer in at most two short spoken sentences, with no markdown, in British English."

    // Last guard for the free tier, where Google may read prompts: the player already keeps these out of q and ctx.
    private val COORDS = Regex("""-?\d{1,3}\.\d{3,}\s*[,;/ ]\s*-?\d{1,3}\.\d{3,}""") // a decimal lat/lon pair
    private val PHONE = Regex("""\d(?:[ .()-]?\d){6,}""") // 7+ digits, spaces or dashes allowed between
    private val BT_ADDR = Regex("""(?i)\b[0-9a-f]{2}(?:[:-][0-9a-f]{2}){5}\b""")

    /** True when the text must not leave the Pixel. */
    fun leaks(s: String) = COORDS.containsMatchIn(s) || PHONE.containsMatchIn(s) || BT_ADDR.containsMatchIn(s)

    /** HTTP status to the LINK.md err value. */
    fun err(code: Int) = if (code == 429) "429" else "error"

    /** Blocking; call off the main thread. Returns text to null, or null to err ("429", "offline", "error"). */
    fun ask(key: String?, q: String, ctx: String): Pair<String?, String?> {
        if (key.isNullOrEmpty() || q.isBlank() || leaks(q) || leaks(ctx)) return null to "error"
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", if (ctx.isBlank()) q else "$q\nTrip: $ctx")))))
        val con = URL(URL_).openConnection() as HttpURLConnection
        return try {
            con.connectTimeout = 3000
            con.readTimeout = 10_000
            con.requestMethod = "POST"
            con.doOutput = true
            con.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            con.setRequestProperty("x-goog-api-key", key)
            con.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = con.responseCode
            Log.i(LinkService.TAG, "gemini $code")
            if (code != 200) return null to err(code)
            val parts = JSONObject(con.inputStream.bufferedReader().use { it.readText() })
                .getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
            val text = (0 until parts.length()).map { parts.getJSONObject(it) }
                .filter { !it.optBoolean("thought") }.joinToString("") { it.optString("text") }.trim()
            if (text.isEmpty()) null to "error" else text to null
        } catch (e: IOException) {
            Log.i(LinkService.TAG, "gemini offline (${e.javaClass.simpleName})")
            null to "offline"
        } catch (e: Exception) {
            Log.i(LinkService.TAG, "gemini error (${e.javaClass.simpleName})") // a bad body; never its text
            null to "error"
        } finally {
            con.disconnect()
        }
    }
}
