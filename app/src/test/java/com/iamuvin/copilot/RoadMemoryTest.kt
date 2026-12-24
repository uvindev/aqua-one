package com.iamuvin.copilot

import com.iamuvin.copilot.Potholes.Hit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pothole Memory, Monsoon Mode and the alert gate: which road memory gets spoken, and when. */
class RoadMemoryTest {
    private val la = 6.9      // the car, Colombo, heading north (bearing 0) unless a test says otherwise
    private val lo = 79.85

    /** The latitude [m] metres due north of the car (south when negative); same longitude, so the bearing is exactly 0 or 180. */
    private fun north(m: Double) = la + Math.toDegrees(m / 6_371_000.0)

    /** A confirmed pothole: two hits at one point on different days. */
    private fun pot(m: Double, t: Long = 1) = listOf(Hit(t, north(m), lo, 1), Hit(t + 1, north(m), lo, 2))

    private fun ahead(hits: List<Hit>, bearing: Double = 0.0, kmh: Float = 40f, warned: Set<Long> = emptySet()) =
        Potholes.ahead(hits, la, lo, bearing, kmh, warned)

    @Test fun potholeConfirmNeedsTwoDays() {
        assertFalse(Potholes.confirmed(listOf(Hit(1, la, lo, 10), Hit(2, la, lo, 10)), 0))             // same day twice: not yet
        assertTrue(Potholes.confirmed(listOf(Hit(1, la, lo, 10), Hit(2, north(14.0), lo, 11)), 0))     // 14 m apart, 2 days
        assertFalse(Potholes.confirmed(listOf(Hit(1, la, lo, 10), Hit(2, north(16.0), lo, 11)), 0))    // 16 m: a different spot
        assertFalse(Potholes.confirmed(listOf(Hit(1, la, lo, 10)), 0))
    }

    @Test fun potholeAheadWindow() {
        assertEquals(149.0, Geo.metres(la, lo, north(149.0), lo), 1e-6)
        assertNull(ahead(pot(149.0)))
        assertEquals(0, ahead(pot(150.001)))   // 1 mm inside: the haversine round trip lands a hair under 150
        assertEquals(0, ahead(pot(249.999)))   // and a hair over 250
        assertNull(ahead(pot(251.0)))
        assertNull(ahead(pot(-200.0)))         // behind
        assertEquals(2, ahead(pot(240.0, 1) + pot(160.0, 3)))  // the nearest one
    }

    @Test fun potholeCone() {
        assertEquals(0, ahead(pot(200.0), bearing = 29.0))
        assertNull(ahead(pot(200.0), bearing = 31.0))
        assertEquals(0, ahead(pot(200.0), bearing = 331.0))   // 29° the other way, across north
        assertNull(ahead(pot(200.0), bearing = 329.0))
        assertNull(ahead(pot(200.0), bearing = -1.0))         // bearing unknown
    }

    @Test fun potholeSpeedFloor() {
        assertNull(ahead(pot(200.0), kmh = 24.9f))
        assertEquals(0, ahead(pot(200.0), kmh = 25f))
    }

    @Test fun potholeWarnedAndCluster() {
        val hits = pot(200.0, 1) + Hit(9, north(210.0), lo, 3) + Hit(10, north(300.0), lo, 3)
        assertEquals(setOf(1L, 2L, 9L), Potholes.cluster(hits, 0))   // 10 m away is the same pothole, 100 m is not
        assertNull(ahead(hits, warned = Potholes.cluster(hits, 0)))   // said once per trip
        assertEquals(1, ahead(hits, warned = setOf(1L)))              // only hit 1 skipped: its partner still warns
    }

