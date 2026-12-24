package com.iamuvin.copilot

import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 1.1.7 self-learning, from Uvin's own drives only, on the player only (never the snapshot, Telegram, the Mini App
 * or a log line with a place). No Android, so LearnTest covers it.
 */

/** A. Speed bumps learn themselves: Uvin's bump marks set the jolt cut, then jolts inside it on 2 days are a speed bump. */
object BumpLearn {
    const val NEAR_M = 15.0
    const val MIN_SAMPLES = 5
    const val JOLT = "jolt" // Potholes.Hit kind of a learned speed bump: warns "Speed bump ahead.", never used to learn

    /** One jolts.csv row: wall ms, kind, lat, lon, km/h, g. */
    class Jolt(val t: Long, val la: Double, val lo: Double, val kmh: Double, val g: Double)

    fun parse(line: String): Jolt? {
        val p = line.trim().split(',')
        if (p.size != 6) return null
        return Jolt(p[0].toLongOrNull() ?: return null, p[2].toDoubleOrNull() ?: return null, p[3].toDoubleOrNull() ?: return null,
            p[4].toDoubleOrNull() ?: return null, p[5].toDoubleOrNull() ?: return null)
    }

    /** The jolt window of a speed bump: g from [gLo] to [gHi], at [kmhMax] or slower. */
    class Cut(val gLo: Double, val gHi: Double, val kmhMax: Double)

    /** From the jolts felt within 15 m of Uvin's own bump marks ([marks]): null under [MIN_SAMPLES] of them. */
    fun cut(jolts: List<Jolt>, marks: List<Potholes.Hit>): Cut? {
        val s = jolts.filter { j -> marks.any { Geo.metres(j.la, j.lo, it.la, it.lo) <= NEAR_M } }
        if (s.size < MIN_SAMPLES) return null
        val g = s.map { it.g }.sorted()
        val v = s.map { it.kmh }.sorted()
        return Cut(q(g, 0.25).coerceIn(0.25, 0.5), g.last() + 0.1, q(v, 0.75) + 5)
    }

    private fun q(s: List<Double>, p: Double) = s[((s.size - 1) * p).toInt()]

    /**
     * New speed bumps: a jolt inside [cut] with another inside it within 15 m on a different day ([day] of wall ms),
     * and no voice mark, bump label or confirmed pothole within 15 m already. One per spot.
     */
    // ponytail: O(n²) over the kept jolt files (10 trips), run once a trip on a worker; a grid index if they grow.
    // [no]: spots Uvin removed, kept clear by 2 × [NEAR_M] (GPS scatter spreads one spot past 15 m).
    fun found(jolts: List<Jolt>, cut: Cut, hits: List<Potholes.Hit>, day: (Long) -> Int, no: List<Pair<Double, Double>> = emptyList()): List<Jolt> {
        val ok = jolts.filter { it.g in cut.gLo..cut.gHi && it.kmh <= cut.kmhMax }
        val known = hits.indices.filter { hits[it].kind.isNotEmpty() || hits[it].bump || Potholes.confirmed(hits, it) }.map { hits[it] }
        val out = ArrayList<Jolt>()
        for (j in ok) {
            if (out.any { near(it, j) } || known.any { Geo.metres(j.la, j.lo, it.la, it.lo) <= NEAR_M } ||
                no.any { Geo.metres(j.la, j.lo, it.first, it.second) <= 2 * NEAR_M }) continue
            if (ok.any { day(it.t) != day(j.t) && near(it, j) }) out += j
        }
        return out
    }

    private fun near(a: Jolt, b: Jolt) = Geo.metres(a.la, a.lo, b.la, b.lo) <= NEAR_M
}

/** B. Uvin's usual speed on each 50 m cell, by direction: "You usually slow down ahead" and "faster than usual here". */
object Usual {
    const val MIN_PASSES = 4
    const val KEEP_DAYS = 90
    const val MIN_KMH = 15.0 // slower is a queue, not how the road is driven
    private const val DEG_M = 111_320.0

    /** [kmh] Uvin's usual speed, [n] trips that passed, [day] the last of them. */
    class Cell(var kmh: Double, var n: Int, var day: Int)

