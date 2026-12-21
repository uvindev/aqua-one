package com.iamuvin.copilot.link

import kotlin.math.abs
import kotlin.math.roundToInt

/** Smooth Landing (LINK.md › 0.9 features): scores each stop by the peak forward jerk in the 3 s before it. io thread. */
class Landing {
    private var b = Long.MIN_VALUE   // the open 100 ms bucket, MIN_VALUE before the first sample
    private var sum = 0.0
    private var n = 0
    private var prevB = Long.MIN_VALUE
    private var prevMean = 0.0
    private val jerks = ArrayDeque<Pair<Long, Double>>() // (bucket end ms, |jerk| m/s³), the last WINDOW_MS
    private var armed = false

    /** One forward acceleration sample in m/s², ~50 Hz. A bucket closes when a sample lands in a later one. */
    fun accel(tMs: Long, aFwd: Float) {
        if (!aFwd.isFinite()) return // a NaN would poison the mean and make score() throw
        val bk = tMs / STEP_MS
        if (bk < b) return // out of order
        if (bk > b && b != Long.MIN_VALUE) {
            val mean = sum / n
            if (prevB != Long.MIN_VALUE) jerks.addLast((b + 1) * STEP_MS to abs((mean - prevMean) / ((b - prevB) * STEP_MS / 1000.0)))
            prevB = b; prevMean = mean
            sum = 0.0; n = 0
            while (jerks.isNotEmpty() && jerks.first().first <= tMs - WINDOW_MS) jerks.removeFirst()
        }
        b = bk; sum += aFwd; n++
    }

    /** A fix speed: the score of a stop from ARM_KMH to under STOP_KMH, once per arming, else null. */
    fun speed(tMs: Long, kmh: Float): Int? {
        if (kmh >= ARM_KMH) armed = true
        if (!armed || kmh >= STOP_KMH) return null
        armed = false
        return score(jerks.filter { it.first > tMs - WINDOW_MS && it.first <= tMs }.maxOfOrNull { it.second } ?: 0.0)
    }

    companion object {
        const val JERK_K = 8.0 // the knob: score points lost per m/s³ of peak jerk; tune on a smooth road
        const val ARM_KMH = 15f
        const val STOP_KMH = 2f
        const val WINDOW_MS = 3000L
        const val STEP_MS = 100L

        /** 100 − JERK_K × [peakJerk], rounded and clamped to 0..100. */
        fun score(peakJerk: Double): Int = (100 - JERK_K * peakJerk).roundToInt().coerceIn(0, 100)
    }
}
