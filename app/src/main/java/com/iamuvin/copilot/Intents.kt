package com.iamuvin.copilot

import java.util.Locale

/** Every voice command in one table (1.0 Part G): fixed phrases, prefixes that take text, and free-speech keywords. No Android. */
object Intents {
    /**
     * One command. For an [arg] intent, [phrases] are the prefixes ("take me to "); the text after one is the argument.
     * [keywords]: each inner list is a rule whose words must all appear as whole words. [parked]: refused at 5 km/h and up.
     */
    class Intent(val id: String, val phrases: List<String>, val keywords: List<List<String>> = emptyList(), val arg: Boolean = false, val parked: Boolean = false)

    class Match(val id: String, val arg: String?)

    val ALL: List<Intent> = listOf(
        // eta first: its keywords win over time's and home's ("what time will we arrive", "how long to drive home").
        Intent("eta", listOf("how long", "when will we arrive", "eta"), listOf(listOf("how", "long"), listOf("arrive"), listOf("time", "left"))),
        Intent("home", listOf("take me home", "go home", "home"), listOf(listOf("take", "home"), listOf("go", "home"), listOf("drive", "home"))),
        Intent("go", listOf("navigate to ", "take me to ", "go to ", "drive to ", "directions to "), arg = true),
        Intent("save_home", listOf("save this as home")),
        Intent("phone_link", listOf("open car play", "phone link")),
        Intent("play", listOf("play")),
        Intent("pause", listOf("pause")),
        Intent("next", listOf("next")),
        Intent("previous", listOf("previous")),
        Intent("time", listOf("what time is it"), listOf(listOf("time"))),
        Intent("speed", listOf("how fast", "what's my speed"), listOf(listOf("how", "fast"), listOf("speed"))),
        Intent("weather", listOf("weather", "what's the weather"), listOf(listOf("weather"))),
        Intent("status", listOf("status", "good morning")),
        Intent("who", listOf("who are you")),
        Intent("settings", listOf("open settings"), parked = true),
        Intent("spin", listOf("show me the car"), parked = true),
        Intent("hazard", listOf("mark hazard")),
        Intent("bump", listOf("that's a bump", "that is a bump")),
        Intent("flood", listOf("flood here")),
        // 1.1 I voice marks (road_marks): a confirmed spot where the car is now; "remove that" the nearest one behind.
        Intent("pothole_here", listOf("pothole here")),
        Intent("bump_here", listOf("bump here")),
        Intent("rough_here", listOf("rough road here")),
        Intent("dog_here", listOf("dog here")),
        Intent("remove_spot", listOf("remove that")),
        Intent("road", listOf("what road is this", "which road")),
        Intent("limit_50", listOf("limit fifty")),
        Intent("limit_70", listOf("limit seventy")),
        Intent("limit_120", listOf("limit one twenty", "limit one hundred twenty", "limit hundred twenty")),
        Intent("limit_150", listOf("limit one fifty", "limit one hundred fifty", "limit hundred fifty")),
        Intent("hello", listOf("say hello")),
        Intent("cancel", listOf("cancel")),
        Intent("not_now", listOf("no", "nowhere", "not now", "no thanks", "no thank you", "nothing", "not yet")),
        Intent("yes", listOf("yes", "yes please", "send it")),
        Intent("map_close", listOf("close the map"), listOf(listOf("close", "map"))), // before map, so "close the map now" never opens it
        Intent("map", listOf("show the map", "open the map"), listOf(listOf("map"))),
        Intent("end_trip", listOf("end trip", "end the trip", "cancel navigation", "stop navigation")), // 1.0.4: also ends Google Maps' route
        // Only an opening word opens video: "close youtube" or "stop the cinema" must never start it (review).
        Intent("cinema", listOf("open cinema", "play youtube"), listOf(listOf("open", "youtube"), listOf("play", "youtube"), listOf("watch", "youtube"), listOf("put", "youtube"), listOf("open", "cinema")), parked = true),
        Intent("parked", listOf("where did i park", "where is the car"), listOf(listOf("where", "park"), listOf("where", "car"))),
        Intent("where_am_i", listOf("where am i"), listOf(listOf("where", "am", "i"))),
        Intent("trip", listOf("trip report", "how was the trip"), listOf(listOf("trip"))),
        Intent("mute", listOf("mute captain", "be quiet"), listOf(listOf("mute"), listOf("quiet"))),
        Intent("unmute", listOf("unmute captain", "speak again")),
        Intent("briefing", listOf("briefing"), listOf(listOf("briefing"))),
        Intent("messages", listOf("read messages", "any messages"), listOf(listOf("messages"))),
        Intent("read_it", listOf("read it")),
        Intent("reply", listOf("reply "), arg = true),
        Intent("sign", listOf("what does that sign say")),
        Intent("sinhala", listOf("speak sinhala")),
        Intent("english", listOf("speak english")),
    )

