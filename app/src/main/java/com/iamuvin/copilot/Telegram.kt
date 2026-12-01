package com.iamuvin.copilot

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Direct Telegram link: the player calls the Bot API itself, so no server is needed.
 * The bot token is typed into System (never built into the APK). Only the linked chat is obeyed.
 * Outgoing messages wait in a small prefs outbox until the player is online (CLAUDE.md rule 3).
 * All calls block; run them off the main thread.
 */
object Telegram {
    /** Debug builds may point this at a local stand-in (prefs `tg_api`) for end-to-end tests. */
    @Volatile var api = "https://api.telegram.org/bot"
    private const val LINK_WINDOW_MS = 10 * 60_000L

    /** Mini App URL carrying the freshest car snapshot (SPEC › Mini App). Set by MainActivity, read on the poll thread. */
    @Volatile var snapshotUrl: () -> String? = { null }
    /** The Bot API's description of the last failed call, e.g. "Bad Request: message to edit not found". */
    @Volatile var lastError: String? = null
    private var menuUrl: String? = null
    private var menuAt = 0L

    fun token(c: Context): String? = MainActivity.prefs(c).getString("tg_token", null)
    fun chat(c: Context): Long = MainActivity.prefs(c).getLong("tg_chat", 0L)
    fun linked(c: Context) = token(c) != null && chat(c) != 0L

    /** Bot API call with 3 s timeouts. Returns `result`, or null on any failure. */
    fun call(token: String, method: String, params: Map<String, String> = emptyMap()): Any? = try {
        val body = params.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        val conn = URL("$api$token/$method").openConnection() as HttpURLConnection
        conn.connectTimeout = 3000
        conn.readTimeout = 3000
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.outputStream.use { it.write(body.toByteArray()) }
        val ok = conn.responseCode in 200..299
        val j = JSONObject((if (ok) conn.inputStream else conn.errorStream).bufferedReader().use { it.readText() })
        if (j.optBoolean("ok")) { lastError = null; j.opt("result") } else { lastError = j.optString("description"); null }
    } catch (e: Exception) {
        lastError = e.javaClass.simpleName
        Log.i(MainActivity.TAG, "telegram $method skipped: ${e.javaClass.simpleName}") // never the URL: it holds the token
        null
    }

    /**
     * Checks the token with getMe and opens a 10-minute window in which only `/start <code>`, sent from a
     * private chat, links that account. Returns (bot username, code) for the screen, or null.
     */
    fun begin(c: Context, token: String): Pair<String, String>? {
        val me = call(token, "getMe") as? JSONObject ?: return null
        val code = String.format(java.util.Locale.US, "%06d", java.security.SecureRandom().nextInt(1_000_000))
        MainActivity.prefs(c).edit()
            .putString("tg_token", token)
            .putLong("tg_chat", 0L)
            .remove("tg_user").remove("tg_user_name")
            .putString("tg_code", code)
            .putLong("tg_link_until", System.currentTimeMillis() + LINK_WINDOW_MS)
            .putString("tg_bot", me.optString("username")) // for the HQ card's t.me/<bot>?startapp link
            .apply()
        return me.optString("username") to code
    }

    fun linkedName(c: Context): String? = MainActivity.prefs(c).getString("tg_user_name", null)

    fun unlink(c: Context) = MainActivity.prefs(c).edit()
        .remove("tg_token").remove("tg_chat").remove("tg_user").remove("tg_user_name").remove("tg_code")
        .remove("tg_offset").remove("tg_out").remove("tg_link_until")
        .remove("hq_chat").remove("hq_topics").remove("hq_card").remove("hq_card_text").remove("hq_live").remove("hq_live_at").apply()

    // Guards only the prefs outbox, never a network call, so send() from the main thread never waits.
    private val outLock = Any()

    /**
     * Queue a message. With a [topic] it goes to that HQ topic once linked, otherwise to the private chat.
     * Kept across restarts, newest 20 only.
     */
    fun send(c: Context, text: String, topic: String? = null) {
        if (token(c) == null) return
        synchronized(outLock) {
            val p = MainActivity.prefs(c)
            val out = JSONArray(p.getString("tg_out", "[]"))
            out.put(JSONObject().put("x", text.take(1000)).apply { topic?.let { put("to", it) } })
            while (out.length() > 20) out.remove(0)
            p.edit().putString("tg_out", out.toString()).apply()
        }
    }

