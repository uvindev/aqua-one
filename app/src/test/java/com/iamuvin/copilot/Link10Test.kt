package com.iamuvin.copilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.0.0 final, car side: backoff, clock sync, command ids, resends, act dedupe, outbox ageing, connections, self-test. */
class Link10Test {
    @Test fun backoffCapsAtTwoSeconds() {
        assertEquals(listOf(500L, 1000L, 2000L, 2000L, 2000L), (0..4).map { Backoff.ms(it) })
        assertEquals(listOf(500L, 1000L, 2000L, 4000L, 4000L), (0..4).map { Backoff.ms(it, fast = false) })
    }

    @Test fun clockSyncRoundTripAndMinRttOffset() {
        val c = ClockSync()
        assertEquals(-1L, c.rttMs)
        c.pong(ts = 1000, px = 50_000, now = 1020) // offset 50_000 − 1010
        assertEquals(20L, c.rttMs); assertEquals(48_990L, c.offsetMs)
        c.pong(ts = 2000, px = 51_000, now = 2010) // 48_995, a shorter round trip: it wins
        assertEquals(10L, c.rttMs); assertEquals(48_995L, c.offsetMs)
        c.pong(ts = 3000, px = 90_000, now = 3015) // a slower one, however far off: ignored
        assertEquals(48_995L, c.offsetMs)
        for (i in 0 until 8) c.pong(ts = 30_000L + i, px = 80_000L + i, now = 30_012L + i) // the 10 ms one is now over 20 s old
        assertEquals(49_994L, c.offsetMs)
        c.pong(ts = 5000, px = 0, now = 4000) // from the future: ignored
        c.pong(ts = 0, px = 0, now = 70_000) // over a minute: ignored
        assertEquals(12L, c.rttMs); assertEquals(11, c.count)
        assertEquals(10, c.recent(20).size); assertEquals(listOf(12L, 12L), c.recent(2))
        assertEquals(0L, ClockSync.median(emptyList()))
        c.reset() // a new session: a rebooted Pixel's clock, nothing old used
        assertEquals(-1L, c.rttMs); assertEquals(0L, c.offsetMs); assertEquals(0, c.count); assertEquals(0, c.recent(10).size)
        c.pong(ts = 1000, px = 5_000, now = 1020)
        assertEquals(3_990L, c.offsetMs) // the first new pong alone
    }

    @Test fun cidSetRunsOnceKeepsLast64() {
        val s = CidSet()
        assertFalse(s.seen("0123456789abcdef")); assertTrue(s.seen("0123456789abcdef"))
        for (i in 0 until 64) s.seen("c$i")
        assertFalse(s.seen("0123456789abcdef")) // pushed out by 64 newer ones: runs again
        assertTrue(s.seen("c63"))
        assertTrue(CidSet.CID.matches("0123456789abcdef"))
        for (bad in listOf("", "0123456789ABCDEF", "0123456789abcde", "0123456789abcdef0", "0123456789abcdeg")) assertFalse(bad, CidSet.CID.matches(bad))
    }

    @Test fun resendThreeTimesWithinFiveSeconds() {
        // Ticks every 250 ms from the first send at 0: resends at 1.25, 2.5, 3.75 s, then none.
        var last = 0L; var n = 0; val at = mutableListOf<Long>()
        for (now in 0L..6000L step 250L) if (Resend.due(0, last, n, now)) { n++; last = now; at += now }
        assertEquals(listOf(1250L, 2500L, 3750L), at)
        assertTrue(Resend.over(0, 3, 1000)); assertTrue(Resend.over(0, 0, 5000)); assertFalse(Resend.over(0, 2, 4999))
        // Across a reconnect: ticks with no session don't count, the first resend goes on the new socket at 3 s.
        var l2 = 0L; var n2 = 0; val at2 = mutableListOf<Long>()
        for (now in 0L..6000L step 250L) if (now >= 3000 && Resend.due(0, l2, n2, now)) { n2++; l2 = now; at2 += now }
        assertEquals(listOf(3000L, 4250L), at2) // the window still closes at 5 s
    }

    @Test fun resendGate() {
        // Only with Fast link on, a session, and a Pixel that has shown it acks (acks is reset at each new session).
        assertTrue(Resend.may(fast = true, session = true, acks = true))
        assertFalse(Resend.may(fast = true, session = true, acks = false)) // an older Pixel would run each resend
        assertFalse(Resend.may(fast = true, session = false, acks = true)) // no session: nothing goes
        assertFalse(Resend.may(fast = false, session = true, acks = true))
    }

