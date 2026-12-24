package com.iamuvin.copilot

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.min

/** Car sync for 1.0: which Pixel act runs at which speed, at most one a second. */
object Acts {
    val ANY_SPEED = setOf("home", "status", "brief", "lim", "talk", "mute", "end") // end: End trip (1.0.4), one tap
    val PARKED = setOf("say", "sp", "fuel", "done", "spin", "yt", "welcome", "dp", "warns", "warn_mark") // welcome: its name was typed (LINK.md 1.0); dp: Remove (1.0.4); warns: Trip review (1.1.7)
    private val YT_ID = Regex("[A-Za-z0-9_-]{11}")

    /** A go target: coordinates from "@lat,lng Name", or a free-text place with [la] and [lo] null. */
    class Go(val name: String, val la: Double?, val lo: Double?)

    /** "@lat,lng Name" (name may be empty) gives coordinates; anything else is free text; blank is null. */
    fun parseGo(q: String): Go? {
        val t = q.trim()
        if (t.isEmpty()) return null
        if (t.startsWith("@")) {
            val sp = t.indexOf(' ').let { if (it < 0) t.length else it }
            val ll = t.substring(1, sp).split(",")
            val la = ll.getOrNull(0)?.toDoubleOrNull()
            val lo = ll.getOrNull(1)?.toDoubleOrNull()
            if (ll.size == 2 && la != null && lo != null && la in -90.0..90.0 && lo in -180.0..180.0)
                return Go(t.substring(sp).trim(), la, lo)
        }
        return Go(t, null, null)
    }

    /** True when act [a] with [q] may run now: unknown acts never; a known place or coordinates go at any speed, free-text go parked only. */
    fun allowed(a: String, q: String, moving: Boolean, places: Set<String>): Boolean = when (a) {
        in ANY_SPEED -> true
        in PARKED -> !moving
        "go" -> {
            val g = parseGo(q)
            val n = q.trim().lowercase()
            when {
                g == null -> false // nothing to go to
                g.la != null || n == "home" || places.any { it.lowercase() == n } -> true
                else -> !moving
            }
        }
        else -> false
    }

    /** At most one act per [gapMs]; a refused act doesn't move the window. */
    class ActGate(private val gapMs: Long = 1000L) {
        private var last: Long? = null

        fun allow(now: Long): Boolean {
            val l = last
            if (l != null && now - l < gapMs) return false
            last = now
            return true
        }
    }

    /** [q] when it is exactly an 11-character YouTube video id, never a URL, else null. */
    fun ytId(q: String): String? = if (YT_ID.matches(q)) q else null
}

/** The live map camera by speed (B1), and when a drag stops it following the car. */
object LiveMapRules {
    // 1.1.7 off the route: this far from the drawn line on this many fixes in a row (GPS scatter is under it), at most once a minute.
    const val OFF_ROUTE_M = 100.0
    const val OFF_ROUTE_FIXES = 3
    const val REROUTE_MS = 60_000L

    /** Fixes in a row off the line: one more when [metres] is past [OFF_ROUTE_M], else back to 0. */
    fun offCount(n: Int, metres: Double) = if (metres > OFF_ROUTE_M) n + 1 else 0

    /** Ask Google for a new route from here: off the line long enough, and not within a minute of the last ask. */
    fun reroute(n: Int, sinceLastMs: Long) = n >= OFF_ROUTE_FIXES && sinceLastMs >= REROUTE_MS

    const val NEAR_KMH = 40f   // under this, street zoom 17
    const val MID_KMH = 70f    // under this, 16; else 15
    const val TILT_KMH = 5f    // from this, tilt 45°
    const val HEADING_KMH = 10f // above this, heading up

    fun zoom(kmh: Float): Float = when { kmh < NEAR_KMH -> 17f; kmh < MID_KMH -> 16f; else -> 15f }
    fun tilt(kmh: Float): Float = if (kmh >= TILT_KMH) 45f else 0f
    fun headingUp(kmh: Float): Boolean = kmh > HEADING_KMH

