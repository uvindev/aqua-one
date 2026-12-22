package com.iamuvin.copilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The guest welcome: exact wording, each missing piece, time of day, returning guests and name cleaning. */
class WelcomeTest {
    private val head = "Ladies and gentlemen, good afternoon. On behalf of Captain Uvin and the IAMUVIN Airlines crew, " +
        "a very warm welcome aboard to our first-class guest, Kasun Perera."
    private val seat = " You're seated in first class on the fastest Aqua in Sri Lanka, flight AQ 7014."
    private val tail = " Sit back, relax and enjoy the flight, Kasun Perera."

    private fun s(hour: Int = 14, owner: String? = "Uvin", guest: String = "kasun perera", flight: String? = "AQ 7014",
                  place: String? = null, temp: Int? = null, sky: String? = null, dest: String? = null, mins: Int? = null,
                  back: Boolean = false) = Welcome.script(hour, owner, guest, flight, place, temp, sky, dest, mins, back)

    @Test fun fullScript() {
        assertEquals(head + seat + " We're in Colombo, where it's 31 degrees and partly cloudy." +
            " Our flight time to Galle is 95 minutes." + tail,
            s(place = "Colombo", temp = 31, sky = "partly cloudy", dest = "Galle", mins = 95))
    }

    @Test fun nothingOptional() {
        assertEquals(head + " You're seated in first class on the fastest Aqua in Sri Lanka." + tail, s(flight = null))
    }

    @Test fun placeAndWeatherCombinations() {
        val cases = listOf(
            Triple("Colombo", 31, "sunny") to " We're in Colombo, where it's 31 degrees and sunny.",
            Triple("Colombo", 31, null) to " We're in Colombo, where it's 31 degrees.",
            Triple("Colombo", null, "sunny") to " We're in Colombo, where it's sunny.",
            Triple("Colombo", null, null) to " We're in Colombo.",
            Triple(null, 31, "sunny") to " It's 31 degrees and sunny.",
            Triple(null, 31, null) to " It's 31 degrees.",
            Triple(null, null, "sunny") to " It's sunny.",
            Triple(null, null, null) to "",
        )
        for ((c, want) in cases) assertEquals(c.toString(), head + seat + want + tail, s(place = c.first, temp = c.second, sky = c.third))
    }

    @Test fun flightTimeNeedsBoth() {
        assertEquals(head + seat + tail, s(dest = "Galle"))
        assertEquals(head + seat + tail, s(mins = 40))
        assertEquals(head + seat + " Our flight time to Galle is 40 minutes." + tail, s(dest = "Galle", mins = 40))
    }

    @Test fun timeOfDayBoundaries() {
        val want = mapOf(4 to "evening", 5 to "morning", 11 to "morning", 12 to "afternoon", 17 to "afternoon", 18 to "evening", 0 to "evening", 23 to "evening")
        for ((h, part) in want) assertTrue("$h", s(hour = h).startsWith("Ladies and gentlemen, good $part. "))
    }

    @Test fun welcomeBack() {
        assertTrue(s(back = true).contains(", a very warm welcome back aboard to our first-class guest, Kasun Perera."))
        assertFalse(s().contains("back aboard"))
    }

    @Test fun noOwner() {
        assertTrue(s(owner = null).contains("good afternoon. On behalf of the IAMUVIN Airlines crew, a very warm welcome aboard"))
        assertFalse(s(owner = null).contains("Captain"))
        assertFalse(s(owner = " ").contains("Captain"))
    }

    @Test fun nameIsCapitalised() {
        assertTrue(s(guest = "  nimal   de silva ").endsWith("enjoy the flight, Nimal De Silva."))
    }

    @Test fun cleanName() {
        assertEquals("Kasun", Welcome.cleanName("  Kasun2 "))
        assertEquals("Kasun Perera", Welcome.cleanName("Kasun  42  Perera!"))
        assertNull(Welcome.cleanName(" 123 !? "))
        assertNull(Welcome.cleanName(""))
        assertEquals("a".repeat(30), Welcome.cleanName("a".repeat(31)))
        assertEquals(30, Welcome.cleanName("b".repeat(40))!!.length)
        assertEquals("Kasun Z", Welcome.cleanName("Kasun" + " ".repeat(25) + "Z"))   // spaces collapse before the cut
        assertEquals("a".repeat(29), Welcome.cleanName("a".repeat(29) + " b"))       // no trailing space after the cut
        assertEquals("කසුන්", Welcome.cleanName("කසුන් 7"))           // vowel sign and virama kept
        assertEquals("ශ්‍රී නිමල්", Welcome.cleanName("ශ්‍රී, නිමල්")) // joiner kept for the conjunct
    }

    @Test fun rememberMovesToFrontAndKeepsTen() {
        assertEquals(listOf("Kasun", "Nimal"), Welcome.remember(listOf("Nimal", "kasun"), "Kasun"))
        val many = (1..12).map { "g$it" }
        val r = Welcome.remember(many, "new")
        assertEquals(10, r.size)
        assertEquals("new", r[0])
        assertEquals("g9", r[9])
        assertTrue(Welcome.isBack(listOf("Nimal", "KASUN"), "kasun"))
        assertFalse(Welcome.isBack(listOf("Nimal"), "kasun"))
        assertFalse(Welcome.isBack(emptyList(), "kasun"))
    }

    // Review 2026-12-22: no letters is no name; letters outside the basic plane; owner spaces; one minute.
    @Test fun reviewFixes() {
        assertEquals(null, Welcome.cleanName("\uD83D\uDC68\u200D\uD83D\uDC69"))
        assertEquals(null, Welcome.cleanName("\u0301"))
        assertEquals("\uD840\uDC00 Lee", Welcome.cleanName("\uD840\uDC00 Lee"))
        val s = Welcome.script(9, " Uvin ", "kasun", null, null, null, null, "Office", 1, false)
        assertTrue(s.contains("Captain Uvin and")); assertTrue(s.contains("is 1 minute."))
        assertFalse(Welcome.script(9, null, "kasun", null, null, null, null, "Office", 0, false).contains("flight time"))
    }
}