    private val FILLER = setOf("please", "captain", "hey", "the", "my", "aqua")
    private val FILLER_YOU = setOf("can", "could", "would") // filler only when "you" follows

    private val exact: Map<String, String> by lazy {
        ALL.filter { !it.arg }.flatMap { i -> i.phrases.map { normalise(it) to i.id } }.toMap()
    }

    /** Lowercase words with punctuation gone (apostrophes and combining marks kept), fillers still in. */
    private fun words(s: String): List<String> =
        s.lowercase(Locale.ROOT).replace('‘', '\'').replace('’', '\'').replace('ʼ', '\'')
            .replace(Regex("[^\\p{L}\\p{M}\\p{N}'\\s]"), " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** Indices into [w] of the words that are not filler. */
    private fun kept(w: List<String>): List<Int> {
        val out = ArrayList<Int>()
        var i = 0
        while (i < w.size) {
            when {
                w[i] in FILLER_YOU && w.getOrNull(i + 1) == "you" -> i += 2
                w[i] in FILLER -> i++
                else -> out += i++
            }
        }
        return out
    }

    /** Lowercase, plain apostrophes, no punctuation, single spaces, no filler words (please, captain, hey, can you, ...). */
    fun normalise(s: String): String {
        val w = words(s)
        return kept(w).joinToString(" ") { w[it] }
    }

    /** The command in [text], or null. [places]: lowercase saved place names, plus "home". */
    fun match(text: String, places: Set<String>): Match? {
        val w = words(text)
        val k = kept(w)
        val n = k.map { w[it] }
        if (n.isEmpty()) return null
        val joined = n.joinToString(" ")
        exact[joined]?.let { return Match(it, null) }
        for (i in ALL) {
            if (!i.arg) continue
            // Longest prefix first; one said with nothing after it ("reply") is no match, never a shorter prefix.
            for (p in i.phrases.map { normalise(it).split(" ") }.sortedByDescending { it.size }) {
                if (n == p) break
                if (n.size > p.size && n.subList(0, p.size) == p) {
                    // The arg is the words as said after the prefix: filler removal never touches it ("reply on my way").
                    val arg = w.drop(k[p.size - 1] + 1).joinToString(" ")
                    // ...except that a saved place said with filler or punctuation is still that place (review 2026-12-22).
                    if (i.id == "go") places.firstOrNull { normalise(it) == normalise(arg) }?.let { return Match("go", it) }
                    return Match(i.id, arg)
                }
            }
        }
        // A saved place before the keyword rules, as handle() always had it: "cinema city" is a place, not video (review).
        places.firstOrNull { normalise(it) == joined }?.let { return Match("go", it) }
        val set = n.toSet()
        return ALL.firstOrNull { i -> i.keywords.any { set.containsAll(it) } }?.let { Match(it.id, null) }
    }

    /** The offline (Vosk) grammar: every fixed phrase, and each place said alone or after navigate to, take me to, go to. */
    fun grammar(places: Collection<String>): List<String> =
        (ALL.filter { !it.arg }.flatMap { it.phrases } +
            (places + "home").flatMap { listOf(it, "navigate to $it", "take me to $it", "go to $it") }).distinct()

    fun ids(): List<String> = ALL.map { it.id }

    // ---- Gemini's answer (Part G, QA prompt injection): pure, so a hostile corpus is unit-tested (IntentsTest) ----

    /** Never run from Gemini: a message reply always needs the driver's own yes, Home is only saved by the driver. */
    val NOT_GEMINI = setOf("yes", "save_home", "reply", "welcome", "pothole_here", "bump_here", "rough_here", "dog_here", "remove_spot")
    const val NO_MATCH = "I didn't get that. Try: take me home, weather, or where am I."
    const val STOPPED = "That's available when we're stopped."

    /** What to do with Gemini's answer: run intent [run] with [arg], else speak [say]. */
    class Reply(val run: String?, val arg: String?, val say: String)

    /**
     * Gemini's `{intent, arg, say}`: a known id (not [NOT_GEMINI]) runs, parked ones refused while [moving]; else its say,
     * capped at 400 characters (the arg at 200). Only top-level string fields count: nested objects, numbers and
     * duplicate keys never pick an intent. JSON is never read aloud: a broken object gives its say, plain words are
     * spoken as they are (as text, never an intent).
     */
    fun reply(text: String, moving: Boolean): Reply {
        fun say(s: String?) = s?.let { MainActivity.clean(it).take(400) }?.ifBlank { null } ?: NO_MATCH
        val f = fields(text) ?: return Reply(null, null,
            say(if ('{' in text || "\"say\"" in text) Regex("\"say\"\\s*:\\s*\"([^\"]*)\"").find(text)?.groupValues?.get(1) else text))
        val i = f["intent"]?.let { id -> ALL.firstOrNull { it.id == id && id !in NOT_GEMINI } }
            ?: return Reply(null, null, say(f["say"]))
        if (i.parked && moving) return Reply(null, null, STOPPED)
        return Reply(i.id, f["arg"]?.let { MainActivity.clean(it).take(200) }?.ifBlank { null }, "")
    }

    /** A look (sign) answer: only ever spoken, whatever it says. */
    fun look(text: String): String = MainActivity.clean(text).take(400).ifBlank { "Can't see right now." }

    private object Other // a value that isn't a string or null
    private class Bad : Exception()

    /** The top-level string or null fields of the first JSON object in [s]; null when there's none or it's broken. */
    fun fields(s: String): Map<String, String?>? {
        val at = s.indexOf('{')
        if (at < 0) return null
        val p = intArrayOf(at)
        return try { @Suppress("UNCHECKED_CAST") (value(s, p, 0, keep = true) as Map<String, String?>) } catch (e: Bad) { null }
    }

    private fun ws(s: String, p: IntArray) { while (p[0] < s.length && s[p[0]].isWhitespace()) p[0]++ }
    private fun next(s: String, p: IntArray): Char { ws(s, p); if (p[0] >= s.length) throw Bad(); return s[p[0]] }

    /** One JSON value at p: a String, null, a Map (the top object only, [keep]) or [Other]. Depth over 32 is refused. */
    private fun value(s: String, p: IntArray, depth: Int, keep: Boolean = false): Any? {
        if (depth > 32) throw Bad()
        when (val c = next(s, p)) {
            '"' -> return str(s, p)
            '{', '[' -> {
                val close = if (c == '{') '}' else ']'
                val out = HashMap<String, Any?>()
                p[0]++
                if (next(s, p) == close) { p[0]++; return if (keep) out.filterValues { it !is Other } else Other }
                while (true) {
                    if (c == '{') {
                        if (next(s, p) != '"') throw Bad()
                        val k = str(s, p)
                        if (next(s, p) != ':') throw Bad()
                        p[0]++
                        val v = value(s, p, depth + 1)
                        if (keep) { if (out.containsKey(k)) throw Bad(); out[k] = v } // a duplicate key is a broken object
                    } else value(s, p, depth + 1)
                    when (next(s, p)) { ',' -> p[0]++; close -> { p[0]++; return if (keep) out.filterValues { it !is Other } else Other }; else -> throw Bad() }
                }
            }
            else -> {
                val st = p[0]
                while (p[0] < s.length && (s[p[0]].isLetterOrDigit() || s[p[0]] in "+-.")) p[0]++
                return when (val w = s.substring(st, p[0])) {
                    "null" -> null
                    "true", "false" -> Other
                    else -> if (w.toDoubleOrNull() != null) Other else throw Bad()
                }
            }
        }
    }

    /** A JSON string at p (on its opening quote), escapes decoded. */
    private fun str(s: String, p: IntArray): String {
        val b = StringBuilder()
        var i = p[0] + 1
        while (true) {
            if (i >= s.length) throw Bad()
            val c = s[i++]
            when {
                c == '"' -> { p[0] = i; return b.toString() }
                c == '\\' -> {
                    if (i >= s.length) throw Bad()
                    when (val e = s[i++]) {
                        '"', '\\', '/' -> b.append(e)
                        'b' -> b.append('\b'); 'f' -> b.append('\u000C'); 'n' -> b.append('\n'); 'r' -> b.append('\r'); 't' -> b.append('\t')
                        'u' -> { if (i + 4 > s.length) throw Bad(); b.append(s.substring(i, i + 4).toIntOrNull(16)?.toChar() ?: throw Bad()); i += 4 }
                        else -> throw Bad()
                    }
                }
                c < ' ' -> throw Bad()
                else -> b.append(c)
            }
        }
    }
}