    /**
     * Google's encoded polyline (Routes `encodedPolyline`) to (lat, lng) points: 5-bit chunks of zig-zag deltas, 1e-5 degrees.
     * A truncated or garbled tail is dropped, never thrown: the route line is decoration, the car must not crash on it.
     */
    fun decode(s: String): List<Pair<Double, Double>> {
        val out = ArrayList<Pair<Double, Double>>()
        var i = 0; var la = 0; var lo = 0
        fun next(): Int? {
            var r = 0; var shift = 0
            while (i < s.length && shift < 32) {
                val b = s[i++].code - 63
                if (b !in 0..63) return null
                r = r or ((b and 0x1f) shl shift)
                shift += 5
                if (b < 0x20) return if (r and 1 != 0) (r shr 1).inv() else r shr 1
            }
            return null
        }
        while (i < s.length) {
            la += next() ?: break
            lo += next() ?: break
            out += la / 1e5 to lo / 1e5
        }
        return out
    }

    /** A drag pauses following until [recentre] or [resumeMs] after the last drag. */
    class Follow(private val resumeMs: Long = 10_000L) {
        private var draggedAt: Long? = null

        fun dragged(now: Long) { draggedAt = now }
        fun recentre() { draggedAt = null }
        fun following(now: Long): Boolean = draggedAt.let { it == null || now - it >= resumeMs }
    }
}

/** Cinema moving guard (B2): fires once when Cinema was opened this flight and the car held [minKmh] for [holdMs]. */
class CinemaGuard(private val minKmh: Float = 8f, private val holdMs: Long = 3000L) {
    private var armed = false
    private var since: Long? = null // first reading of the current run at or above minKmh

    fun opened() { armed = true; since = null }
    fun flightEnded() { armed = false; since = null }

    /** One speed reading: true the moment the run reaches [holdMs]; any reading below [minKmh] (or NaN) starts it again. */
    fun feed(kmh: Float, now: Long): Boolean {
        if (!armed) return false
        if (!(kmh >= minKmh)) { since = null; return false }
        val s = since ?: now.also { since = it }
        if (now - s < holdMs) return false
        armed = false; since = null
        return true
    }
}

/**
 * After a go hands the route to Google Maps (1.0.4, Uvin's option A), the cockpit comes back to the front once: when Maps
 * shows its navigation notification, at least [minMs] after the go (an older route's ticks don't count sooner), or
 * [fallbackMs] after it, whichever comes first. The fallback is for exact coordinates only: a place as said may leave
 * Maps asking which one, and the cockpit must not cover that question. Any app or screen the driver opens cancels it.
 */
class BringBack(private val minMs: Long = 3000L, private val fallbackMs: Long = 8000L) {
    private var goAt: Long? = null
    private var fallback = true

    fun go(now: Long, fallback: Boolean = true) { goAt = now; this.fallback = fallback }
    fun cancel() { goAt = null }

    /** True once per go: [mapsNav] is Maps' navigation notification being up now. */
    fun due(now: Long, mapsNav: Boolean): Boolean {
        val g = goAt ?: return false
        val age = now - g
        if (age < minMs || (!mapsNav && (!fallback || age < fallbackMs))) return false
        goAt = null
        return true
    }
}

/** Smart destination chips (B3): places the car often ends a trip at on this weekday around this time. */
object SmartDest {
    /** One trip end: [t] wall ms. */
    class TripEnd(val t: Long, val la: Double, val lo: Double)

    const val NEAR_M = 150.0
    const val WINDOW_S = 90 * 60     // ± this much time of day
    const val DAYS = 60L
    const val CAP = 200
    private const val DAY_S = 86_400
    private const val DAY_MS = 86_400_000L

    /**
     * Up to [n] place names: those with trip ends within [NEAR_M] on now's weekday and within ±[WINDOW_S] of now's
     * time of day (across midnight) over the last [DAYS] days, by count then name; then home, office, the rest by name.
     */
    // ponytail: weekday and time of day are separate checks (the spec), so a Tuesday 23:30 end counts for Tuesday 00:30
    // and a Monday 23:30 end doesn't; compare minute of week if late-night trips matter.
    fun rank(ends: List<TripEnd>, places: Map<String, Pair<Double, Double>>, now: Long, zone: ZoneId, n: Int = 3): List<String> {
        val counts = counts(ends, places, now, zone)
        val out = LinkedHashSet<String>()
        counts.filter { it.value > 0 }.keys
            .sortedWith(compareByDescending<String> { counts.getValue(it) }.thenBy(String.CASE_INSENSITIVE_ORDER) { it })
            .forEach { out += it }
        listOf("home", "office").forEach { w -> places.keys.firstOrNull { it.equals(w, ignoreCase = true) }?.let { out += it } }
        out += places.keys.sortedWith(String.CASE_INSENSITIVE_ORDER)
        return out.take(n)
    }

