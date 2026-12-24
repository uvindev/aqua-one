package com.iamuvin.copilot

import com.iamuvin.copilot.SmartDest.TripEnd
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.0 rules: act split, live map camera, Cinema guard, smart destinations, offline answers. */
class Rules10Test {
    private val places = setOf("Office", "gym")

    @Test fun parseGoForms() {
        val c = Acts.parseGo("  @6.9,79.85 Galle Face  ")!!
        assertEquals(6.9, c.la!!, 0.0); assertEquals(79.85, c.lo!!, 0.0); assertEquals("Galle Face", c.name)
        val bare = Acts.parseGo("@-90,180")!!
        assertEquals(-90.0, bare.la!!, 0.0); assertEquals(180.0, bare.lo!!, 0.0); assertEquals("", bare.name)
        for (q in listOf("@91,0 X", "@0,181", "@a,b", "@1,2,3", "@NaN,0", "@6.9", "@ 6.9,79.8")) {
            val g = Acts.parseGo(q)!!
            assertNull(q, g.la); assertNull(q, g.lo); assertEquals(q.trim(), g.name)
        }
        assertEquals("Kandy", Acts.parseGo(" Kandy ")!!.name)
        assertNull(Acts.parseGo(""))
        assertNull(Acts.parseGo("   "))
    }

    @Test fun allowedMatrix() {
        for (a in Acts.ANY_SPEED) { assertTrue(a, Acts.allowed(a, "", true, places)); assertTrue(a, Acts.allowed(a, "", false, places)) }
        for (a in Acts.PARKED) { assertFalse(a, Acts.allowed(a, "x", true, places)); assertTrue(a, Acts.allowed(a, "x", false, places)) }
        assertTrue("welcome is a parked act (LINK.md 1.0)", "welcome" in Acts.PARKED)
        for (m in listOf(true, false)) {
            assertTrue(Acts.allowed("go", "@6.9,79.85 Fort", m, places))
            assertTrue(Acts.allowed("go", " OFFICE ", m, places))
            assertTrue(Acts.allowed("go", "Home", m, places))
            assertFalse(Acts.allowed("go", "  ", m, places))
            assertFalse(Acts.allowed("nuke", "x", m, places))
            assertFalse(Acts.allowed("", "", m, places))
        }
        assertFalse(Acts.allowed("go", "Kandy", true, places))
        assertTrue(Acts.allowed("go", "Kandy", false, places))
        assertFalse(Acts.allowed("go", "@99,0 Bad", true, places))   // out of range is free text
    }

    @Test fun actGateOncePerSecond() {
        val g = Acts.ActGate()
        assertTrue(g.allow(0))
        assertFalse(g.allow(999))
        assertTrue(g.allow(1000))      // the refused one at 999 didn't reset the window
        assertFalse(g.allow(1500))
        assertTrue(g.allow(2000))
        assertTrue(Acts.ActGate().allow(Long.MIN_VALUE + 1))   // first act always allowed
    }

