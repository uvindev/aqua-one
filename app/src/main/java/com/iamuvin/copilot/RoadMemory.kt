package com.iamuvin.copilot

import java.util.Locale
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Distance and direction on the earth, with no Android so the JVM tests cover them. Same haversine as MainActivity.metres. */
object Geo {
    private const val R = 6_371_000.0

    /** Metres between two points (haversine). */
    fun metres(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val r = Math.toRadians(1.0)
        val h = sin((la2 - la1) * r / 2).pow(2) + cos(la1 * r) * cos(la2 * r) * sin((lo2 - lo1) * r / 2).pow(2)
        return 2 * R * asin(sqrt(h))
    }

    /** Initial bearing from point 1 to point 2, 0..360 degrees. */
    fun bearing(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val p1 = Math.toRadians(la1); val p2 = Math.toRadians(la2); val dl = Math.toRadians(lo2 - lo1)
        val b = Math.toDegrees(atan2(sin(dl) * cos(p2), cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)))
        return (b + 360) % 360
    }

    /** Smallest absolute difference between two angles, 0..180 degrees. */
    fun diff(a: Double, b: Double): Double {
        val d = abs(a - b) % 360
        return if (d > 180) 360 - d else d
    }
}

/** Pothole Memory: a hard hit felt on two different days at the same spot is a pothole, warned 150 to 250 m ahead. */
object Potholes {
    /**
     * One felt hit. [t] is wall ms and the hit's id; [day] is the local epoch day, computed by the caller. [kind] is set
     * for a voice mark (1.1 I: `pothole`, `bump`, `rough`, `dog`), which counts as confirmed at once; "" for a felt hit.
     */
    class Hit(val t: Long, val la: Double, val lo: Double, val day: Int, val bump: Boolean = false, val kind: String = "")

    /** What the Captain says 150 to 250 m before a confirmed spot of [kind]. */
    fun line(kind: String) = when (kind) {
        "bump", BumpLearn.JOLT -> "Speed bump ahead."
        "rough" -> "Rough road ahead."
        "dog" -> "Dogs often here."
        else -> "Pothole ahead."
    }

    const val SAME_M = 15.0        // hits this close are the same pothole
    const val AHEAD_MIN_M = 150.0  // warn no nearer than this
    const val AHEAD_MAX_M = 250.0  // and no farther
    const val CONE_DEG = 30.0      // the pothole must be this close to straight ahead
    const val MIN_KMH = 25f        // slower than this, no warning
    const val RELABEL_M = 50.0     // "that's a bump" reaches back this far
    const val CAP = 400

    /**
     * [hits] plus [h]; over [CAP], the oldest plain hit that is not a confirmed pothole goes first, then the oldest plain
     * hit. Speed-bump labels are kept (one gone would let its pothole warn again), and so is [h] itself: it has to stay
     * long enough to meet its second-day partner.
     */
    // ponytail: O(n²) at the cap (400 × 400 distances per add), an index by grid cell if the cap grows.
    fun add(hits: List<Hit>, h: Hit): List<Hit> {
        val out = (hits + h).toMutableList()
        if (out.size > CAP) {
            val old = out.indices.take(out.size - 1).filter { !out[it].bump && out[it].kind.isEmpty() } // voice marks stay, like labels
            out.removeAt(old.firstOrNull { !confirmed(out, it) } ?: old.firstOrNull() ?: 0)
        }
        return out
    }

    /** True when a speed bump (a "that's a bump" label, a bump voice mark or a learned one) is within [SAME_M] of (la, lo). */
    fun bumpNear(hits: List<Hit>, la: Double, lo: Double): Boolean =
        hits.any { (it.bump || it.kind == "bump" || it.kind == BumpLearn.JOLT) && Geo.metres(la, lo, it.la, it.lo) <= SAME_M }

    /** hits[i] is a pothole: no bump label near it, and another hit within [SAME_M] was felt on a different day. */
    fun confirmed(hits: List<Hit>, i: Int): Boolean {
        val h = hits[i]
        if (h.kind.isNotEmpty()) return true // Uvin said so
        if (bumpNear(hits, h.la, h.lo)) return false
        return hits.indices.any { it != i && hits[it].day != h.day && Geo.metres(h.la, h.lo, hits[it].la, hits[it].lo) <= SAME_M }
    }

    /** The t of every hit within [m] (default [SAME_M]) of hits[i], itself included, so one pothole is said once per trip. */
    fun cluster(hits: List<Hit>, i: Int, m: Double = SAME_M): Set<Long> {
        val h = hits[i]
        return hits.filter { Geo.metres(h.la, h.lo, it.la, it.lo) <= m }.map { it.t }.toSet()
    }

