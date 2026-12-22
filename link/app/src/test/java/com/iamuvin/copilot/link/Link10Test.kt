package com.iamuvin.copilot.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.0.0 final, Pixel side: command ids, act resends, music session choice. */
class Link10Test {
    private fun cid(i: Int) = String.format("%016x", i)

    @Test fun cidFirstRunsRepeatDoesNot() {
        val s = CidSet()
        assertFalse(s.seen(cid(1)))
        assertTrue(s.seen(cid(1)))
        assertTrue(s.seen(cid(1)))
        assertFalse(s.seen(cid(2)))
    }

    @Test fun cidKeepsTheLast64() {
        val s = CidSet()
        for (i in 1..65) assertFalse(s.seen(cid(i)))
        // The 65th pushed the oldest out: it would run again; the 64 newest are still known.
        for (i in 2..65) assertTrue(s.seen(cid(i)))
        assertFalse(s.seen(cid(1)))
    }

    @Test fun cidFormat() {
        assertTrue(CidSet.CID.matches("0123456789abcdef"))
        assertTrue(CidSet.CID.matches("0123456789ABCDEF")) // any case (LINK.md: 16 hex chars); unacked would run again
        assertFalse(CidSet.CID.matches("0123456789abcde"))
        assertFalse(CidSet.CID.matches("0123456789abcdef0"))
        assertFalse(CidSet.CID.matches(""))
    }

    @Test fun resendThreeTimesAfterTheFirstWithin5s() {
        var last = 0L; var n = 0
        val sent = mutableListOf(0L)
        for (now in 0L..6000L step 250) if (Resend.due(0, last, n, now)) { last = now; n++; sent += now }
        assertEquals(listOf(0L, 1250L, 2500L, 3750L), sent) // 1 send + 3 resends, all inside 5 s
        assertTrue(Resend.over(0, n, 3750))
    }

    @Test fun resendNeverAfter5s() {
        // Unlinked from 0 to 4.9 s (no tick counted): one resend on the new socket at 4.9 s, none at 5 s.
        assertTrue(Resend.due(0, 0, 0, 4900))
        assertFalse(Resend.due(0, 0, 0, 5000))
        assertTrue(Resend.over(0, 0, 5000))
        assertFalse(Resend.over(0, 2, 4999))
    }

    @Test fun resendWaitsTheGap() {
        assertFalse(Resend.due(0, 1000, 1, 2000))
        assertTrue(Resend.due(0, 1000, 1, 2250))
    }

    @Test fun statFps() {
        assertEquals(5.0, Stat.fps(25, 5000), 0.0)
        assertEquals(0.0, Stat.fps(25, 0), 0.0)
        assertEquals(0.0, Stat.fps(0, 5000), 0.0)
        assertEquals(1.3, Stat.fps(4, 3000), 0.0) // 1.333… to one decimal
        assertEquals(1.7, Stat.fps(5, 3000), 0.0) // 1.666…
    }

    @Test fun musicPicksThePlayingSession() {
        assertEquals(1, Music.pick(listOf(2, 3, 3))) // paused, playing, playing
        assertEquals(0, Music.pick(listOf(2, 1)))
        assertEquals(-1, Music.pick(emptyList()))
    }

    @Test fun musicActions() {
        assertEquals("pause", Music.action("toggle", true))
        assertEquals("play", Music.action("toggle", false))
        for (a in listOf("play", "pause", "next", "previous")) assertEquals(a, Music.action(a, false))
        assertNull(Music.action("stop", true))
        assertNull(Music.action("", true))
        assertFalse(Music.CAR.contains("toggle")) // the car never sends toggle
    }
}
