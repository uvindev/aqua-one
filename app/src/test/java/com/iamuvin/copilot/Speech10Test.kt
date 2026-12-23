package com.iamuvin.copilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.iamuvin.copilot.SpeechRules.GREET
import com.iamuvin.copilot.SpeechRules.INFO
import com.iamuvin.copilot.SpeechRules.SAFETY
import com.iamuvin.copilot.SpeechRules.TURN

/** 1.0.0 final Part 2 and 3: speech levels, duck or pause, jank. */
class Speech10Test {
    private fun order(on: Boolean, vararg p: Int) = p.sortedByDescending { SpeechRules.rank(it, on) }

    @Test fun priority() {
        assertEquals(listOf(SAFETY, TURN, GREET, INFO), order(true, INFO, TURN, GREET, SAFETY))
        assertEquals(listOf(TURN, SAFETY, GREET, INFO), order(false, INFO, TURN, GREET, SAFETY)) // off: the 0.7.9 order
    }

    @Test fun interrupts() {
        for (cur in listOf(INFO, GREET, TURN)) assertTrue(SpeechRules.interrupts(SAFETY, cur, true))
        assertFalse(SpeechRules.interrupts(SAFETY, SAFETY, true)) // fatigue then the nearest stop: the second waits
        assertTrue(SpeechRules.interrupts(TURN, INFO, true)) // navigation cuts chat: a long answer never holds a turn
        assertTrue(SpeechRules.interrupts(TURN, GREET, true))
        assertFalse(SpeechRules.interrupts(TURN, SAFETY, true)) // ...but waits for a safety line
        assertFalse(SpeechRules.interrupts(TURN, TURN, true)) // ...and for the turn playing
        assertFalse(SpeechRules.interrupts(INFO, INFO, true))
        assertFalse(SpeechRules.interrupts(GREET, INFO, true))
        assertTrue(SpeechRules.interrupts(TURN, SAFETY, false)) // off: the old order
        assertTrue(SpeechRules.requeue(TURN, true)); assertTrue(SpeechRules.requeue(GREET, true)) // cut, said again
        assertFalse(SpeechRules.requeue(INFO, true)); assertFalse(SpeechRules.requeue(SAFETY, true))
        assertFalse(SpeechRules.requeue(GREET, true, again = true)) // the briefing cut a second time: dropped
        assertTrue(SpeechRules.requeue(TURN, true, again = true)) // a turn is never dropped
    }

    @Test fun eightSecondDrop() {
        assertFalse(SpeechRules.stale(INFO, 8_000, greeting = false, on = true))
        assertTrue(SpeechRules.stale(INFO, 8_001, greeting = false, on = true))
        assertTrue(SpeechRules.stale(GREET, 9_000, greeting = false, on = true))
        // Queued behind the owed start-up briefing: kept (as before), so a once-only line isn't lost.
        assertFalse(SpeechRules.stale(INFO, 20_000, greeting = true, on = true))
        assertFalse(SpeechRules.stale(GREET, 60_000, greeting = true, on = true))
        assertFalse(SpeechRules.stale(TURN, 600_000, greeting = false, on = true)) // navigation is never dropped by age...
        assertTrue(SpeechRules.stale(SAFETY, 10_001, greeting = false, on = true))
        assertFalse(SpeechRules.stale(INFO, 20_000, greeting = false, on = false)) // off: 45 s
    }

    @Test fun newerTurnSupersedesOlder() {
        // ...a newer turn instruction does it: "In 200 m, turn left" (queued at 1000) goes once "Turn left now" (2000) waits.
        assertTrue(SpeechRules.superseded(TURN, 1000, 2000))
        assertFalse(SpeechRules.superseded(TURN, 2000, 2000)) // the newest itself stays
        assertFalse(SpeechRules.superseded(TURN, 1000, null)) // no turn waiting
        for (p in listOf(INFO, GREET, SAFETY)) assertFalse(SpeechRules.superseded(p, 1000, 2000)) // only turns supersede turns
        // A queue as pump() keeps it: the old turn, a chat line and the new turn; only the old turn goes.
        val q = listOf(TURN to 1000L, INFO to 1500L, TURN to 2000L)
        val newest = q.filter { it.first == TURN }.maxOf { it.second }
        assertEquals(listOf(INFO to 1500L, TURN to 2000L), q.filterNot { SpeechRules.superseded(it.first, it.second, newest) })
    }

