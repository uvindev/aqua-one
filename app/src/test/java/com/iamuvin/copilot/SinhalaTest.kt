package com.iamuvin.copilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.11 Sinhala: the fixed safety lines only, each fully in Sinhala script (no Latin word a Sinhala voice would skip). */
class SinhalaTest {
    private val english = listOf(
        "Wake up! Pull over when it's safe.", "You look tired. Time for a break.", "Eyes on the road.",
        "Emergency vehicle nearby. Please make way.", "Watch out! Vehicle ahead.", "Pothole ahead.", "Flooding reported ahead.",
        Sinhala.CRASH, Sinhala.SEAT_BELT, "Speed limit 60.", CaptainLive.GAP, CaptainLive.BIKE, CaptainLive.PERSON,
    )

    @Test fun everyFixedLine() {
        for (e in english) {
            val s = Sinhala.of(e)!!
            assertTrue(e, s.any { it in '඀'..'෿' })
            assertTrue(e, s.none { it in 'A'..'Z' || it in 'a'..'z' })
        }
    }

    @Test fun signKeepsTheNumber() {
        assertEquals("වේග සීමාව පැයට කිලෝමීටර් 100යි.", Sinhala.of("Speed limit 100."))
        assertNull(Sinhala.of("Speed limit 7."))
    }

    @Test fun otherLinesStayEnglish() {
        assertNull(Sinhala.of("Setting a course for home."))
        assertNull(Sinhala.of("pothole ahead."))
        assertNull(Sinhala.of(CaptainLive.PULL)) // chat, not a safety line
    }
}
