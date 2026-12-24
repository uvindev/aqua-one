package com.iamuvin.copilot.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.1 C: the warning log's numbers and the parked-only rule. */
class ReviewTest {
    private val day = 86_400_000L
    private val now = 100 * day
    private fun w(id: Long, t: Long, type: String, mark: Int = Warning.UNMARKED) = Warning(id, t, 6.9, 79.8, type, "{}", null, mark)

    @Test fun opensOnlyWhenParked() {
        assertTrue(Review.parked("parked", 0f))
        assertFalse(Review.parked("driving", 0f)) // the car's word wins over the Pixel's speed
        assertTrue(Review.parked("parked", 30f))
        assertFalse(Review.parked(null, 6f)) // no snap: the Pixel's own speed
        assertTrue(Review.parked(null, 4.9f))
        assertTrue(Review.opens(true))
        assertFalse(Review.opens(false))
        val x = w(1, now, "gap")
        assertNull(Review.mark(x, Warning.WRONG, parked = false))
        assertEquals(Warning.WRONG, Review.mark(x, Warning.WRONG, parked = true)!!.mark)
        assertEquals(Warning.UNMARKED, x.mark) // the log entry itself is not changed in place
    }

    @Test fun tripNumbersAndLine() {
        val start = now - 3_600_000
        val all = listOf(
            w(1, start - 1, "gap", Warning.WRONG), // the trip before
            w(2, start, "gap", Warning.WRONG),
            w(3, start + 10, "gap", Warning.RIGHT),
            w(4, start + 20, "person"),
            w(5, start + 30, "elephant"),
        )
        val trip = Review.trip(all, start)
        assertEquals(4, trip.size)
        assertEquals(1, Review.wrong(trip))
        assertEquals("4 warnings, 1 marked wrong", Review.tripLine(trip))
        assertEquals("1 warning, 0 marked wrong", Review.tripLine(listOf(w(9, now, "flood"))))
        assertEquals("0 warnings, 0 marked wrong", Review.tripLine(emptyList()))
    }

    @Test fun per100kmOverThe30Days() {
        val all = listOf(w(1, now - 31 * day, "gap"), w(2, now - 29 * day, "gap"), w(3, now - day, "pothole"), w(4, now, "flood"))
        assertEquals(1.0, Review.per100km(all, 300.0, now)!!, 1e-9) // 3 in the window over 300 km
        assertNull(Review.per100km(all, 0.0, now))
        assertNull(Review.per100km(all, Double.NaN, now))
    }

    @Test fun wrongRatePerRule() {
        val gaps = (1..15).map { w(it.toLong(), now, "gap", if (it <= 2) Warning.WRONG else if (it <= 5) Warning.RIGHT else Warning.UNMARKED) }
        val rates = Review.wrongRates(gaps + w(20, now, "person", Warning.WRONG) + w(21, now, "elephant"))
        assertEquals(listOf("Gap rule: 2 of 15 wrong", "Elephant rule: 0 of 1 wrong", "Person rule: 1 of 1 wrong"), rates)
    }

    @Test fun carRuleLabels() {
        assertEquals("You usually slow down ahead", Review.label("slow"))
        assertEquals("Speed bump ahead (learned)", Review.label("jolt"))
        assertEquals("Newrule", Review.label("newrule")) // a rule from a newer car still shows
    }
}
