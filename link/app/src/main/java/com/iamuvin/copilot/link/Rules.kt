package com.iamuvin.copilot.link

import java.util.Locale

/** Car sync rules from docs/LINK.md that need no Android, so the JVM tests cover them. */
object Rules {
    /** The speed alert steps (LINK.md › Car sync). */
    val LIMITS = intArrayOf(50, 70, 120, 150)

    /** The next step above [sl] (or below it when [up] is false), or null at the end. [sl] may be a road limit off the steps, like 60. */
    fun step(sl: Int, up: Boolean): Int? = if (up) LIMITS.firstOrNull { it > sl } else LIMITS.lastOrNull { it < sl }

    /**
     * A pinned go, "@lat,lng Name" (LINK.md › 1.0): one tap at any speed. Locale.US, as the car's parser needs a dot.
     * The name loses brackets (the car's 32-bracket line limit) and line breaks, and is cut to 40 characters.
     */
    fun goQ(la: Double, lo: Double, name: String?): String {
        val n = name?.let(::clean).orEmpty()
        return String.format(Locale.US, "@%.5f,%.5f", la, lo) + if (n.isEmpty()) "" else " $n"
    }

    /**
     * Save place: the car's sp wants "lat,lng,Name". Null for a blank name. "Home" goes too (R3, 2026-12-23): a Pixel act is
     * confirmed on the car (the sealed session), which saves it as Home and answers "Home updated." when it replaces one.
     */
    fun spQ(la: Double, lo: Double, name: String): String? {
        val n = clean(name)
        if (n.isEmpty()) return null
        return String.format(Locale.US, "%.5f,%.5f,%s", la, lo, n)
    }

    /** The name part of a go: after the coordinates of "@lat,lng Name", else the whole text. */
    fun goName(q: String) = if (q.startsWith("@")) q.substringAfter(' ', "") else q

    /** Recent destinations: [q] first, no repeat, at most [max]. */
    fun recent(list: List<String>, q: String, max: Int) = (listOf(q) + list.filter { it != q }).take(max)

    /** Whole minutes to [etaS] (unix s) from [nowMs], rounded up, never negative: the chip reads "1 min" until arrival. */
    fun etaMin(etaS: Long, nowMs: Long) = ((etaS * 1000 - nowMs + 59_999) / 60_000).coerceAtLeast(0).toInt()

    private fun clean(s: String): String {
        val t = s.map { c -> when (c) { '[', '{' -> '('; ']', '}' -> ')'; else -> if (c.isISOControl()) ' ' else c } }.joinToString("")
        val trimmed = t.trim().replace(Regex("\\s+"), " ")
        return if (trimmed.codePointCount(0, trimmed.length) <= 40) trimmed else trimmed.substring(0, trimmed.offsetByCodePoints(0, 40)).trim()
    }

    /**
     * The Live Update shows only in flight: linked with a snap (or inside the 60 s grace) and driving, or stopped
     * mid-trip. The car sends pt only when stopped with no trip running; s alone flips to parked at every red light.
     */
    // ponytail: a car that has never parked since install has no parked_at, so no pt, and reads as in flight while parked.
    fun inFlight(linked: Boolean, s: String?, hasPt: Boolean) = linked && (s == "driving" || !hasPt)

    /** The Live Update's traffic words from tf (minutes of delay), or null when unknown. The car speaks moderate from 5, heavy from 10. */
    fun traffic(tf: Int): String? = when { tf < 0 -> null; tf < 5 -> "light traffic"; tf < 10 -> "moderate traffic"; else -> "heavy traffic" }
}

/**
 * Car on and off on the Pixel (LINK.md): the car is off only when the socket has been gone 60 s, and a reconnect within
 * 10 min of it going continues the same flight. Times are elapsedRealtime, so a clock change can't move them.
 */
class Flight {
    var since = 0L; private set   // this flight's start, 0 before the first link
    var goneAt = 0L; private set  // when the socket went, 0 while linked

    /** A sealed session began: true when it is a new flight. */
    @Synchronized fun linked(now: Long): Boolean {
        val fresh = since == 0L || (goneAt != 0L && now - goneAt > SAME_FLIGHT)
        if (fresh) since = now
        goneAt = 0L
        return fresh
    }

    /** The socket went (or the car said bye). A second call keeps the first time. */
    @Synchronized fun gone(now: Long) { if (goneAt == 0L && since != 0L) goneAt = now }

    /** Off: never linked, or gone for 60 s. */
    @Synchronized fun off(now: Long) = since == 0L || (goneAt != 0L && now - goneAt >= OFF_AFTER)

    companion object {
        const val OFF_AFTER = 60_000L
        const val SAME_FLIGHT = 10 * 60_000L
    }
}
