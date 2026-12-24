package com.iamuvin.copilot

import com.iamuvin.copilot.SmartDest.TripEnd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** 1.1.7 self-learning: A bumps, B usual speed, C the start-up guess, D Right/Wrong. */
class LearnTest {
    private val la = 6.9
    private val lo = 79.85
    private fun north(m: Double) = la + Math.toDegrees(m / 6_371_000.0)
    private val dayMs = 86_400_000L

    @Test fun bumpMarkIsNeverAPothole() {
        // A "bump here" voice mark: hard hits there on two days no longer confirm a pothole.
        val hits = listOf(Potholes.Hit(1, la, lo, 1, kind = "bump"), Potholes.Hit(2, north(3.0), lo, 1), Potholes.Hit(3, north(4.0), lo, 2))
        assertFalse(Potholes.confirmed(hits, 1))
        assertEquals("Speed bump ahead.", Potholes.line(BumpLearn.JOLT))
    }

    @Test fun bumpsLearnFromMarks() {
        val mark = listOf(Potholes.Hit(1, la, lo, 1, kind = "bump"))
        fun j(t: Long, m: Double, kmh: Double, g: Double) = BumpLearn.Jolt(t, north(m), lo, kmh, g)
        val atMark = (0 until 5).map { j(it * dayMs, 2.0, 20.0, 0.30 + it * 0.02) }
        assertNull(BumpLearn.cut(atMark.take(4), mark)) // under 5 samples: nothing learned
        val cut = BumpLearn.cut(atMark, mark)!!
        assertEquals(0.32, cut.gLo, 1e-9)
        assertEquals(25.0, cut.kmhMax, 1e-9) // all at 20 km/h, + 5
        val day = { t: Long -> (t / dayMs).toInt() }
        val newBump = listOf(j(10 * dayMs, 500.0, 18.0, 0.35), j(11 * dayMs, 505.0, 22.0, 0.36))
        val pothole = listOf(j(10 * dayMs, 900.0, 60.0, 0.35), j(11 * dayMs, 902.0, 60.0, 0.36)) // too fast for a bump
        val oneDay = listOf(j(10 * dayMs, 1300.0, 18.0, 0.35), j(10 * dayMs + 1, 1301.0, 18.0, 0.35))
        val found = BumpLearn.found(atMark + newBump + pothole + oneDay, cut, mark, day)
        assertEquals(1, found.size) // the mark's own spot is known already
        assertEquals(north(500.0), found[0].la, 1e-9)
        // A spot Uvin removed stays clear by 30 m, past GPS scatter.
        val scattered = listOf(j(10 * dayMs, 520.0, 20.0, 0.35), j(11 * dayMs, 524.0, 20.0, 0.35))
        assertEquals(1, BumpLearn.found(scattered, cut, mark, day).size)
        assertTrue(BumpLearn.found(scattered, cut, mark, day, listOf(north(500.0) to lo)).isEmpty())
        assertEquals(0.30, BumpLearn.parse("5,jolt,6.900000,79.850000,20,0.30")!!.g, 1e-9)
        assertNull(BumpLearn.parse("5,jolt,6.9"))
    }

    @Test fun usualSpeedAhead() {
        val m = HashMap<String, Usual.Cell>()
        val bend = MyRoads.cell(north(200.0), lo)
        repeat(4) { Usual.add(m, Usual.key(bend, 0.0), 30.0, it) }
        Usual.add(m, Usual.key(bend, 0.0), 10.0, 5) // a queue: not a pass
        assertEquals(4, m.getValue(Usual.key(bend, 0.0)).n)
        assertEquals(30, Usual.slowAhead(m, la, lo, 0.0, 70.0, 25.0))
        assertNull(Usual.slowAhead(m, la, lo, 0.0, 50.0, 25.0))  // already near it
        assertNull(Usual.slowAhead(m, la, lo, 180.0, 70.0, 25.0)) // the other way
        val here = Usual.key(MyRoads.cell(la, lo), 0.0)
        repeat(4) { Usual.add(m, here, 50.0, it) }
        assertTrue(Usual.faster(m, here, 70.0, 1.25))
        assertFalse(Usual.faster(m, here, 60.0, 1.25))
        // One slow first trip, then three at 60: the road isn't "slow" at 70.
        val q = HashMap<String, Usual.Cell>()
        Usual.add(q, Usual.key(bend, 0.0), 16.0, 0); repeat(3) { Usual.add(q, Usual.key(bend, 0.0), 60.0, it + 1) }
        assertNull(Usual.slowAhead(q, la, lo, 0.0, 70.0, 25.0))
        // A cross street (90° off) never counts.
        val x = HashMap<String, Usual.Cell>()
        repeat(4) { Usual.add(x, Usual.key(bend, 80.0), 20.0, it) }
        assertNull(Usual.slowAhead(x, la, lo, 0.0, 70.0, 25.0))
        Usual.prune(m, 4 + Usual.KEEP_DAYS)
        assertTrue(m.isEmpty())
    }

    @Test fun startGuessNeedsRealTrips() {
        val zone = ZoneId.of("Asia/Colombo")
        val now = ZonedDateTime.of(2026, 12, 21, 8, 0, 0, 0, zone) // a Monday
        val office = la to lo
        val places = mapOf("office" to office, "home" to (north(5000.0) to lo))
        fun weeksAgo(w: Long) = TripEnd(now.minusWeeks(w).plusMinutes(30).toInstant().toEpochMilli(), la, lo)
        val t = now.toInstant().toEpochMilli()
        assertNull(SmartDest.guess(listOf(weeksAgo(1), weeksAgo(2)), places, t, zone))
        assertEquals("office", SmartDest.guess(listOf(weeksAgo(1), weeksAgo(2), weeksAgo(3)), places, t, zone))
        assertNull(SmartDest.guess(emptyList(), places, t, zone)) // no history: no made-up "Office?"
    }

    @Test fun wrongMarksTune() {
        val l = mutableListOf<Warns.Warn>()
        repeat(10) { Warns.add(l, Warns.Warn(it.toLong(), "slow", 0, if (it < 4) Warns.WRONG else Warns.RIGHT)) }
        assertFalse(Warns.raised(l, "slow"))
        l[4].mark = Warns.WRONG
        assertTrue(Warns.raised(l, "slow"))
        assertFalse(Warns.raised(l, "fast"))
        Warns.add(l, Warns.Warn(20, "pothole", 7, Warns.WRONG))
        assertFalse(Warns.drop(l, setOf(7L, 8L)))
        Warns.add(l, Warns.Warn(21, "pothole", 8, Warns.WRONG)) // the next pass named another hit of the same spot
        assertTrue(Warns.drop(l, setOf(7L, 8L)))
        assertEquals(22L, Warns.nextId(l, 21)) // same millisecond: a new id
        repeat(Warns.CAP) { Warns.add(l, Warns.Warn(100L + it, "slow", 0)) }
        assertEquals(Warns.CAP, l.size)
        assertNotNull(l.firstOrNull { it.t == 100L })
    }
}
