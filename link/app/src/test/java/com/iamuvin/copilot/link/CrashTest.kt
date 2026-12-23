package com.iamuvin.copilot.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** LINK.md › 0.9 features: the crash rule and the black box ring. */
class CrashTest {
    // 10 Hz over [from, to); returns what fired.
    private fun Crash.run(from: Long, to: Long, kmh: (Long) -> Float, g: (Long) -> Float = { 0.1f }): List<Crash.Fired> {
        val out = ArrayList<Crash.Fired>()
        var t = from
        while (t < to) { feed(t, kmh(t), g(t))?.let { out += it }; t += 100 }
        return out
    }

    // Cruise at 46 km/h, a hit at 10 s, stopped from 10.2 s.
    private fun crashKmh(t: Long) = when { t <= 10_000 -> 46f; t == 10_100L -> 20f; else -> 1f }

    @Test fun crashFiresOnce() {
        val f = Crash().run(0, 60_000, ::crashKmh, { if (it == 10_000L) 5.2f else 0.2f })
        assertEquals(1, f.size)
        assertEquals(5.2f, f[0].g, 1e-6f)
        assertEquals(46f, f[0].kmh, 1e-6f)
    }

    @Test fun firesTenSecondsAfterTheStop() {
        val c = Crash()
        assertTrue(c.run(0, 20_200, ::crashKmh, { if (it == 10_000L) 5f else 0.2f }).isEmpty())
        assertEquals(1, c.run(20_200, 20_300, ::crashKmh).size)
    }

    @Test fun potholeSlamResets() {
        val c = Crash()
        // 4.5 g at 50 km/h, never stopping.
        assertTrue(c.run(0, 20_000, { 50f }, { if (it == 10_000L) 4.5f else 0.2f }).isEmpty())
        // The rule reset, so a real crash later still fires.
        val f = c.run(20_000, 50_000, { if (it <= 30_000) 50f else 0f }, { if (it == 30_000L) 6f else 0.2f })
        assertEquals(1, f.size)
        assertEquals(50f, f[0].kmh, 1e-6f)
    }

    @Test fun drivingOffCancels() {
        val kmh = { t: Long -> when { t <= 10_000 -> 46f; t < 15_000 -> 2f; else -> 10f } }
        assertTrue(Crash().run(0, 60_000, kmh, { if (it == 10_000L) 5f else 0.2f }).isEmpty())
    }

    @Test fun slowImpactIgnored() {
        val kmh = { t: Long -> if (t <= 10_000) 14f else 0f }
        assertTrue(Crash().run(0, 60_000, kmh, { if (it == 10_000L) 6f else 0.2f }).isEmpty())
    }

    @Test fun under4gIgnored() {
        assertTrue(Crash().run(0, 60_000, ::crashKmh, { if (it == 10_000L) 3.9f else 0.2f }).isEmpty())
    }

    @Test fun unknownSpeedNeitherStopsNorBreaksStillness() {
        // Stopped at 10.2 s, then no fix from 12 s to 18 s: still counts as still.
        val still = { t: Long -> if (t in 12_000..18_000) -1f else crashKmh(t) }
        assertEquals(1, Crash().run(0, 60_000, still, { if (it == 10_000L) 5f else 0.2f }).size)
        // No known stop within 5 s of the hit: unknown speed is not a stop, so it resets.
        val blind = { t: Long -> when { t <= 10_000 -> 46f; t <= 15_500 -> -1f; else -> 0f } }
        assertTrue(Crash().run(0, 60_000, blind, { if (it == 10_000L) 5f else 0.2f }).isEmpty())
    }

    @Test fun peakWithinOneSecond() {
        val g = { t: Long -> when (t) { 10_000L -> 4.5f; 10_900L -> 6f; 11_500L -> 8f; else -> 0.2f } }
        val f = Crash().run(0, 60_000, ::crashKmh, g)
        assertEquals(1, f.size)
        assertEquals(6f, f[0].g, 1e-6f)
    }

    @Test fun speedBeforeIsTheHighestInThreeSeconds() {
        val kmh = { t: Long -> when { t < 6_000 -> 80f; t < 8_000 -> 60f; t <= 10_000 -> 30f; else -> 0f } }
        val f = Crash().run(0, 60_000, kmh, { if (it == 10_000L) 5f else 0.2f })
        assertEquals(60f, f.single().kmh, 1e-6f) // 80 km/h was over 3 s before the hit
    }