    @Test fun relabelNearestBehind() {
        // Car at the origin heading north: a pothole 30 m behind, a lone hit 48 m behind (18 m from the pothole), and a nearer hit 20 m ahead.
        val hits = pot(-30.0, 1) + Hit(5, north(-48.0), lo, 1) + Hit(6, north(20.0), lo, 1)
        val out = Potholes.relabel(hits, la, lo, 0.0)!!
        assertEquals(listOf(true, false, false, false), out.map { it.bump })   // the nearest behind, not the one ahead
        assertEquals(listOf(1L, 2L, 5L, 6L), out.map { it.t })
        assertTrue(Potholes.bumpNear(out, north(-30.0), lo))

        // From 200 m south of the pothole, heading north: it warned before, never again after.
        val fromLa = north(-230.0)
        assertEquals(0, Potholes.ahead(hits, fromLa, lo, 0.0, 40f, emptySet()))
        assertFalse(Potholes.confirmed(out, 0))
        assertFalse(Potholes.confirmed(out, 1))
        assertNull(Potholes.ahead(out, fromLa, lo, 0.0, 40f, emptySet()))
        assertNull(Potholes.ahead(Potholes.add(out, Hit(7, north(-30.0), lo, 9)), fromLa, lo, 0.0, 40f, emptySet()))  // a new day's hit there too

        assertNull(Potholes.relabel(listOf(Hit(6, north(20.0), lo, 1)), la, lo, 0.0))   // only one ahead: nothing
        assertNull(Potholes.relabel(listOf(Hit(6, north(-51.0), lo, 1)), la, lo, 0.0))  // behind but past 50 m
        assertNotNull(Potholes.relabel(listOf(Hit(6, north(20.0), lo, 1)), la, lo, -1.0)) // bearing unknown: any direction
    }

    @Test fun addCapDropsOldestUnconfirmed() {
        var hits = pot(0.0, 0)   // t 0 and 1, confirmed
        for (k in 2 until Potholes.CAP) hits = hits + Hit(k.toLong(), la + k * 0.001, lo, 1)   // ~111 m apart, one day: unconfirmed
        assertEquals(Potholes.CAP, hits.size)
        val out = Potholes.add(hits, Hit(1000, la - 1.0, lo, 1))
        assertEquals(Potholes.CAP, out.size)
        assertEquals(listOf(0L, 1L, 3L), out.take(3).map { it.t })   // t 2 went, the pothole stayed
        assertEquals(1000L, out.last().t)

        val all = (0 until Potholes.CAP).map { Hit(it.toLong(), la, lo, it % 2) }   // every hit confirmed: the oldest goes
        assertEquals(listOf(1L, 2L), Potholes.add(all, Hit(1000, la, lo, 0)).take(2).map { it.t })
    }

    @Test fun rainRate() {
        assertEquals(7.6, Monsoon.mmPerHour(1.9, 900), 1e-9)
        assertTrue(Monsoon.heavy(Monsoon.mmPerHour(1.9, 900)))
        assertFalse(Monsoon.heavy(7.59))
        assertEquals(7.6, Monsoon.mmPerHour(1.9, 0), 1e-9)   // interval unknown: 900 s
        assertTrue(Monsoon.raining(0.1))
        assertFalse(Monsoon.raining(0.0))
        assertEquals("6.90000,79.85000", Monsoon.key(la, lo))
    }

    @Test fun floodAhead() {
        val k = { m: Double -> Monsoon.key(north(m), lo) }
        fun at(m: Double, bearing: Double = 0.0, warned: Set<String> = emptySet()) = Monsoon.ahead(listOf(north(m) to lo), la, lo, bearing, warned)
        assertEquals(0, at(499.0))
        assertNull(at(501.0))
        assertNull(at(-300.0))                    // behind
        assertNull(at(300.0, bearing = 31.0))     // off the cone
        assertEquals(0, at(20.0, bearing = 180.0))  // on the spot: any bearing
        assertEquals(0, at(20.0, bearing = -1.0))   // even unknown
        assertNull(at(300.0, bearing = -1.0))
        assertNull(at(499.0, warned = setOf(k(499.0))))
        assertEquals(1, Monsoon.ahead(listOf(north(450.0) to lo, north(200.0) to lo), la, lo, 0.0, emptySet()))   // the nearest
    }

    @Test fun floodSpots() {
        val one = Monsoon.addSpot(emptyList(), la, lo)
        assertSame(one, Monsoon.addSpot(one, north(20.0), lo))   // within 30 m: the same spot
        assertEquals(2, Monsoon.addSpot(one, north(40.0), lo).size)
        var spots = emptyList<Pair<Double, Double>>()
        for (k in 0..Monsoon.SPOTS_CAP) spots = Monsoon.addSpot(spots, la + k * 0.01, lo)
        assertEquals(Monsoon.SPOTS_CAP, spots.size)
        assertEquals(la + 0.01, spots.first().first, 1e-12)   // the oldest went
    }

