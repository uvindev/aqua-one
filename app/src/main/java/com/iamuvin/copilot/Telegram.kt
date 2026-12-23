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
    /** True when the last call never got an answer (offline), false when Telegram answered with an error. */
    @Volatile var lastWasNetwork = false
    private var menuUrl: String? = null
    /** Wall-clock time Telegram last answered (any reply, even a refusal), for System › Diagnostics. 0 = never. */
    @Volatile var lastContactAt = 0L
    /** Set when internet comes back: the next poll refreshes the card, menu and keyboard at once, skipping throttles. */
    @Volatile var freshNow = false
    /** Wall-clock time the player went offline (0 while online), so a reconnect after 2+ min gets a "Back online" keyboard. */
    @Volatile var offlineSince = 0L
    private var offlineGap = 0L
    private var menuAt = 0L

    fun token(c: Context): String? = Vault.get(c, "tg_token")
    fun chat(c: Context): Long = MainActivity.prefs(c).getLong("tg_chat", 0L)
    fun linked(c: Context) = token(c) != null && chat(c) != 0L

    /** Bot API call with 3 s timeouts (getMe 10 s). Returns `result`, or null on any failure. */
    fun call(token: String, method: String, params: Map<String, String> = emptyMap()): Any? = try {
        val body = params.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        val conn = URL("$api$token/$method").openConnection() as HttpURLConnection
        // getMe checks the token while linking: 10 s, so a slow first connection on the player doesn't fail it. Everything else 3 s.
        // getUpdates long-polls (timeout > 0) while the iPhone shares its live location: wait that long plus 5 s.
        val ms = when (method) { "getMe" -> 10_000; "getUpdates" -> ((params["timeout"]?.toIntOrNull() ?: 0) + 5) * 1000; else -> 3000 }
        conn.connectTimeout = ms
        conn.readTimeout = ms
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.outputStream.use { it.write(body.toByteArray()) }
        val ok = conn.responseCode in 200..299
        val j = JSONObject((if (ok) conn.inputStream else conn.errorStream).bufferedReader().use { it.readText() })
        lastWasNetwork = false
        lastContactAt = System.currentTimeMillis()
        if (j.optBoolean("ok")) { lastError = null; j.opt("result") } else { lastError = j.optString("description"); null }
    } catch (e: Exception) {
        lastWasNetwork = true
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
        if (!Vault.put(c, "tg_token", token)) return null // Keystore failed: the old link and token stay as they were
        clearLink(c) // a new link starts clean: no old chat, group, card, live location or queued messages
        MainActivity.prefs(c).edit()
            .putLong("tg_chat", 0L)
            .remove("tg_user").remove("tg_user_name")
            .putString("tg_code", code)
            .putLong("tg_link_until", System.currentTimeMillis() + LINK_WINDOW_MS)
            .putString("tg_bot", me.optString("username")) // for the HQ card's t.me/<bot>?startapp link
            .apply()
        return me.optString("username") to code
    }

    fun linkedName(c: Context): String? = MainActivity.prefs(c).getString("tg_user_name", null)

    fun unlink(c: Context) {
        Vault.remove(c, "tg_token")
        clearLink(c)
    }

    private fun clearLink(c: Context) {
        MainActivity.prefs(c).edit()
            .remove("tg_chat").remove("tg_user").remove("tg_user_name").remove("tg_code")
            .remove("tg_offset").remove("tg_out").remove("tg_link_until")
            .remove("hq_chat").remove("hq_topics").remove("hq_card").remove("hq_card_text").remove("hq_live").remove("hq_live_at")
            .remove("live_ch").remove("live_k").apply() // new live channel and key at the next link: old Mini App links go dark
    }

    // Guards only the prefs outbox, never a network call, so send() from the main thread never waits.
    private val outLock = Any()

    /**
     * Queue a message. With a [topic] it goes to that HQ topic once linked, otherwise to the private chat.
     * Kept across restarts, newest 20 only. Stamped with the wall time when the clock is trusted; over an hour old it is
     * dropped at flush ([Outbox]), unless [keep]: crash and safety lines (the Alerts topic by default) always go, and so
     * do trips (the Trips topic: reports and GPX files, the newest 10).
     */
    fun send(c: Context, text: String, topic: String? = null, markup: String? = null, keep: Boolean = topic == "Alerts") {
        if (!Vault.has(c, "tg_token")) return // stored counts: an unreadable moment still queues, never drops
        synchronized(outLock) {
            val p = MainActivity.prefs(c)
            val out = JSONArray(p.getString("tg_out", "[]"))
            out.put(JSONObject().put("x", text.take(1000)).apply { topic?.let { put("to", it) }; markup?.let { put("mk", it) }; stamp(this, keep) })
            trim(out)
            p.edit().putString("tg_out", out.toString()).apply()
        }
    }

    /**
     * One round: link on /start inside the window, flush the outbox, then hand each message
     * from the owner to [onMessage]. Messages from anyone else are dropped unread. One poller at a time.
     */
    /** Returns how many updates this round brought in (-1 offline or no token), so the caller can follow up quickly. */
    fun poll(c: Context, onMessage: (JSONObject) -> Unit, onTopic: (String, JSONObject) -> Unit = { _, _ -> },
             onConfirm: (String) -> Unit = {}, wait: Int = 0): Int {
        val t = token(c) ?: return -1
        val p = MainActivity.prefs(c)
        if (wait > 0) flush(c, t) // a long poll can hold for seconds: replies and the car-off reminder go first
        val res = call(t, "getUpdates", mapOf("offset" to (p.getLong("tg_offset", 0L) + 1).toString(), "timeout" to wait.toString())) as? JSONArray
            ?: return -1 // offline: try again next round
        val force = freshNow // internet just came back (MainActivity.updateStatus): refresh everything this round
        freshNow = false
        offlineGap = if (force && offlineSince > 0) System.currentTimeMillis() - offlineSince else 0L
        if (force) offlineSince = 0L
        for (i in 0 until res.length()) {
            val u = res.getJSONObject(i)
            if (token(c) != t) return -1 // relinked mid-round: update ids are per bot, so the old bot's must not land
            p.edit().putLong("tg_offset", u.getLong("update_id")).apply()
            val q = u.optJSONObject("callback_query")
            if (q != null) {
                // A Confirm/Cancel tap in the private chat: same person, same chat, or it's ignored.
                call(t, "answerCallbackQuery", mapOf("callback_query_id" to q.optString("id")))
                val fromOwner = q.optJSONObject("from")?.optLong("id") == p.getLong("tg_user", -1L) && p.getLong("tg_user", -1L) > 0
                val inChat = q.optJSONObject("message")?.optJSONObject("chat")?.optLong("id") == chat(c)
                if (fromOwner && inChat && chat(c) != 0L) onConfirm(q.optString("data"))
                continue
            }
            // A live location arrives as edits of one message; other edits (a corrected /say) are never re-run.
            val msg = u.optJSONObject("message") ?: u.optJSONObject("edited_message")?.takeIf { it.has("location") } ?: continue
            val chatObj = msg.getJSONObject("chat")
            val chatId = chatObj.getLong("id")
            val user = msg.optJSONObject("from") ?: continue
            if (chat(c) == 0L) {
                val code = p.getString("tg_code", null)
                val text = msg.optString("text").trim()
                val private = chatObj.optString("type") == "private"
                val open = System.currentTimeMillis() < p.getLong("tg_link_until", 0L)
                val ok = code != null && text == "/start $code" && private && open
                if (!ok && private && code != null && text.substringBefore(' ').substringBefore('@') == "/start") {
                    // Tapping Start sends a bare /start. Answer every /start while a link is pending, never with car details.
                    call(t, "sendMessage", mapOf("chat_id" to chatId.toString(), "text" to when {
                        !open -> "That code has expired. On the car, open System › Link Telegram for a new one."
                        text.substringAfter(' ', "").isBlank() -> "Send /start and the 6-digit code on the car screen, for example /start 123456."
                        else -> "That code doesn't match. Send /start and the 6-digit code on the car screen."
                    }))
                }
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
        if (chat(c) != 0L && p.getLong("tg_user", 0L) > 0) { // HQ only while the private link is live
            if (p.getString("tg_bot", null).isNullOrBlank()) (call(t, "getMe") as? JSONObject)?.optString("username")
                ?.takeIf { it.isNotBlank() }?.let { p.edit().putString("tg_bot", it).apply() } // installs linked before 0.4.x
            Hq.cardText?.let { text -> Hq.cardUrl?.let { url -> Hq.card(c, t, text, url, force) } }
            Hq.live(c, t, Hq.driving, Hq.la, Hq.lo)
        }
        snapshotUrl()?.let { url ->
            setMenu(c, t, url, force)
            // The keyboard button's snapshot only changes with a new message: one silent one after 2+ min offline.
            val away = offlineGap
            if (force && away >= 120_000 && chat(c) != 0L) call(t, "sendMessage", mapOf("chat_id" to chat(c).toString(),
                "text" to "${MainActivity.callSign(c)} is back online after ${away / 60_000} min.", "disable_notification" to "true",
                "reply_markup" to keyboard(url)))
        }
        return res.length()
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
    private fun setMenu(c: Context, t: String, url: String, force: Boolean = false) {
        val chat = chat(c)
        val now = android.os.SystemClock.elapsedRealtime()
        if (chat == 0L || (!force && (url == menuUrl || (menuAt != 0L && now - menuAt < 60_000)))) return
        menuAt = now
        val button = JSONObject().put("type", "web_app").put("text", "Aqua One").put("web_app", JSONObject().put("url", url))
        if (call(t, "setChatMenuButton", mapOf("chat_id" to chat.toString(), "menu_button" to button.toString())) != null) menuUrl = url
    }

    /** Queues a file (a trip's GPX) for a topic; it uploads with sendDocument when online, like any message. */
    fun sendFile(c: Context, f: java.io.File, caption: String, topic: String) {
        if (!Vault.has(c, "tg_token")) return // stored counts: an unreadable moment still queues, never drops
        synchronized(outLock) {
            val p = MainActivity.prefs(c)
            val out = JSONArray(p.getString("tg_out", "[]"))
            out.put(JSONObject().put("x", caption).put("f", f.absolutePath).put("to", topic).also { stamp(it, false) })
            trim(out)
            p.edit().putString("tg_out", out.toString()).apply()
        }
    }

    /** Trips (reports and GPX): the Trips topic, kept past the hour until sent ([Outbox]). */
    private fun trip(e: Any?) = (e as? JSONObject)?.optString("to") == "Trips"

    /** Newest 20, of them at most the newest 10 trips ([Outbox.overflow]). */
    private fun trim(out: JSONArray) { while (true) out.remove(Outbox.overflow((0 until out.length()).map { trip(out.opt(it)) }) ?: return) }

    /** "at" (wall ms) only with a trusted clock, so a boot-time clock jump never ages the whole queue out; "k" marks a kept line. */
    private fun stamp(o: JSONObject, keep: Boolean) {
        if (MainActivity.clockOk()) o.put("at", MainActivity.wallNow())
        if (keep) o.put("k", true)
    }

    /** multipart/form-data sendDocument, 30 s for the upload. Returns true when Telegram accepted it. */
    private fun upload(t: String, chat: Long, thread: Long?, f: java.io.File, caption: String): Boolean = try {
        val b = "aqua" + System.nanoTime()
        val conn = URL("$api$t/sendDocument").openConnection() as HttpURLConnection
        conn.connectTimeout = 3000
        conn.readTimeout = 30_000
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$b")
        conn.outputStream.use { o ->
            fun field(k: String, v: String) = o.write("--$b\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n$v\r\n".toByteArray())
            field("chat_id", chat.toString())
            thread?.let { field("message_thread_id", it.toString()) }
            field("caption", caption)
            o.write("--$b\r\nContent-Disposition: form-data; name=\"document\"; filename=\"${f.name}\"\r\nContent-Type: application/gpx+xml\r\n\r\n".toByteArray())
            f.inputStream().use { it.copyTo(o) }
            o.write("\r\n--$b--\r\n".toByteArray())
        }
        val ok = conn.responseCode in 200..299
        lastWasNetwork = false
        if (!ok) lastError = conn.errorStream?.bufferedReader()?.use { it.readText() }?.take(120)
        ok
    } catch (e: Exception) {
        lastWasNetwork = true
        lastError = e.javaClass.simpleName
        Log.i(MainActivity.TAG, "telegram sendDocument skipped: ${e.javaClass.simpleName}")
        false
    }

    /** elapsedRealtime of the last flush that emptied the outbox (start log). */
    @Volatile var flushedAt = 0L

    /** Messages still waiting in the outbox. */
    fun queued(c: Context): Int = synchronized(outLock) { JSONArray(MainActivity.prefs(c).getString("tg_out", "[]")).length() }

    /** Sends the outbox now, outside a poll round (car off: before the player sleeps). Never two flushes at once. */
    fun flushNow(c: Context) { token(c)?.let { flush(c, it) } }
    private val flushLock = Any()

    private fun flush(c: Context, t: String) = synchronized(flushLock) { flushLocked(c, t) }

    private fun flushLocked(c: Context, t: String) {
        val chat = chat(c)
        if (chat == 0L) return
        val p = MainActivity.prefs(c)
        val out = synchronized(outLock) { JSONArray(p.getString("tg_out", "[]")) }
        var sent = 0
        val ageOut = MainActivity.clockOk() && MainActivity.prefs(c).getBoolean("tg_expire", true)
        var dropped = 0
        while (sent < out.length()) {
            val e = out.get(sent)
            // Part 5: in order; over an hour old goes unsent (counted as done, so the tail logic below holds), except kept lines.
            if (ageOut && e is JSONObject && !Outbox.goes(e.optLong("at"), e.optBoolean("k") || trip(e), MainActivity.wallNow())) { sent++; dropped++; continue }
            val file = (e as? JSONObject)?.optString("f")?.takeIf { it.isNotEmpty() }?.let { java.io.File(it) }
            if (file != null) { // a trip's GPX: its topic, else the private chat; a missing file is dropped
                val th = Hq.thread(c, (e as JSONObject).optString("to"))
                var ok = !file.exists() || upload(t, if (th != null) Hq.group(c) else chat, th, file, e.optString("x"))
                if (!ok && !lastWasNetwork && th != null) ok = upload(t, chat, null, file, e.optString("x")) // topic refused: private chat
                if (!ok && lastWasNetwork) break // offline: keep it queued
                sent++
                continue
            }
            val text = (e as? JSONObject)?.optString("x") ?: e.toString() // plain strings: queued by 0.4.0 and earlier
            val thread = (e as? JSONObject)?.optString("to")?.takeIf { it.isNotEmpty() }?.let { Hq.thread(c, it) }
            val topic = (e as? JSONObject)?.optString("to").orEmpty()
            val delivered = thread != null && Hq.post(t, Hq.group(c), thread, text) != null
            if (!delivered) {
                if (thread != null && lastWasNetwork) break // offline: keep the queue as it is
                // Topic gone, closed or bot removed (Telegram said no): the private chat gets it instead.
                val params = mutableMapOf("chat_id" to chat.toString(), "disable_web_page_preview" to "true",
                    "text" to if (thread != null) "[$topic] $text" else text)
                params["reply_markup"] = (e as? JSONObject)?.optString("mk")?.takeIf { it.isNotEmpty() }
                    ?: snapshotUrl()?.let { keyboard(it) } ?: ""
                if (params["reply_markup"].isNullOrEmpty()) params.remove("reply_markup")
                if (call(t, "sendMessage", params) == null && lastWasNetwork) break // a Telegram refusal is dropped, not retried forever
            }
            sent++
        }
        if (dropped > 0) Log.i(MainActivity.TAG, "telegram: $dropped queued over an hour dropped")
        if (sent == out.length()) flushedAt = android.os.SystemClock.elapsedRealtime() // everything went: Telegram is reachable
        if (sent > 0) synchronized(outLock) {
            // Drop what was sent; anything queued meanwhile was appended after it and stays.
            val now = JSONArray(p.getString("tg_out", "[]"))
            val rest = JSONArray()
            for (i in sent until now.length()) rest.put(now.get(i))
            p.edit().putString("tg_out", rest.toString()).apply()
        }
    }
}
