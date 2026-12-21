package com.iamuvin.copilot.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** LINK.md › 0.9 features: Smooth Landing's score, jerk buckets, arming and window, and the Imu forward axis. */
class LandingTest {
    // Samples at 50 Hz over [from, to).
    private fun Landing.feed(from: Long, to: Long, a: (Long) -> Float) {
        var t = from
        while (t < to) { accel(t, a(t)); t += 20 }
    }

    @Test fun scoreFormula() {
        assertEquals(100, Landing.score(0.0))
        assertEquals(88, Landing.score(1.5))
        assertEquals(0, Landing.score(12.5))
        assertEquals(0, Landing.score(50.0))     // never negative
        assertEquals(100, Landing.score(-1.0))   // never over 100
    }

    @Test fun smoothStop() {
        val l = Landing()
        assertNull(l.speed(0, 40f))
        l.feed(0, 2000) { 0f }
        l.feed(2000, 5000) { -1.5f * (it - 2000) / 1000f } // easing on at 1.5 m/s³
        assertEquals(88, l.speed(5000, 1f))
    }

    @Test fun harshStop() {
        val l = Landing()
        assertNull(l.speed(0, 40f))
        l.feed(0, 4000) { -1f }
        l.feed(4000, 5000) { 0f } // the brake let go at once: 10 m/s³
        assertEquals(20, l.speed(5000, 1f))
    }

    @Test fun armsAndStopsOnce() {
        val l = Landing()
        assertNull(l.speed(0, 20f))
        assertNull(l.speed(100, 10f))
        assertNull(l.speed(200, 2f))             // 2 is not under 2
        assertEquals(100, l.speed(300, 1.9f))     // no jerk data: a perfect landing
        assertNull(l.speed(400, 1f))
        assertNull(l.speed(500, 0f))
        assertNull(l.speed(600, 16f))
        assertEquals(100, l.speed(700, 1f))
    }

    @Test fun notArmedBelow15() {
        val l = Landing()
        assertNull(l.speed(0, 14.9f))
        assertNull(l.speed(100, 1f))
    }

    @Test fun skippedBucketsUseTheRealGap() {
        val l = Landing()
        l.speed(0, 30f)
        l.accel(0, 0f); l.accel(50, 0f) // bucket 0, mean 0
        l.accel(500, 1f)                // bucket 5, mean 1
        l.accel(600, 1f)                // closes bucket 5: 1 m/s² over 0.5 s = 2 m/s³, not 10
        assertEquals(84, l.speed(700, 1f))
    }

    @Test fun windowIsThreeSeconds() {
        fun stopAt(t: Long): Int? {
            val l = Landing()
            l.speed(0, 30f)
            l.feed(0, 100) { 0f }
            l.feed(100, t) { -1f } // 10 m/s³ stamped at 200 ms, steady after
            return l.speed(t, 1f)
        }
        assertEquals(20, stopAt(3100))
        assertEquals(100, stopAt(3300))
    }

    // Phone upright in the vent, screen to the driver: gravity reads +y, forward is -z.
    @Test fun imuForward() {
        val upright = floatArrayOf(0f, 9.81f, 0f)
        assertEquals(-4f, Imu.forward(floatArrayOf(0f, 0f, 4f), upright)!!, 1e-4f)
        assertEquals(3f, Imu.forward(floatArrayOf(1f, 2f, -3f), upright)!!, 1e-4f)
        assertNull(Imu.forward(floatArrayOf(0f, 0f, 4f), floatArrayOf(0f, 0f, 9.81f))) // flat
        assertNull(Imu.forward(floatArrayOf(0f, 0f, 4f), floatArrayOf(0f, 0f, 0f)))    // no gravity yet
    }

    // Review 2026-12-21: the edges, a NaN sample, and a tilted phone.
    @Test fun edgesAndNan() {
        val l = Landing()
        l.speed(0, 15f)                                   // exactly 15 arms
        l.accel(0, 0f); l.accel(100, Float.NaN); l.accel(150, 0f); l.accel(200, 0f)
        assertEquals(100, l.speed(300, 1f))               // NaN ignored, no throw
        fun stopAt(t: Long): Int? {
            val w = Landing(); w.speed(0, 30f)
            w.accel(0, 0f); w.accel(100, -1f); w.accel(200, -1f)   // 10 m/s³ stamped at 200 ms
            return w.speed(t, 1f)
        }
        assertEquals(20, stopAt(3199))
        assertEquals(100, stopAt(3200))                   // the window's lower bound is open
    }

    @Test fun imuForwardTilted() {
        val r = Math.sqrt(0.5).toFloat()
        val grav = floatArrayOf(0f, 9.81f * r, 9.81f * r)  // leaning back 45°: up = (0, .707, .707), forward = (0, .707, -.707)
        assertEquals(r * 2f, Imu.forward(floatArrayOf(0f, 1f, -1f), grav)!!, 1e-4f)
        assertEquals(null, Imu.forward(floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0.5f, 9.8f)))  // near flat: unknown
    }
}