    /** PixelLink's 250 ms ticks over one command sent at 0; [again] says per tick whether the gate is open. */
    private fun run(again: (Long) -> Boolean, ackAt: Long = -1): Triple<List<Long>, Int, Boolean> {
        var expired = 0
        val pending = linkedMapOf("c" to Resend.Pend("{\"t\":\"crash_cancel\"}", 0) { expired++ })
        val sent = mutableListOf<Long>()
        for (now in 250L..6000L step 250L) {
            if (now == ackAt) pending.remove("c") // the reader thread's ack
            Resend.tick(pending, again(now), now) { sent += now }.forEach { it.expired?.invoke() }
        }
        return Triple(sent, expired, pending.isEmpty())
    }

    @Test fun resendTicks() {
        // Gate open, never acked: three resends, then it expires (crash_cancel is owed again, sent at the next link up).
        assertEquals(Triple(listOf(1250L, 2500L, 3750L), 1, true), run({ true }))
        // Never shown acks, or no session the whole time: no resend at all, and the window still closes at 5 s, unacked.
        assertEquals(Triple(emptyList<Long>(), 1, true), run({ false }))
        // The gate opens at 3 s (a new session's first pong): the resend goes then.
        assertEquals(listOf(3000L, 4250L), run({ it >= 3000 }).first)
        // Acked at 2 s: no more resends and no expiry (crash_cancel is not owed again).
        assertEquals(Triple(listOf(1250L), 0, true), run({ true }, ackAt = 2000))
    }

    @Test fun sameActFromAnySourceRunsOnceWithin3s() {
        val d = ActDedupe()
        assertTrue(d.first("lim", "70", 0))
        assertFalse(d.first("lim", "70", 2999)) // the same tap from Telegram
        assertTrue(d.first("lim", "50", 1000)) // another q is another act
        assertTrue(d.first("mute", "70", 1000))
        assertTrue(d.first("lim", "70", 3000)) // 3 s later it runs again
        assertTrue(d.first("li", "m70", 3100)) // a + q kept apart
    }

    @Test fun outboxDropsOverAnHourExceptKept() {
        val now = 10_000_000L
        assertTrue(Outbox.goes(now - 3_600_000, keep = false, now = now))
        assertFalse(Outbox.goes(now - 3_600_001, keep = false, now = now))
        assertTrue(Outbox.goes(now - 86_400_000, keep = true, now = now)) // crash, safety
        assertTrue(Outbox.goes(0L, keep = false, now = now)) // unstamped
        // Trips (Uvin, 2026-12-23): the newest 10 kept whatever else queues; the 20 cap drops the oldest other line first.
        assertEquals(null, Outbox.overflow(List(10) { true } + List(10) { false }))
        assertEquals(0, Outbox.overflow(List(11) { true }))
        assertEquals(10, Outbox.overflow(List(10) { true } + List(11) { false }))
        assertEquals(1, Outbox.overflow(listOf(true, false) + List(19) { false })) // a trip older than every other line stays
    }

    @Test fun connectionsBandAndDot() {
        assertEquals("2.4 GHz", Connections.band(2437)); assertEquals("5 GHz", Connections.band(5220)); assertEquals("6 GHz", Connections.band(5975))
        assertNull(Connections.band(-1)); assertNull(Connections.band(0))
        assertEquals(-1, Connections.level(paired = false, pixelUp = false, others = listOf(false)))
        assertEquals(2, Connections.level(paired = true, pixelUp = false, others = listOf(true)))
        assertEquals(0, Connections.level(paired = true, pixelUp = true, others = listOf(true, true)))
        assertEquals(1, Connections.level(paired = true, pixelUp = true, others = listOf(true, false)))
    }

    @Test fun selfTestRules() {
        assertTrue(SelfTest.rttOk(List(10) { 12L }))
        assertTrue(SelfTest.rttOk(List(8) { 49L }))
        assertFalse(SelfTest.rttOk(List(7) { 5L })) // too few answered
        assertFalse(SelfTest.rttOk(List(10) { 50L }))
        assertTrue(SelfTest.reconnectOk(2999)); assertFalse(SelfTest.reconnectOk(3000)); assertFalse(SelfTest.reconnectOk(-1))
        assertTrue(SelfTest.pixelOk(2, 10.0)); assertFalse(SelfTest.pixelOk(3, 15.0)); assertFalse(SelfTest.pixelOk(0, 0.0)); assertFalse(SelfTest.pixelOk(-1, 15.0))
        assertEquals("pass  Wi-Fi", SelfTest.line(true, "Wi-Fi")); assertEquals("FAIL  x", SelfTest.line(false, "x")); assertEquals("info  y", SelfTest.line(null, "y"))
        assertEquals("Self-test: 1 passed, 2 failed (Reconnect, Live).", SelfTest.summary(listOf(true to "Pixel", false to "Reconnect", null to "Telegram", false to "Live")))
        assertEquals("Self-test: 1 passed, 0 failed.", SelfTest.summary(listOf(true to "Pixel")))
    }
}