    /**
     * One round: link on /start inside the window, flush the outbox, then hand each message
     * from the owner to [onMessage]. Messages from anyone else are dropped unread. One poller at a time.
     */
    fun poll(c: Context, onMessage: (JSONObject) -> Unit, onTopic: (String, JSONObject) -> Unit = { _, _ -> }) {
        val t = token(c) ?: return
        val p = MainActivity.prefs(c)
        val res = call(t, "getUpdates", mapOf("offset" to (p.getLong("tg_offset", 0L) + 1).toString(), "timeout" to "0")) as? JSONArray
            ?: return // offline: try again next round
        for (i in 0 until res.length()) {
            val u = res.getJSONObject(i)
            p.edit().putLong("tg_offset", u.getLong("update_id")).apply()
            val msg = u.optJSONObject("message") ?: continue
            val chatObj = msg.getJSONObject("chat")
            val chatId = chatObj.getLong("id")
            val user = msg.optJSONObject("from") ?: continue
            if (chat(c) == 0L) {
                val code = p.getString("tg_code", null)
                val ok = code != null && msg.optString("text").trim() == "/start $code" &&
                    chatObj.optString("type") == "private" && System.currentTimeMillis() < p.getLong("tg_link_until", 0L)
                if (ok) {
                    val name = user.optString("username").takeIf { it.isNotBlank() }?.let { "@$it" } ?: user.optString("first_name", "you")
                    p.edit().putLong("tg_chat", chatId).putLong("tg_user", user.getLong("id")).putString("tg_user_name", name)
                        .remove("tg_code").remove("tg_link_until").apply()
                    send(c, "Linked to ${MainActivity.callSign(c)}. Try /status, /where, /say hello, or share a location to send it to the car.")
                }
                continue
            }
            // Only the person who linked privately is obeyed, in the private chat or in HQ; everyone else is dropped unread.
            if (user.getLong("id") != p.getLong("tg_user", -1L)) continue
            when (chatObj.optString("type")) {
                "private" -> if (chatId == chat(c)) onMessage(msg)
                "supergroup" -> Hq.onGroupMessage(c, t, msg)?.let { topic -> onTopic(topic, msg) }
            }
        }
        flush(c, t)
        Hq.cardText?.let { text -> Hq.cardUrl?.let { url -> Hq.card(c, t, text, url) } }
        Hq.live(c, t, Hq.driving, Hq.la, Hq.lo)
        snapshotUrl()?.let { setMenu(c, t, it) }
    }

    /** Persistent one-button keyboard under the chat: "Open Aqua One" opens the Mini App with this snapshot. */
    private fun keyboard(url: String) = JSONObject()
        .put("keyboard", JSONArray().put(JSONArray().put(JSONObject().put("text", "Open Aqua One").put("web_app", JSONObject().put("url", url)))))
        .put("resize_keyboard", true)
        .put("is_persistent", true)
        .toString()

    /**
     * Points the chat's menu button at the Mini App. At most once a minute, and only when the URL changed;
     * the snapshot carries its own time, so while the car runs this refreshes about once a minute. Poll thread only.
     */
    private fun setMenu(c: Context, t: String, url: String) {
        val chat = chat(c)
        val now = android.os.SystemClock.elapsedRealtime()
        if (chat == 0L || url == menuUrl || (menuAt != 0L && now - menuAt < 60_000)) return
        menuAt = now
        val button = JSONObject().put("type", "web_app").put("text", "Aqua One").put("web_app", JSONObject().put("url", url))
        if (call(t, "setChatMenuButton", mapOf("chat_id" to chat.toString(), "menu_button" to button.toString())) != null) menuUrl = url
    }

    private fun flush(c: Context, t: String) {
        val chat = chat(c)
        if (chat == 0L) return
        val p = MainActivity.prefs(c)
        val out = synchronized(outLock) { JSONArray(p.getString("tg_out", "[]")) }
        var sent = 0
        while (sent < out.length()) {
            val e = out.get(sent)
            val text = (e as? JSONObject)?.optString("x") ?: e.toString() // plain strings: queued by 0.4.0 and earlier
            val thread = (e as? JSONObject)?.optString("to")?.takeIf { it.isNotEmpty() }?.let { Hq.thread(c, it) }
            if (thread != null) {
                Hq.post(t, Hq.group(c), thread, text) ?: break
            } else {
                val params = mutableMapOf("chat_id" to chat.toString(), "text" to text, "disable_web_page_preview" to "true")
                snapshotUrl()?.let { params["reply_markup"] = keyboard(it) } // freshest snapshot at send time
                call(t, "sendMessage", params) ?: break
            }
            sent++
        }
        if (sent > 0) synchronized(outLock) {
            // Drop what was sent; anything queued meanwhile was appended after it and stays.
            val now = JSONArray(p.getString("tg_out", "[]"))
            val rest = JSONArray()
            for (i in sent until now.length()) rest.put(now.get(i))
            p.edit().putString("tg_out", rest.toString()).apply()
        }
    }
}