    @Test fun inCall() {
        assertFalse(SpeechRules.may(INFO, listening = false, mapsWait = false, inCall = true, on = true))
        assertFalse(SpeechRules.may(GREET, listening = false, mapsWait = false, inCall = true, on = true))
        assertTrue(SpeechRules.may(SAFETY, listening = false, mapsWait = false, inCall = true, on = true))
        assertTrue(SpeechRules.may(TURN, listening = false, mapsWait = false, inCall = true, on = true))
        assertTrue(SpeechRules.may(INFO, listening = false, mapsWait = false, inCall = true, on = false))
        assertFalse(SpeechRules.may(SAFETY, listening = true, mapsWait = false, inCall = false, on = true)) // the mic hears no line
        assertTrue(SpeechRules.may(TURN, listening = true, mapsWait = true, inCall = false, on = true))
        assertTrue(SpeechRules.inCall(1, 0)); assertTrue(SpeechRules.inCall(0, 2)); assertTrue(SpeechRules.inCall(0, 3))
        assertFalse(SpeechRules.inCall(0, 0)); assertFalse(SpeechRules.inCall(0, 1)) // ringtone isn't a call yet
    }

    @Test fun noRepeatSparesWhatWasAsked() {
        assertTrue(SpeechRules.repeatDrops(1_000, 30_000, replying = false, touchAt = 0, touchOn = true))
        assertFalse(SpeechRules.repeatDrops(1_000, 61_000, replying = false, touchAt = 0, touchOn = true)) // 60 s passed
        assertFalse(SpeechRules.repeatDrops(null, 30_000, replying = false, touchAt = 0, touchOn = true))
        assertFalse(SpeechRules.repeatDrops(1_000, 30_000, replying = true, touchAt = 0, touchOn = true)) // a command's reply
        assertFalse(SpeechRules.repeatDrops(1_000, 30_000, replying = false, touchAt = 28_000, touchOn = true)) // 2 s after a touch
        assertTrue(SpeechRules.repeatDrops(1_000, 30_000, replying = false, touchAt = 27_999, touchOn = true))
        assertTrue(SpeechRules.repeatDrops(1_000, 30_000, replying = false, touchAt = 29_000, touchOn = false))
    }

    @Test fun duckOrPause() {
        val d = DuckWatch()
        d.start(playing = true); d.state(playing = true, isPaused = false); d.end()
        assertEquals("music ducks", d.verdict())
        d.start(playing = true); d.state(false, true); d.end(); d.state(true, false)
        assertEquals("music pauses during speech", d.verdict())
        d.start(playing = true); d.state(false, true); d.end()
        assertEquals("music paused for speech and stayed paused", d.verdict())
        d.start(playing = false); d.end()
        assertNull(d.verdict()) // no music: nothing learnt
        d.start(playing = true); d.state(false, true)
        assertNull(d.verdict()) // not judged before the burst ends
        d.end(); d.start(playing = false); d.state(true, false); d.end() // a second burst before the verdict carries on
        assertEquals("music pauses during speech", d.verdict())
    }

    @Test fun jankPerMinute() {
        val j = Jank()
        assertEquals(-1.0, j.pct, 0.0)
        var t = 0L
        repeat(3600) { i -> j.frame(if (i % 100 == 0) 50 else 16, moving = i < 1800, nowMs = t); t += 16 }
        j.frame(16, false, 60_001)
        assertEquals(1.0, j.pct, 0.01) // 36 of 3600 frames over 34 ms
        assertEquals(1.0, j.movingPct, 0.01) // 18 of 1800 while moving
        j.frame(34, false, 120_002) // exactly 34 ms is not jank
        assertEquals(0.0, j.pct, 0.0)
        assertEquals(-1.0, j.movingPct, 0.0)
    }

    @Test fun exitReasons() {
        assertEquals("a crash", Exits.what(4)); assertEquals("a native crash", Exits.what(5))
        assertEquals("an ANR (not responding)", Exits.what(6)); assertEquals("a low-memory kill", Exits.what(3))
        assertNull(Exits.what(10)) // user requested: not reported
    }
}