    @Test fun ringKeepsTheNewest() {
        val r = Ring()
        for (i in 0 until 700) r.add(i.toLong(), 1f, 0.0, 0.0, 0f)
        assertEquals(600, r.size())
        val lines = r.csv().trimEnd('\n').split('\n')
        assertEquals(601, lines.size)
        assertEquals("ts,kmh,lat,lon,g", lines[0])
        assertEquals((100 until 700).toList(), lines.drop(1).map { it.substringBefore(',').toInt() })
    }

    @Test fun ringCsv() {
        val r = Ring(2)
        assertEquals("ts,kmh,lat,lon,g\n", r.csv())
        r.add(1000, 46.04f, 6.9012, 79.8604, 5.2f)
        r.add(1100, -1f, Double.NaN, Double.NaN, 0.123f)
        assertEquals("ts,kmh,lat,lon,g\n1000,46.0,6.90120,79.86040,5.20\n1100,-1.0,,,0.12\n", r.csv())
    }

    // Review 2026-12-21: the exact edges of the rule, and NaN never reaching the peak.
    @Test fun ruleEdges() {
        fun fires(hitG: Float, before: Float, stopKmh: Float, stopAt: Long): Boolean =
            Crash().run(0, 40_000, { t -> when { t < 10_000 -> before; t < stopAt -> 20f; else -> stopKmh } },
                { if (it == 10_000L) hitG else 0.1f }).size == 1
        assertTrue(fires(4.0f, 46f, 1f, 10_200))     // exactly 4 g
        assertTrue(fires(5f, 15f, 1f, 10_200))       // exactly 15 km/h before
        assertTrue(fires(5f, 46f, 3f, 10_200))       // 3.0 km/h is stopped and still
        assertTrue(!fires(5f, 46f, 3.1f, 10_200))    // 3.1 is moving
        assertTrue(fires(5f, 46f, 1f, 15_000))       // a stop at exactly impact + 5 s counts
        assertTrue(!fires(5f, 46f, 1f, 15_100))      // later: a pothole slam
    }

    @Test fun nanNeverBecomesThePeak() {
        val f = Crash().run(0, 40_000, ::crashKmh, { when (it) { 10_000L -> 5f; 10_100L -> Float.NaN; else -> 0.1f } })
        assertEquals(5f, f.single().g, 1e-6f)
    }

    // Uvin's decision 2 (2026-12-23): crash_cancel carries the countdown's id.
    private val id = 1_766_470_000_000L // a countdown's start, wall ms
    private val now = 5_000_000L

    @Test fun cancelForTheRunningCountdownStopsIt() {
        assertEquals(CrashCancel.STOP, CrashCancel.what(id, id, 0L, 0L, now))
        assertEquals(CrashCancel.IGNORE, CrashCancel.what(id - 1, id, 0L, 0L, now)) // an older countdown's cancel: acked, ignored
        assertEquals(CrashCancel.IGNORE, CrashCancel.what(id, 0L, 0L, 0L, now)) // nothing running, nothing sent
    }

    @Test fun cancelAfterTheMessageIsAFalseAlarmOnceWithinTenMinutes() {
        val sentAt = now - 60_000
        assertEquals(CrashCancel.FALSE_ALARM, CrashCancel.what(id, 0L, id, sentAt, now))
        assertEquals(CrashCancel.IGNORE, CrashCancel.what(id, 0L, id, now - CrashCancel.WINDOW_MS, now)) // 10 min on: over
        assertEquals(CrashCancel.IGNORE, CrashCancel.what(id, 0L, 0L, 0L, now)) // followed up already: the second cancel posts nothing
        assertEquals(CrashCancel.IGNORE, CrashCancel.what(id + 5, 0L, id, sentAt, now)) // another crash's id
        // A newer countdown runs: an old message's cancel follows that message up, never stops the new countdown.
        assertEquals(CrashCancel.FALSE_ALARM, CrashCancel.what(id, id + 90_000, id, sentAt, now))
        assertEquals(CrashCancel.STOP, CrashCancel.what(id + 90_000, id + 90_000, id, sentAt, now))
        assertEquals("False alarm, I'm OK", CrashCancel.TEXT)
    }

    @Test fun cancelWithoutIdWorksAsBefore() {
        assertEquals(CrashCancel.STOP, CrashCancel.what(null, id, 0L, 0L, now)) // an older car: the running countdown
        assertEquals(CrashCancel.STOP, CrashCancel.what(null, id, id - 1, now - 1000, now))
        assertEquals(CrashCancel.FALSE_ALARM, CrashCancel.what(null, 0L, id, now - 1000, now))
        assertEquals(CrashCancel.IGNORE, CrashCancel.what(null, 0L, id, now - CrashCancel.WINDOW_MS - 1, now))
        assertEquals(CrashCancel.IGNORE, CrashCancel.what(null, 0L, 0L, 0L, now))
    }
}