    /** Index of the nearest confirmed hit 150 to 250 m ahead within [CONE_DEG] of [bearing], not in [warned]; null when slow or the bearing is unknown (< 0). */
    // [any] (1.1 I.2, on one of Uvin's roads): every known spot warns, a single felt hit too; speed-bump labels never do.
    fun ahead(hits: List<Hit>, la: Double, lo: Double, bearing: Double, kmh: Float, warned: Set<Long>, any: Boolean = false): Int? {
        if (kmh < MIN_KMH || bearing < 0) return null
        return hits.indices
            .filter { hits[it].t !in warned }
            .map { it to Geo.metres(la, lo, hits[it].la, hits[it].lo) }
            .filter { (i, d) -> d in AHEAD_MIN_M..AHEAD_MAX_M && Geo.diff(Geo.bearing(la, lo, hits[i].la, hits[i].lo), bearing) <= CONE_DEG }
            .filter { (i, _) -> if (any) hits[i].kind.isNotEmpty() || !bumpNear(hits, hits[i].la, hits[i].lo) else confirmed(hits, i) } // last: O(n)
            .minByOrNull { it.second }?.first
    }

    /** "That's a bump": the nearest hit within [RELABEL_M] behind the car (any direction when [bearing] < 0) relabelled as a bump; null when none. */
    fun relabel(hits: List<Hit>, la: Double, lo: Double, bearing: Double): List<Hit>? {
        val i = behind(hits, la, lo, bearing) ?: return null
        val h = hits[i]
        return hits.toMutableList().also { it[i] = Hit(h.t, h.la, h.lo, h.day, bump = true) }
    }

    /** The nearest hit within [RELABEL_M] (50 m) behind the car (any direction when [bearing] < 0), or null. */
    fun behind(hits: List<Hit>, la: Double, lo: Double, bearing: Double): Int? = hits.indices
        .map { it to Geo.metres(la, lo, hits[it].la, hits[it].lo) }
        .filter { (i, d) -> d <= RELABEL_M && (bearing < 0 || Geo.diff(Geo.bearing(la, lo, hits[i].la, hits[i].lo), bearing) > 90) }
        .minByOrNull { it.second }?.first

    /** "Remove that": the nearest spot within 50 m behind, with every hit of its cluster; null when there is none. */
    fun remove(hits: List<Hit>, la: Double, lo: Double, bearing: Double): List<Hit>? {
        val i = behind(hits, la, lo, bearing) ?: return null
        val gone = cluster(hits, i)
        return hits.filter { it.t !in gone }
    }
}

/** Monsoon Mode: heavy rain from Open-Meteo, and flood spots the driver marked, warned within 500 m ahead. */
object Monsoon {
    const val HEAVY_MMH = 7.6   // heavy rain, mm per hour
    const val WARN_M = 500.0    // warn of a flood spot this far ahead
    const val CONE_DEG = 30.0   // the spot must be this close to straight ahead
    const val ON_M = 30.0       // this close is on the spot: a new spot is a duplicate, and any bearing warns
    const val SPOTS_CAP = 50

    /** Open-Meteo current.precipitation is mm over the last [intervalS] seconds (900 when <= 0); this is mm per hour. */
    fun mmPerHour(mm: Double, intervalS: Int): Double = mm * 3600 / (if (intervalS <= 0) 900 else intervalS)

    fun heavy(mmh: Double): Boolean = mmh >= HEAVY_MMH

    /** Any rain at all, for the trip report's minutes of rain. */
    fun raining(mmh: Double): Boolean = mmh > 0.0

    /** A flood spot's id, for the per-trip warned set. */
    fun key(la: Double, lo: Double): String = "%.5f,%.5f".format(Locale.US, la, lo)

    /** [spots] plus (la, lo), newest [SPOTS_CAP] kept; unchanged when a spot is already within [ON_M]. */
    fun addSpot(spots: List<Pair<Double, Double>>, la: Double, lo: Double): List<Pair<Double, Double>> {
        if (spots.any { Geo.metres(la, lo, it.first, it.second) <= ON_M }) return spots
        return (spots + (la to lo)).takeLast(SPOTS_CAP)
    }

    /** Index of the nearest spot not in [warned]: within [WARN_M] and [CONE_DEG] of [bearing], or within [ON_M] at any bearing; null when none. */
    fun ahead(spots: List<Pair<Double, Double>>, la: Double, lo: Double, bearing: Double, warned: Set<String>): Int? =
        spots.indices
            .filter { key(spots[it].first, spots[it].second) !in warned }
            .map { it to Geo.metres(la, lo, spots[it].first, spots[it].second) }
            .filter { (i, d) ->
                d <= ON_M || (bearing >= 0 && d <= WARN_M && Geo.diff(Geo.bearing(la, lo, spots[i].first, spots[i].second), bearing) <= CONE_DEG)
            }
            .minByOrNull { it.second }?.first
}

/** One spoken alert per key per [gapMs]. */
class AlertGate(private val gapMs: Long = 10_000L) {
    private val last = HashMap<String, Long>()

    /** True (and the clock restarts) when [k] was never allowed or last allowed [gapMs] or more ago; a refusal leaves the clock alone. */
    fun allow(k: String, now: Long): Boolean {
        val l = last[k]
        if (l != null && now - l < gapMs) return false
        last[k] = now
        return true
    }
}

/** The speed alert limit: Uvin's own choice on the road it was set on, else the mapped limit, else a read sign on its road, else the chip. */
object SpeedLimit {
    fun of(chosen: Pair<Int, Long?>?, way: Long?, mapped: Int?, sign: Pair<Int, Long?>?, chip: Int): Int =
        chosen?.takeIf { it.second == way }?.first ?: mapped ?: sign?.takeIf { it.second == way }?.first ?: chip
}