    const val GUESS_MIN = 3

    /** 1.1.7 C: the one place to offer at start, only from real history: the top place with [GUESS_MIN] or more trip ends now; else null. */
    fun guess(ends: List<TripEnd>, places: Map<String, Pair<Double, Double>>, now: Long, zone: ZoneId): String? =
        counts(ends, places, now, zone).filter { it.value >= GUESS_MIN }.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.key }).firstOrNull()?.key

    /** Trip ends near each place on now's weekday within ±[WINDOW_S] of now's time of day, over the last [DAYS] days. */
    private fun counts(ends: List<TripEnd>, places: Map<String, Pair<Double, Double>>, now: Long, zone: ZoneId): Map<String, Int> {
        val z = Instant.ofEpochMilli(now).atZone(zone)
        val nowS = z.toLocalTime().toSecondOfDay()
        val near = ends.filter {
            val e = Instant.ofEpochMilli(it.t).atZone(zone)
            val d = abs(e.toLocalTime().toSecondOfDay() - nowS)
            now - it.t in 0..DAYS * DAY_MS && e.dayOfWeek == z.dayOfWeek && min(d, DAY_S - d) <= WINDOW_S
        }
        return places.mapValues { (_, p) -> near.count { Geo.metres(it.la, it.lo, p.first, p.second) <= NEAR_M } }
    }

    /** [ends] plus [e], the newest [cap] kept. */
    fun addEnd(ends: List<TripEnd>, e: TripEnd, cap: Int = CAP): List<TripEnd> = (ends + e).takeLast(cap)
}

/** Offline answers (0.11): when Gemini says nothing in 3 s, Captain answers speed, ETA, parked spot and fuel cost from local data. */
object Offline {
    private val KEYS = listOf(
        // parked before eta: "how long have I been parked" is about the car, not the trip (review 2026-12-22).
        "speed" to listOf("how fast", "speed"),
        "parked" to listOf("where did i park", "where is the car", "parked", "park"),
        "eta" to listOf("how long", "when will", "arriv", "eta", "time to"),
        "cost" to listOf("cost", "spent", "fuel cost", "today"),
    ).map { (i, ks) -> i to ks.map { Regex("\\b" + Regex.escape(it)) } } // a leading boundary only: "costs" and "arriving" match, "beta" doesn't

    /** "speed", "parked", "eta" or "cost" by keyword at a word start, first match in that order, else null. */
    fun intent(q: String): String? {
        val t = q.lowercase()
        return KEYS.firstOrNull { (_, rs) -> rs.any { it.containsMatchIn(t) } }?.first
    }

    /** The spoken line for [intent] from what the car knows; null fields give the "don't know" line. */
    fun answer(intent: String?, kmh: Int?, etaMin: Int?, dest: String?, parkedPlace: String?, parkedMin: Int?, costRs: Int?): String =
        when (intent) {
            "speed" -> if (kmh == null) "I don't have a speed yet." else "We're doing $kmh kilometres an hour."
            "eta" -> if (etaMin == null || dest == null) "No destination set." else "About $etaMin minutes to $dest."
            "parked" -> when {
                parkedMin == null -> "I don't know where the car is parked."
                parkedPlace == null -> "The car is parked where you left it, $parkedMin minutes ago."
                else -> "The car is parked at $parkedPlace, $parkedMin minutes ago."
            }
            "cost" -> if (costRs == null) "No fuel cost yet today." else "About Rs $costRs on fuel today."
            else -> "No signal, ask again later."
        }
}

/** Why the car's last processes ended (getHistoricalProcessExitReasons, API 30), as HQ › System's plain words; other reasons are not reported. */
object Exits {
    /** ApplicationExitInfo REASON_LOW_MEMORY 3, CRASH 4, CRASH_NATIVE 5, ANR 6. Never the description: it can hold app text. */
    fun what(reason: Int): String? = when (reason) { 3 -> "a low-memory kill"; 4 -> "a crash"; 5 -> "a native crash"; 6 -> "an ANR (not responding)"; else -> null }
}
