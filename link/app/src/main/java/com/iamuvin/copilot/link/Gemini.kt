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
        "Answer in at most two short spoken sentences, with no markdown"
    private val ID = Regex("[a-z0-9_]{1,24}") // the car's intent ids; anything else never reaches the prompt

    /**
     * The system prompt. With [ids] (the car's intent table, 1.0 Part G) Gemini picks one of them or none and replies only
     * with JSON {"intent", "arg", "say"}; [lang] "si" answers in Sinhala, anything else in British English.
     */
    fun system(ids: List<String>?, lang: String?): String {
        val b = StringBuilder(SYSTEM).append(if (lang == "si") ", in Sinhala." else ", in British English.")
        val ok = ids?.filter { ID.matches(it) }.orEmpty()
        if (ok.isNotEmpty()) b.append(" The driver's words may be a car command. Reply ONLY with JSON: ")
            .append("{\"intent\": one of ").append(ok.joinToString(", ", "[", "]") { "\"$it\"" })
            .append(" or null, \"arg\": a string or null (the place for go), \"say\": your short spoken answer}.")
        return b.toString()
    }

    // Last guard for the free tier, where Google may read prompts: the player already keeps these out of q and ctx.
    private val COORDS = Regex("""-?\d{1,3}\.\d{3,}\s*[,;/ ]\s*-?\d{1,3}\.\d{3,}""") // a decimal lat/lon pair
    private val PHONE = Regex("""\d(?:[ .()-]?\d){6,}""") // 7+ digits, spaces or dashes allowed between
    private val BT_ADDR = Regex("""(?i)\b[0-9a-f]{2}(?:[:-][0-9a-f]{2}){5}\b""")

    /** True when the text must not leave the Pixel. */
    fun leaks(s: String) = COORDS.containsMatchIn(s) || PHONE.containsMatchIn(s) || BT_ADDR.containsMatchIn(s)

    /** HTTP status to the LINK.md err value. */
    fun err(code: Int) = if (code == 429) "429" else "error"

    /** Blocking; call off the main thread. Returns text to null, or null to err ("429", "offline", "error"). */
    fun ask(key: String?, q: String, ctx: String, ids: List<String>? = null, lang: String? = null): Pair<String?, String?> {
        if (key.isNullOrEmpty() || q.isBlank() || leaks(q) || leaks(ctx)) return null to "error"
        val json = !ids.isNullOrEmpty()
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system(ids, lang)))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", if (ctx.isBlank()) q else "$q\nTrip: $ctx")))))
        // JSON mode: no markdown fences around the object [UNVERIFIED on gemini-flash-latest until a real ask with ids].
        if (json) body.put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
        val (text, err) = call(key, body)
        if (text == null) return null to err
        return if (!json) text to null else intent(text, ids.orEmpty())?.let { it to null } ?: (null to "error")
    }

    /**
     * "What does that sign say" (0.10 look): one JPEG of the back camera, inline, never stored. Blocking, off the main
     * thread. The free tier may keep it (LINK.md › Captain Aqua); the frame holds the road ahead, never the cabin.
     */
    fun look(key: String?, jpeg: ByteArray): Pair<String?, String?> {
        if (key.isNullOrEmpty()) return null to "error"
        val parts = JSONArray()
            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg")
                .put("data", android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP))))
            .put(JSONObject().put("text", "What does the road sign say? One short sentence."))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system(null, null)))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
        return call(key, body)
    }

    /** One generateContent POST: (the reply's text, null) or (null, err). The only network code here; never retries. */
    private fun call(key: String, body: JSONObject): Pair<String?, String?> {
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
            Log.i(LinkService.TAG, "gemini offline (${e.javaClass.simpleName})") // a read timeout lands here too
            null to "offline"
        } catch (e: Exception) {
            Log.i(LinkService.TAG, "gemini error (${e.javaClass.simpleName})") // a bad body; never its text
            null to "error"
        } finally {
            con.disconnect()
        }
    }

    /**
     * Gemini's JSON reply, checked: an intent not in [ids] becomes null; text that isn't the object is the spoken answer;
     * neither an intent nor words is null (the car's offline line). Short fields keep it whole under ask's 800-character cut,
     * even when every character is an escaped quote (a control character escaped as \u00XX could still overflow it).
     */
    private fun intent(text: String, ids: List<String>): String? {
        val j = try { JSONObject(text) } catch (e: Exception) { null }
        fun str(k: String) = j?.takeIf { it.has(k) && !it.isNull(k) }?.optString(k)?.takeIf { it.isNotBlank() } // org.json reads null as "null"
        val id = str("intent")?.takeIf { it in ids }
        val say = (str("say") ?: if (j == null) text else null)?.take(250)
        if (id == null && say == null) return null
        return JSONObject().put("intent", id ?: JSONObject.NULL).put("arg", str("arg")?.take(100) ?: JSONObject.NULL)
            .put("say", say ?: "").toString()
    }
}