    /** A 50 m cell (MyRoads.cell) and one of 8 directions of travel. */
    fun key(cell: String, bearing: Double) = "$cell:${(((bearing % 360 + 360) % 360 + 22.5) / 45).toInt() % 8}"

    /**
     * One trip's pass. Until [MIN_PASSES] it keeps the fastest pass, so one slow first trip doesn't make a road look
     * slow; then it rises fast and falls slowly, so a queue now and then doesn't either.
     */
    fun add(m: MutableMap<String, Cell>, k: String, kmh: Double, day: Int) {
        if (kmh < MIN_KMH) return
        val c = m[k] ?: run { m[k] = Cell(kmh, 1, day); return }
        c.kmh = if (c.n < MIN_PASSES) maxOf(c.kmh, kmh) else c.kmh + (kmh - c.kmh) * if (kmh > c.kmh) 0.3 else 0.1
        c.n++; c.day = day
    }

    fun prune(m: MutableMap<String, Cell>, today: Int) { m.values.removeAll { it.day <= today - KEEP_DAYS } }

    /** Point [d] metres from (la, lo) on [bearing]: flat earth, fine at 250 m. */
    fun ahead(la: Double, lo: Double, bearing: Double, d: Double): Pair<Double, Double> {
        val b = Math.toRadians(bearing)
        return (la + d * cos(b) / DEG_M) to (lo + d * sin(b) / (DEG_M * cos(Math.toRadians(la))))
    }

    /**
     * The lowest usual speed 150 to 250 m ahead in this direction, when [kmh] is [margin] or more above it; else null.
     * ±22.5° reaches the next direction only when the heading is near its edge, so a cross street (90° off) never counts.
     */
    fun slowAhead(m: Map<String, Cell>, la: Double, lo: Double, bearing: Double, kmh: Double, margin: Double): Int? {
        if (kmh < 40 || bearing < 0) return null
        var low: Double? = null
        for (d in 150..250 step 25) {
            val (a, o) = ahead(la, lo, bearing, d.toDouble())
            val cell = MyRoads.cell(a, o)
            for (k in listOf(-22.5, 0.0, 22.5).map { key(cell, bearing + it) }.distinct())
                m[k]?.takeIf { it.n >= MIN_PASSES }?.let { low = minOf(low ?: it.kmh, it.kmh) }
        }
        return low?.takeIf { kmh - it >= margin }?.let { (it / 5).roundToInt() * 5 }
    }

    /** At least [ratio] times and 15 km/h over the usual speed of cell [k]. */
    fun faster(m: Map<String, Cell>, k: String, kmh: Double, ratio: Double): Boolean {
        val c = m[k]?.takeIf { it.n >= MIN_PASSES && it.kmh >= 30 } ?: return false
        return kmh >= c.kmh * ratio && kmh - c.kmh >= 15
    }
}

/** D. Every road warning, and Uvin's Right or Wrong on it from the Pixel's Trip review. */
object Warns {
    const val CAP = 200
    const val RIGHT = 1
    const val WRONG = -1

    /** [t] wall ms and the id; [type] the rule; [spot] the Pothole Memory hit's t, 0 for none. */
    class Warn(val t: Long, val type: String, val spot: Long, var mark: Int = 0)

    fun add(list: MutableList<Warn>, w: Warn) { list += w; while (list.size > CAP) list.removeAt(0) }

    /** The rule's bar goes up: 10 or more of its last 20 marked, half or more of them Wrong. */
    fun raised(list: List<Warn>, type: String): Boolean {
        val m = list.filter { it.type == type && it.mark != 0 }.takeLast(20)
        return m.size >= 10 && m.count { it.mark == WRONG } * 2 >= m.size
    }

    /** Two Wrongs on one spot: it goes. [spots]: every hit id of the spot's cluster (each pass may name a different one). */
    fun drop(list: List<Warn>, spots: Set<Long>) = spots.isNotEmpty() && 0L !in spots && list.count { it.spot in spots && it.mark == WRONG } >= 2

    /** A warning id no earlier one has: [now], or one past the last when two land in the same millisecond. */
    fun nextId(list: List<Warn>, now: Long) = maxOf(now, (list.lastOrNull()?.t ?: 0L) + 1)
}