    @Test fun alertGate() {
        val g = AlertGate()
        assertTrue(g.allow("pothole", 0))
        assertFalse(g.allow("pothole", 9_999))
        assertTrue(g.allow("flood", 9_999))      // another key has its own clock
        assertTrue(g.allow("pothole", 10_000))
        assertFalse(g.allow("pothole", 15_000))  // refused: the clock stays at 10 000
        assertTrue(g.allow("pothole", 20_000))
    }

    // Review 2026-12-21: at the cap a speed-bump label must survive (else its pothole warns again), and so must the new hit.
    @Test fun addCapKeepsBumpLabelsAndTheNewHit() {
        val labelled = Potholes.relabel(pot(0.0, 0), north(10.0), lo, 0.0)!!   // one of t 0, 1 is now a speed bump
        var hits = labelled
        for (k in 2 until Potholes.CAP) hits = hits + Hit(k.toLong(), la + k * 0.001, lo, 1)
        val out = Potholes.add(hits, Hit(1000, la - 1.0, lo, 1))
        assertTrue(out.any { it.bump })                                  // the label stayed
        assertEquals(1000L, out.last().t)
        val all = (0 until Potholes.CAP).map { Hit(it.toLong(), la, lo, it % 2) }   // every stored hit confirmed
        assertEquals(1000L, Potholes.add(all, Hit(1000, la - 1.0, lo, 0)).last().t) // the new one stays to meet its partner
    }

    /** 1.1 I.1: a voice mark is confirmed at once, warned with its own line, kept at the cap, and "remove that" deletes the one behind. */
    @Test fun voiceMarkSaveConfirmRemove() {
        val dog = Hit(5, north(200.0), lo, 10, kind = "dog")
        assertTrue(Potholes.confirmed(listOf(dog), 0))                               // one mark, one day: confirmed
        assertEquals(0, Potholes.ahead(listOf(dog), la, lo, 0.0, 40f, emptySet()))
        assertEquals("Dogs often here.", Potholes.line(dog.kind))
        assertEquals("Pothole ahead.", Potholes.line(""))
        val full = (1..Potholes.CAP).map { Hit(100L + it, north(1000.0 + it * 20), lo, it) }
        assertTrue(Potholes.add(listOf(dog) + full, Hit(9999, la, lo, 1)).any { it.t == 5L }) // the mark survives eviction
        val behind = Hit(6, north(-30.0), lo, 10, kind = "pothole")
        assertEquals(listOf(dog.t), Potholes.remove(listOf(dog, behind), la, lo, 0.0)!!.map { it.t }) // 30 m behind goes, 200 m ahead stays
        assertEquals(null, Potholes.remove(listOf(dog), la, lo, 0.0))              // nothing behind
        assertEquals("pothole_here", Intents.match("Captain, pothole here", emptySet())!!.id)
        assertEquals("bump_here", Intents.match("bump here", emptySet())!!.id)
        assertEquals("bump", Intents.match("that's a bump", emptySet())!!.id)
        assertEquals("remove_spot", Intents.match("captain remove that", emptySet())!!.id)
    }

    /** A limit set from the Pixel (or a chip) wins on its road over the mapped 60, and the mapped limit returns on the next road. */
    @Test fun chosenLimitWinsOnItsRoad() {
        assertEquals(60, SpeedLimit.of(null, 7L, 60, null, 70))            // mapped beats the chip
        assertEquals(70, SpeedLimit.of(70 to 7L, 7L, 60, null, 70))        // Uvin raised it on this road
        assertEquals(50, SpeedLimit.of(70 to 7L, 8L, 50, null, 70))        // a new road: its mapped limit again
        assertEquals(40, SpeedLimit.of(null, 8L, null, 40 to 8L, 70))      // a sign on its road
        assertEquals(120, SpeedLimit.of(120 to null, null, null, null, 120)) // no OSM road at all
    }
}
