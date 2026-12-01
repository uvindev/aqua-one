package com.iamuvin.copilot

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * "Aqua One HQ": the forum group with one topic per kind of message. Network work runs on the
 * Telegram poll thread. Linking: Uvin sends /link inside each topic; the car stores that topic's
 * message_thread_id under its name. Only the user id from the private link is obeyed here.
 */
object Hq {
    val TOPICS = listOf("Launcher", "Trips", "Parked", "Alerts", "Fuel & Costs", "Service & Reminders", "Voice Notes", "Wrapped & Stats", "System")

    // Set by MainActivity each tick (UI thread), read by the poll thread.
    @Volatile var cardText: String? = null
    @Volatile var cardUrl: String? = null
    @Volatile var driving = false
    @Volatile var la: Double? = null
    @Volatile var lo: Double? = null

    private fun p(c: Context) = MainActivity.prefs(c)
    fun group(c: Context): Long = p(c).getLong("hq_chat", 0L)
    private fun topics(c: Context) = JSONObject(p(c).getString("hq_topics", null) ?: "{}")

    /** The thread id for a linked topic, or null. */
    fun thread(c: Context, topic: String): Long? =
        if (group(c) == 0L) null else topics(c).optLong(topic, 0L).takeIf { it != 0L }

    /** Topic name for a thread id in the linked group, or null. */
    fun topicOf(c: Context, threadId: Long): String? {
        val t = topics(c)
        return t.keys().asSequence().firstOrNull { t.optLong(it) == threadId }
    }

    /**
     * A message from the group, already checked to be from Uvin's user id. Returns the topic name if it should
     * reach the car's command handler, null if it was handled here (/link) or doesn't belong to the linked group.
     */
    fun onGroupMessage(c: Context, t: String, msg: JSONObject): String? {
        val chat = msg.getJSONObject("chat")
        if (chat.optString("type") != "supergroup") return null
        val threadId = msg.optLong("message_thread_id", 0L)
        val text = msg.optString("text").trim()
        if (text.substringBefore(' ').substringBefore('@') == "/link") {
            // "/link Trips" names the topic outright. Plain "/link" reads the name the topic was created with, which is
            // missing when the message replies to another one and stale after a rename.
            val name = text.substringAfter(' ', "").trim()
                .ifEmpty { msg.optJSONObject("reply_to_message")?.optJSONObject("forum_topic_created")?.optString("name").orEmpty() }
            val topic = topicNamed(name)
            val inTopic = threadId != 0L && msg.optBoolean("is_topic_message") // a reply in General also has a thread id
            val reply = when {
                !inTopic -> "Send /link inside one of the topics: ${TOPICS.joinToString(", ")}."
                topic == null -> "Which topic is this? Send /link and its name here, for example /link Trips. Topics: ${TOPICS.joinToString(", ")}."
                else -> {
                    val chatId = chat.getLong("id")
                    // A new group replaces the old one; its topics link afresh.
                    val same = chatId == group(c)
                    val map = if (same) topics(c) else JSONObject()
                    map.put(topic, threadId)
                    val e = p(c).edit().putLong("hq_chat", chatId).putString("hq_topics", map.toString())
                    if (!same) e.remove("hq_card").remove("hq_card_text").remove("hq_live").remove("hq_live_at") // old group's ids
                    e.apply()
                    "Linked: $topic. (${map.length()} of ${TOPICS.size} topics)" + adminNote(t, chatId)
                }
            }
            post(t, chat.getLong("id"), threadId.takeIf { inTopic }, reply) // a General reply's thread id is no topic
            return null
        }
        if (chat.getLong("id") != group(c)) {
            if (text.substringBefore(' ').substringBefore('@') == "/start") // a group that isn't linked yet
                post(t, chat.getLong("id"), threadId.takeIf { msg.optBoolean("is_topic_message") }, "Aqua One here. Link this group: send /link inside each topic (${TOPICS.joinToString(", ")}).")
            return null
        }
        return topicOf(c, threadId) ?: "" // "" = General or an unlinked topic: commands still answer there
    }

    private fun norm(s: String) = s.lowercase(Locale.ROOT).replace(" and ", " & ").filter { it.isLetterOrDigit() }

    /** A topic from what Uvin typed or named it: case, emoji and "and" for "&" don't matter; a unique prefix works. */
    fun topicNamed(name: String): String? {
        val n = norm(name)
        if (n.isEmpty()) return null
        return TOPICS.firstOrNull { norm(it) == n } ?: TOPICS.filter { norm(it).startsWith(n) }.singleOrNull()
    }

    /** The card needs pinning, and Voice Notes text only reaches a bot that is an admin (or has privacy mode off). */
    private fun adminNote(t: String, chatId: Long): String {
        val me = Telegram.call(t, "getChatMember", mapOf("chat_id" to chatId.toString(), "user_id" to t.substringBefore(':'))) as? JSONObject
            ?: return ""
        val ok = me.optString("status") == "creator" || (me.optString("status") == "administrator" && me.optBoolean("can_pin_messages"))
        return if (ok) "" else " Make the bot an admin that can pin messages, or the Launcher card can't be pinned and Voice Notes won't reach the car."
    }

