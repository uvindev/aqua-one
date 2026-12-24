package com.iamuvin.copilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.1 I.2: cells counted across days, 3 days in 30 make a road Uvin's, the same cells whatever the fix spacing. */
class MyRoadsTest {
    private val la = 6.9
    private val lo = 79.85
    private fun north(m: Double) = la + Math.toDegrees(m / 6_371_000.0)

    @Test fun cellsAcrossDays() {
        val km = MyRoads.cellsAlong(la, lo, north(1000.0), lo)
        val fine = (0 until 50).flatMap { MyRoads.cellsAlong(north(it * 20.0), lo, north((it + 1) * 20.0), lo) }.toSet()
        assertEquals(fine, km)                      // one 1 km step or fifty 20 m steps: the same cells
        assertTrue(km.size in 20..22)

        val idx = mutableMapOf<String, MutableSet<Int>>()
        val c = MyRoads.cell(la, lo)
        MyRoads.add(idx, km, 100); MyRoads.add(idx, km, 100) // the same day twice counts once
        MyRoads.add(idx, km, 101)
        assertFalse(MyRoads.mine(idx, c, 101))      // 2 days
        MyRoads.add(idx, km, 120)
        assertTrue(MyRoads.mine(idx, c, 120))       // 3 different days within 30
        assertFalse(MyRoads.mine(idx, c, 130))      // day 100 is now over 30 days old
        MyRoads.add(idx, emptySet(), 200)
        assertTrue(idx.isEmpty())                   // all pruned

        // On a road of Uvin's, every known spot ahead, nearest first, once each (the warned set is the trip's).
        val hits = listOf(Potholes.Hit(1, north(240.0), lo, 5), Potholes.Hit(2, north(160.0), lo, 5))
        val warned = mutableSetOf<Long>()
        assertEquals(null, Potholes.ahead(hits, la, lo, 0.0, 40f, warned))            // off My Roads: single hits don't warn
        assertEquals(1, Potholes.ahead(hits, la, lo, 0.0, 40f, warned, any = true)); warned += 2
        assertEquals(0, Potholes.ahead(hits, la, lo, 0.0, 40f, warned, any = true)); warned += 1
        assertEquals(null, Potholes.ahead(hits, la, lo, 0.0, 40f, warned, any = true))
    }
}
