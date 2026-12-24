package com.iamuvin.copilot.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.1 I.5: the car's roads and spots lines as Link reads them. */
class MyRoadsTest {
    private fun spot(id: String, k: String = "pothole") = MyRoads.spot(id, k, 6.92715, 79.86124, 1_766_480_400_000, 1_766_480_461_999, 3)!!

    @Test fun roadNeedsANameAndCountsAreNeverNegative() {
        assertNull(MyRoads.road("", 1, 1, 1, 1))
        assertNull(MyRoads.road(null, 1, 1, 1, 1))
        val r = MyRoads.road("  Galle Road  ", 3, -1, 2, 1)!!
        assertEquals("Galle Road", r.n)
        assertEquals(0, r.bu)
        assertEquals(40, MyRoads.road("x".repeat(60), 0, 0, 0, 0)!!.n.length)
        assertEquals("3 potholes · 0 bumps · 2 flood spots · 1 bend", MyRoads.counts(r))
    }

    @Test fun spotNeedsIdKindAndPlace() {
        assertNotNull(spot("12"))
        for (k in MyRoads.KINDS) assertNotNull(spot("1", k))
        assertNull(MyRoads.spot("1", "home", 6.9, 79.8, 0, 0, 1))
        assertNull(MyRoads.spot("", "bump", 6.9, 79.8, 0, 0, 1))
        assertNull(MyRoads.spot(null, "bump", 6.9, 79.8, 0, 0, 1))
        assertNull(MyRoads.spot("1", "bump", Double.NaN, 79.8, 0, 0, 1))
        assertNull(MyRoads.spot("1", "bump", 6.9, 181.0, 0, 0, 1))
        assertEquals(0L, MyRoads.spot("1", "bump", 6.9, 79.8, -5, -5, -2)!!.f)
    }

    @Test fun labels() {
        assertEquals("Pothole · 3 hits", MyRoads.label(spot("1")))
        assertEquals("Rough road", MyRoads.label(MyRoads.spot("1", "rough", 6.9, 79.8, 0, 0, 0)!!))
        assertEquals("Dogs · 1 hit", MyRoads.label(MyRoads.spot("1", "dog", 6.9, 79.8, 0, 0, 1)!!))
        assertEquals("Sharp bend", MyRoads.kind("bend"))
    }

    @Test fun pagesCompleteInPageOrderForTheAskedRoadOnly() {
        val p = MyRoads.Pages()
        assertNull(p.add("Galle Road", 0, 1, listOf(spot("1")))) // never asked
        p.start("Galle Road")
        assertNull(p.add("Kandy Road", 0, 1, listOf(spot("9")))) // another road's answer
        assertNull(p.add("Galle Road", 1, 2, listOf(spot("2"), spot("3"))))
        assertNull(p.add("Galle Road", 2, 2, listOf(spot("x")))) // out of range
        val all = p.add("Galle Road", 0, 2, listOf(spot("1")))!!
        assertEquals(listOf("1", "2", "3"), all.map { it.id })
        assertNull(p.add("Galle Road", 0, 2, listOf(spot("1")))) // one answer per ask
    }

    @Test fun aNewAskStartsOver() {
        val p = MyRoads.Pages()
        p.start("A")
        assertNull(p.add("A", 0, 2, listOf(spot("1"))))
        p.start("A")
        assertNull(p.add("A", 1, 2, listOf(spot("2")))) // page 0 was the old answer's
        assertEquals(listOf("3", "2"), p.add("A", 0, 2, listOf(spot("3")))!!.map { it.id })
        p.start("") // every known spot (the export's ask)
        assertEquals(1, p.add("", 0, 1, listOf(spot("4")))!!.size)
    }

    @Test fun aPageKeepsAtMost30() {
        val p = MyRoads.Pages()
        p.start("A")
        assertEquals(MyRoads.PAGE, p.add("A", 0, 1, (1..40).map { spot("$it") })!!.size)
    }

    /** A full page of 30 spots has exactly 32 '[' or '{' (the line, s and 30 spots): within both sides' limit of 32. */
    @Test fun aFullSpotsPagePassesTheBracketLimit() {
        val s = (1..30).joinToString(",", "[", "]") { "{\"id\":\"$it\",\"k\":\"pothole\",\"la\":6.92715,\"lo\":79.86124,\"f\":0,\"l\":0,\"h\":1}" }
        val line = "{\"t\":\"spots\",\"n\":\"Galle Road\",\"i\":0,\"of\":1,\"s\":$s}"
        assertTrue(Wire.shallow(line))
        assertNotNull(TestJson.parse(line))
    }
}