    @Test fun ytIdExactOnly() {
        assertEquals("dQw4w9WgXcQ", Acts.ytId("dQw4w9WgXcQ"))
        assertEquals("a-b_c-d_e-f", Acts.ytId("a-b_c-d_e-f"))
        assertNull(Acts.ytId("dQw4w9WgXc"))      // 10
        assertNull(Acts.ytId("dQw4w9WgXcQQ"))    // 12
        assertNull(Acts.ytId("https://youtu.be/dQw4w9WgXcQ"))
        assertNull(Acts.ytId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(Acts.ytId(" dQw4w9WgXcQ"))
        assertNull(Acts.ytId("dQw4w9WgX.Q"))
        assertNull(Acts.ytId(""))
    }

    @Test fun zoomTiltHeading() {
        assertEquals(17f, LiveMapRules.zoom(0f), 0f)
        assertEquals(17f, LiveMapRules.zoom(39.9f), 0f)
        assertEquals(16f, LiveMapRules.zoom(40f), 0f)
        assertEquals(16f, LiveMapRules.zoom(69.9f), 0f)
        assertEquals(15f, LiveMapRules.zoom(70f), 0f)
        assertEquals(15f, LiveMapRules.zoom(120f), 0f)
        assertEquals(0f, LiveMapRules.tilt(4.9f), 0f)
        assertEquals(45f, LiveMapRules.tilt(5f), 0f)
        assertFalse(LiveMapRules.headingUp(10f))
        assertTrue(LiveMapRules.headingUp(10.1f))
    }

    @Test fun decodePolyline() {
        // Google's documented example (Encoded Polyline Algorithm Format).
        val p = LiveMapRules.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        assertEquals(3, p.size)
        assertEquals(38.5, p[0].first, 1e-9); assertEquals(-120.2, p[0].second, 1e-9)
        assertEquals(40.7, p[1].first, 1e-9); assertEquals(-120.95, p[1].second, 1e-9)
        assertEquals(43.252, p[2].first, 1e-9); assertEquals(-126.453, p[2].second, 1e-9)
        assertEquals(2, LiveMapRules.decode("_p~iF~ps|U_ulLnnqC_mqN").size) // a truncated tail is dropped
        assertEquals(0, LiveMapRules.decode("").size)
        assertEquals(0, LiveMapRules.decode("  ").size) // below '?': garbage, no throw
    }

    @Test fun followPausesOnDrag() {
        val f = LiveMapRules.Follow()
        assertTrue(f.following(0))
        f.dragged(1000)
        assertFalse(f.following(1000))
        assertFalse(f.following(10_999))
        assertTrue(f.following(11_000))
        f.dragged(20_000)
        f.recentre()
        assertTrue(f.following(20_001))
    }

    @Test fun bringBackOncePerGo() {
        val b = BringBack()
        assertFalse(b.due(0, true)); assertFalse(b.due(60_000, true)) // no go: never
        b.go(1000)
        assertFalse(b.due(2000, true))     // Maps up but under 3 s: an older route's ticks don't count
        assertFalse(b.due(3999, false))
        assertTrue(b.due(4000, true))      // 3 s and Maps navigating
        assertFalse(b.due(4100, true)); assertFalse(b.due(20_000, false)) // once per go
        b.go(10_000)
        assertFalse(b.due(17_999, false))
        assertTrue(b.due(18_000, false))   // no notification: the 8 s fallback
        b.go(30_000); b.cancel()           // the driver opened Maps himself (openMaps, Search in Google Maps)
        assertFalse(b.due(40_000, true))
        b.go(50_000); b.go(52_000)         // a second go restarts the clock
        assertFalse(b.due(54_000, true)); assertTrue(b.due(55_000, true))
        b.go(60_000, fallback = false)     // a place as said: Maps may be asking which one, so only its navigation counts
        assertFalse(b.due(68_000, false)); assertFalse(b.due(90_000, false))
        assertTrue(b.due(91_000, true))
    }

    @Test fun mapsExitAction() {
        assertEquals(1, CarListener.exitIndex(listOf("Mute", "Exit")))
        assertEquals(0, CarListener.exitIndex(listOf(" EXIT NAVIGATION ", "Exit")))
        assertEquals(2, CarListener.exitIndex(listOf(null, "Close", "exit")))
        assertEquals(-1, CarListener.exitIndex(listOf("Exit app", "Exiting", "Mute voice")))
        assertEquals(-1, CarListener.exitIndex(emptyList()))
    }

    @Test fun endIsOneTap() {
        assertTrue("end" in Acts.ANY_SPEED)
        assertTrue(Acts.allowed("end", "", true, places)); assertTrue(Acts.allowed("end", "", false, places))
    }

    @Test fun cinemaGuardHold() {
        val g = CinemaGuard()
        assertFalse(g.feed(50f, 0)); assertFalse(g.feed(50f, 5000))   // not opened: never
        g.opened()
        assertFalse(g.feed(8f, 10_000))
        assertFalse(g.feed(30f, 12_999))
        assertTrue(g.feed(30f, 13_000))
        assertFalse(g.feed(30f, 20_000))   // once only
        g.opened()
        assertFalse(g.feed(10f, 0))
        assertFalse(g.feed(7.9f, 2000))    // a dip resets the 3 s
        assertFalse(g.feed(10f, 2500))
        assertFalse(g.feed(10f, 3500))
        assertFalse(g.feed(Float.NaN, 4000))
        assertFalse(g.feed(10f, 4100))
        assertFalse(g.feed(10f, 7099))
        assertTrue(g.feed(10f, 7100))
        g.opened(); g.flightEnded()
        assertFalse(g.feed(50f, 0)); assertFalse(g.feed(50f, 9000))
    }

    private val zone = ZoneId.of("Asia/Colombo")
    private val home = 6.90 to 79.86
    private val office = 6.93 to 79.85
    private val gym = 6.95 to 79.87
    private val map = mapOf("home" to home, "Office" to office, "gym" to gym, "Beach" to (6.80 to 79.90))
    private val now = ZonedDateTime.of(2026, 12, 22, 8, 30, 0, 0, zone)   // Tuesday 08:30

    private fun at(z: ZonedDateTime, p: Pair<Double, Double>) = TripEnd(z.toInstant().toEpochMilli(), p.first, p.second)
    private fun rank(ends: List<TripEnd>, n: Int = 3, t: ZonedDateTime = now) = SmartDest.rank(ends, map, t.toInstant().toEpochMilli(), zone, n)

    @Test fun smartDestFillWithNoHistory() {
        assertEquals(listOf("home", "Office", "Beach"), rank(emptyList()))
        assertEquals(listOf("home", "Office", "Beach", "gym"), rank(emptyList(), n = 10))
        assertEquals(listOf("Beach", "gym"), SmartDest.rank(emptyList(), mapOf("gym" to gym, "Beach" to gym), 0, zone))
    }

    @Test fun smartDestWindow() {
        val wk = now.minusWeeks(1)
        assertEquals("gym", rank(listOf(at(wk.minusMinutes(89), gym)))[0])
        assertEquals("gym", rank(listOf(at(wk.plusMinutes(90), gym)))[0])
        assertEquals("home", rank(listOf(at(wk.minusMinutes(91), gym)))[0])
        assertEquals("home", rank(listOf(at(wk.plusMinutes(91), gym)))[0])
        assertEquals("home", rank(listOf(at(now.minusDays(1), gym)))[0])          // Monday: another weekday
        assertEquals("gym", rank(listOf(at(now.minusWeeks(8), gym)))[0])          // 56 days
        assertEquals("home", rank(listOf(at(now.minusWeeks(9), gym)))[0])         // 63 days: too old
        assertEquals("home", rank(listOf(at(now.plusWeeks(1), gym)))[0])          // future
        val off = gym.first + Math.toDegrees(151.0 / 6_371_000.0)
        assertEquals("home", rank(listOf(TripEnd(at(wk, gym).t, off, gym.second)))[0])   // 151 m away
    }

    // Weekday and time of day are separate checks: a Tuesday 23:30 end is 60 min from Tuesday 00:30 (see the ponytail note).
    @Test fun smartDestAcrossMidnight() {
        val late = ZonedDateTime.of(2026, 12, 22, 0, 30, 0, 0, zone)
        assertEquals("gym", rank(listOf(at(late.minusWeeks(1).withHour(23).withMinute(30), gym)), t = late)[0])
    }

    @Test fun smartDestOrder() {
        val wk = now.minusWeeks(1); val wk2 = now.minusWeeks(2)
        val ends = listOf(at(wk, gym), at(wk2, gym), at(wk, office), at(wk, map.getValue("Beach")))
        assertEquals(listOf("gym", "Beach", "Office"), rank(ends))   // 2, then the ties by name
        assertEquals(listOf("gym", "Beach", "Office", "home"), rank(ends, n = 4))
        assertEquals(listOf("gym"), rank(ends, n = 1))
    }

    @Test fun addEndCap() {
        var ends = emptyList<TripEnd>()
        for (i in 0L until 205) ends = SmartDest.addEnd(ends, TripEnd(i, 0.0, 0.0))
        assertEquals(200, ends.size)
        assertEquals(5L, ends.first().t)
        assertEquals(204L, ends.last().t)
        assertEquals(2, SmartDest.addEnd(listOf(TripEnd(1, 0.0, 0.0)), TripEnd(2, 0.0, 0.0)).size)
    }

    @Test fun offlineIntents() {
        assertEquals("speed", Offline.intent("How fast are we going?"))
        assertEquals("speed", Offline.intent("what's our SPEED"))
        assertEquals("eta", Offline.intent("How long to go"))
        assertEquals("eta", Offline.intent("when will we get there"))
        assertEquals("eta", Offline.intent("When do we arrive?"))
        assertEquals("eta", Offline.intent("what's the eta"))
        assertEquals("eta", Offline.intent("time to Kandy"))
        assertEquals("parked", Offline.intent("Where did I park?"))
        assertEquals("parked", Offline.intent("where is the car"))
        assertEquals("parked", Offline.intent("is it parked"))
        assertEquals("cost", Offline.intent("what did fuel cost"))
        assertEquals("cost", Offline.intent("how much have I spent"))
        assertEquals("cost", Offline.intent("fuel today"))
        assertNull(Offline.intent("tell me about the beta release"))   // "eta" as a whole word only
        assertNull(Offline.intent("play some music"))
        assertNull(Offline.intent(""))
    }

    @Test fun offlineAnswers() {
        fun a(i: String?, kmh: Int? = null, eta: Int? = null, dest: String? = null, pp: String? = null, pm: Int? = null, rs: Int? = null) =
            Offline.answer(i, kmh, eta, dest, pp, pm, rs)
        assertEquals("We're doing 42 kilometres an hour.", a("speed", kmh = 42))
        assertEquals("I don't have a speed yet.", a("speed"))
        assertEquals("About 12 minutes to Kandy.", a("eta", eta = 12, dest = "Kandy"))
        assertEquals("No destination set.", a("eta", eta = 12))
        assertEquals("No destination set.", a("eta", dest = "Kandy"))
        assertEquals("The car is parked at Office, 5 minutes ago.", a("parked", pp = "Office", pm = 5))
        assertEquals("The car is parked where you left it, 5 minutes ago.", a("parked", pm = 5))
        assertEquals("I don't know where the car is parked.", a("parked", pp = "Office"))
        assertEquals("About Rs 850 on fuel today.", a("cost", rs = 850))
        assertEquals("No fuel cost yet today.", a("cost"))
        assertEquals("No signal, ask again later.", a(null, kmh = 42))
        assertEquals("No signal, ask again later.", a("weather"))
    }

    // Review 2026-12-22: plurals and inflections match; a parked question is never an ETA.
    @Test fun offlineReviewCases() {
        assertEquals("cost", Offline.intent("what are my fuel costs"))
        assertEquals("parked", Offline.intent("how long have I been parked?"))
        assertEquals("parked", Offline.intent("how long ago did I park"))
        assertEquals("eta", Offline.intent("when are we arriving"))
        assertEquals(null, Offline.intent("tell me about beta blockers"))
    }

    /** 1.1.7: 3 fixes in a row past 100 m off the line ask for a new route, at most once a minute; back on the line resets. */
    @Test fun offRouteRedraw() {
        var n = 0
        n = LiveMapRules.offCount(n, 150.0); n = LiveMapRules.offCount(n, 140.0)
        assertFalse(LiveMapRules.reroute(n, 120_000))        // 2 fixes: not yet
        n = LiveMapRules.offCount(n, 130.0)
        assertTrue(LiveMapRules.reroute(n, 120_000))         // 3 fixes off the line
        assertFalse(LiveMapRules.reroute(n, 30_000))         // asked 30 s ago
        assertEquals(0, LiveMapRules.offCount(n, 40.0))      // back on the line
    }
}