    /** Sends now (poll thread). Returns the message id, or null. */
    fun post(t: String, chatId: Long, threadId: Long?, text: String, markup: String? = null): Long? {
        val params = mutableMapOf("chat_id" to chatId.toString(), "text" to text.take(4000), "disable_web_page_preview" to "true")
        threadId?.let { params["message_thread_id"] = it.toString() }
        markup?.let { params["reply_markup"] = it }
        return (Telegram.call(t, "sendMessage", params) as? JSONObject)?.optLong("message_id")
    }

    // ---- Launcher card --------------------------------------------------------------------------

    private var cardAt = 0L

    /**
     * Posts and pins the dashboard card in Launcher, then edits it at most once a minute and only when
     * the text changed. The inline button opens the Main Mini App with the snapshot as start_param.
     */
    /** Refreshes the pinned card every 60 s while driving, every 5 min parked; [force] (back online) skips both checks. */
    fun card(c: Context, t: String, text: String, startapp: String, force: Boolean = false) {
        val thread = thread(c, "Launcher") ?: return
        val now = SystemClock.elapsedRealtime()
        val every = if (driving) 60_000L else 300_000L
        if (!force && cardAt != 0L && now - cardAt < every) return
        if (!force && text == p(c).getString("hq_card_text", null) && now - cardAt < every) return
        cardAt = now
        val markup = JSONObject().put("inline_keyboard", JSONArray().put(JSONArray().put(
            JSONObject().put("text", "Open Aqua One").put("url", startapp)))).toString()
        val id = p(c).getLong("hq_card", 0L)
        if (id != 0L) {
            val ok = Telegram.call(t, "editMessageText", mapOf("chat_id" to group(c).toString(), "message_id" to id.toString(),
                "text" to text, "reply_markup" to markup, "disable_web_page_preview" to "true")) != null
            val err = Telegram.lastError.orEmpty()
            if (ok || err.contains("not modified")) { p(c).edit().putString("hq_card_text", text).apply(); return }
            if (Telegram.lastWasNetwork || err.contains("Too Many Requests")) return // try next minute
            // Any other refusal (deleted, can't be edited, wrong chat): post a fresh card below.
        }
        val newId = post(t, group(c), thread, text, markup) ?: return
        Telegram.call(t, "pinChatMessage", mapOf("chat_id" to group(c).toString(), "message_id" to newId.toString(), "disable_notification" to "true"))
        p(c).edit().putLong("hq_card", newId).putString("hq_card_text", text).apply()
    }

    // ---- Live location in Parked ----------------------------------------------------------------

    private var liveEditAt = 0L
    private const val LIVE_PERIOD = 28_800 // 8 h, inside the Bot API's 60 to 86,400 s range

    /**
     * While driving: one live location in Parked, moved at most every 30 s. On parking: stop it and leave a
     * final pin with the time. State lives in prefs so a restart mid-trip carries on with the same message.
     */
    fun live(c: Context, t: String, driving: Boolean, la: Double?, lo: Double?) {
        val thread = thread(c, "Parked") ?: return
        val g = group(c).toString()
        val id = p(c).getLong("hq_live", 0L)
        val started = p(c).getLong("hq_live_at", 0L)
        if (driving && la != null && lo != null) {
            val expired = id != 0L && System.currentTimeMillis() - started > (LIVE_PERIOD - 600) * 1000L
            if (id == 0L || expired) {
                if (expired) Telegram.call(t, "stopMessageLiveLocation", mapOf("chat_id" to g, "message_id" to id.toString()))
                val res = Telegram.call(t, "sendLocation", mapOf("chat_id" to g, "message_thread_id" to thread.toString(),
                    "latitude" to la.toString(), "longitude" to lo.toString(), "live_period" to LIVE_PERIOD.toString())) as? JSONObject
                res?.optLong("message_id")?.let { p(c).edit().putLong("hq_live", it).putLong("hq_live_at", System.currentTimeMillis()).apply() }
                liveEditAt = SystemClock.elapsedRealtime()
            } else if (SystemClock.elapsedRealtime() - liveEditAt >= 30_000) {
                liveEditAt = SystemClock.elapsedRealtime()
                Telegram.call(t, "editMessageLiveLocation", mapOf("chat_id" to g, "message_id" to id.toString(),
                    "latitude" to la.toString(), "longitude" to lo.toString()))
            }
        } else if (!driving && id != 0L) {
            Telegram.call(t, "stopMessageLiveLocation", mapOf("chat_id" to g, "message_id" to id.toString()))
            p(c).edit().remove("hq_live").remove("hq_live_at").apply()
            if (la != null && lo != null) {
                Telegram.call(t, "sendLocation", mapOf("chat_id" to g, "message_thread_id" to thread.toString(),
                    "latitude" to la.toString(), "longitude" to lo.toString()))
                post(t, group(c), thread, "Parked at ${java.text.SimpleDateFormat("HH:mm", Locale.UK).format(java.util.Date())}. ${Logbook.link(la, lo)}")
            }
        }
    }
}
