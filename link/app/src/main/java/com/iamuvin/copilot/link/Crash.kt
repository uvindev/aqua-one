package com.iamuvin.copilot.link

import java.util.Locale

/** The crash rule (LINK.md › 0.9 features): a 4 g hit at 15 km/h or more, a stop within 5 s, then still for 10 s. io thread. */
class Crash {
    class Fired(val g: Float, val kmh: Float)

    private enum class S { IDLE, IMPACT, STOPPED }

    private var s = S.IDLE
    private val speeds = ArrayDeque<Pair<Long, Float>>() // known fix speeds of the last BEFORE_MS
    private var impactAt = 0L
    private var stopAt = 0L
    private var kmhBefore = 0f
    private var peak = 0f

    /** One 10 Hz step: [kmh] the latest fix speed (<0 unknown), [aG] |linear accel| in g. Fired once per crash. */
    fun feed(tMs: Long, kmh: Float, aG: Float): Fired? {
        if (kmh >= 0f) speeds.addLast(tMs to kmh)
        while (speeds.isNotEmpty() && speeds.first().first <= tMs - BEFORE_MS) speeds.removeFirst()
        if (s != S.IDLE && tMs - impactAt < PEAK_MS && !aG.isNaN()) peak = maxOf(peak, aG)
        when (s) {
            S.IDLE -> {
                val before = speeds.maxOfOrNull { it.second } ?: -1f
                if (aG >= IMPACT_G && before >= MIN_KMH) { s = S.IMPACT; impactAt = tMs; kmhBefore = before; peak = aG }
            }
            S.IMPACT -> when {
                kmh in 0f..STOP_KMH && tMs - impactAt <= STOP_WITHIN_MS -> { s = S.STOPPED; stopAt = tMs }
                tMs - impactAt > STOP_WITHIN_MS -> s = S.IDLE // a pothole slam: no stop
            }
            S.STOPPED -> when {
                kmh > STOP_KMH -> s = S.IDLE // drove off
                tMs - stopAt >= STILL_MS -> { s = S.IDLE; return Fired(peak, kmhBefore) }
            }
        }
        return null
    }

    companion object {
        // Calibration knobs (LINK.md). A real crash recording, if one ever exists, beats these guesses.
        const val IMPACT_G = 4f
        const val MIN_KMH = 15f
        const val STOP_KMH = 3f
        const val STOP_WITHIN_MS = 5000L
        const val STILL_MS = 10_000L
        const val BEFORE_MS = 3000L
        const val PEAK_MS = 1000L
    }
}

/** The black box: the newest [cap] samples (60 s at 10 Hz), written out as CSV oldest first. */
class Ring(private val cap: Int = 600) {
    private val ts = LongArray(cap)
    private val kmh = FloatArray(cap)
    private val lat = DoubleArray(cap)
    private val lon = DoubleArray(cap)
    private val g = FloatArray(cap)
    private var next = 0 // where the next sample goes
    private var n = 0

    fun add(ts: Long, kmh: Float, lat: Double, lon: Double, aG: Float) {
        this.ts[next] = ts; this.kmh[next] = kmh; this.lat[next] = lat; this.lon[next] = lon; g[next] = aG
        next = (next + 1) % cap
        if (n < cap) n++
    }

    fun size(): Int = n

    /** "ts,kmh,lat,lon,g" then one row per sample, oldest first, each line ending in \n. NaN lat/lon are empty fields. */
    fun csv(): String {
        val sb = StringBuilder("ts,kmh,lat,lon,g\n")
        for (k in 0 until n) {
            val i = (next - n + k + cap) % cap
            sb.append(ts[i]).append(',').append("%.1f".format(Locale.US, kmh[i])).append(',')
                .append(deg(lat[i])).append(',').append(deg(lon[i])).append(',')
                .append("%.2f".format(Locale.US, g[i])).append('\n')
        }
        return sb.toString()
    }

    private fun deg(d: Double) = if (d.isNaN()) "" else "%.5f".format(Locale.US, d)
}
