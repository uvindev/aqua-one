package com.iamuvin.copilot.link

import java.security.MessageDigest
import java.util.Locale

/** Messages read aloud (1.0 Part I): which notifications are messages, who sent them, and how often to speak. No Android. */
object Msg {
    /** Messaging apps we read, by package, to the name spoken. */
    val APPS = mapOf(
        "com.whatsapp" to "WhatsApp", "com.whatsapp.w4b" to "WhatsApp",
        "com.google.android.apps.messaging" to "Messages",
        "org.telegram.messenger" to "Telegram", "org.telegram.messenger.web" to "Telegram",
    )

    const val MAX = 300     // text cap, in chars
    const val FROM_MAX = 40 // sender cap, in chars

    /** One message. [from] is "Sender" for a 1:1 chat, "Sender in Group" for a group. */
    class Parsed(val app: String, val from: String, val text: String, val group: Boolean)

    // The apps' own status notes, matched against the whole trimmed, lower-cased text.
    private val STATUS = listOf(
        Regex("checking for new messages(…|\\.{3})?"),
        Regex("whatsapp web is currently active"),
        Regex("backup in progress(…|\\.{3}| \\(?\\d+%\\)?)?"),
        Regex("updating(…|\\.{3})?"),
        Regex("waiting for network(…|\\.{3})?"),
        Regex("\\d+ new messages?"),
        Regex("\\d+ messages? from \\d+ chats?"),
    )
    private val COUNT = Regex("\\s*\\(\\d+ (new )?messages?\\)$") // "Family (3 messages)"

    /**
     * The message in one notification's extras, or null for an app we don't read, a group summary, blank text, an app
     * status note, or a message [selfName] sent. A group is [isGroup] or a non-null [conversationTitle]; its sender and
     * group come from the title "Group: Sender" (older WhatsApp) or "Sender @ Group", else the title is the sender and
     * [conversationTitle] the group (MessagingStyle). A non-blank [conversationTitle] names the group over the title's.
     */
    fun parse(pkg: String, title: String?, text: String?, conversationTitle: String?, isGroupSummary: Boolean,
              isGroup: Boolean, selfName: String?): Parsed? {
        val app = APPS[pkg] ?: return null
        val body = text?.trim().orEmpty()
        if (isGroupSummary || body.isEmpty()) return null
        val t = title?.trim().orEmpty()
        // Only the app's own notes (no title, or titled with the app's name): a friend's "Updating..." is a message (review).
        if ((t.isEmpty() || t.equals(app, true)) && STATUS.any { it.matches(body.lowercase(Locale.ROOT)) }) return null
        val group = isGroup || conversationTitle != null
        var sender = t
        var from = t
        if (group) {
            var g = ""
            when {
                ": " in t -> { g = t.substringBefore(": "); sender = t.substringAfter(": ") }
                " @ " in t -> { sender = t.substringBefore(" @ "); g = t.substringAfter(" @ ") }
            }
            if (!conversationTitle.isNullOrBlank()) g = conversationTitle
            g = g.replace(COUNT, "").trim(); sender = sender.trim()
            from = if (g.isEmpty() || sender.isEmpty() || g.equals(sender, true)) sender.ifEmpty { g } else "$sender in $g"
        }
        if (!selfName.isNullOrBlank() && sender.equals(selfName.trim(), true)) return null
        return Parsed(app, cut(from, FROM_MAX), cut(body, MAX), group)
    }

    /** [s] cut to [n] chars, never splitting a surrogate pair. */
    private fun cut(s: String, n: Int): String {
        if (s.length <= n) return s
        val e = if (Character.isHighSurrogate(s[n - 1])) n - 1 else n
        return s.substring(0, e).trimEnd()
    }

    /**
     * [from] as the voice should say it: letters, digits, spaces, apostrophes and hyphens; anything else (emoji, symbols)
     * becomes a space. Combining marks and the zero-width joiner stay only after a letter, so Sinhala keeps its vowel
     * signs and conjuncts while an emoji's variation selector goes. "someone" when no letter or digit is left.
     */
    fun speakable(from: String): String {
        val b = StringBuilder()
        var afterLetter = false
        var i = 0
        while (i < from.length) {
            val cp = from.codePointAt(i)
            i += Character.charCount(cp)
            val type = Character.getType(cp)
            val mark = type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt() || cp == 0x200D
            when {
                Character.isLetter(cp) -> { b.appendCodePoint(cp); afterLetter = true }
                mark && afterLetter -> b.appendCodePoint(cp)
                Character.isDigit(cp) || cp == '\''.code || cp == '’'.code || cp == '-'.code -> { b.appendCodePoint(cp); afterLetter = false }
                else -> { b.append(' '); afterLetter = false }
            }
        }
        val s = b.toString().replace(Regex(" +"), " ").trim()
        return if (s.codePoints().anyMatch { Character.isLetterOrDigit(it) }) s else "someone" // by code point: 𝐍𝐢𝐦𝐚𝐥 is letters
    }

    /** At most one announcement per sender (case-insensitive) per [gapMs]. */
    class Announce(private val gapMs: Long = 120_000L) {
        private val last = HashMap<String, Long>()

        fun allow(from: String, now: Long): Boolean {
            last.values.removeAll { now - it >= gapMs } // keeps the map to the last gap's senders
            val k = from.trim().lowercase(Locale.ROOT)
            if (k in last) return false
            last[k] = now
            return true
        }
    }

    /** A short stable id: the first 12 hex chars of SHA-256 of "[pkg]|[key]". */
    fun id(pkg: String, key: String): String =
        MessageDigest.getInstance("SHA-256").digest("$pkg|$key".toByteArray()).take(6).joinToString("") { "%02x".format(it) }
}
