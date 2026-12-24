package com.iamuvin.copilot.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** 1.0 pure rules: share parsing, Drive acts, mic owner, leave-by, thermal, cameras, Guardian Eye, siren, FCW, signs. */
class Rules10Test {
    // ---- Share (C4)

    private val place = "https://www.google.com/maps/place/X/@6.9271,79.8612,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d6.9270!4d79.8455"

    @Test fun shareShortLinkWithName() {
        val r = Share.parse("Galle Face Green\nhttps://maps.app.goo.gl/AbCdEf123") as Share.MapsLink
        assertEquals("https://maps.app.goo.gl/AbCdEf123", r.url)
        assertEquals("Galle Face Green", r.name)
        assertNull((Share.parse("https://maps.app.goo.gl/AbCdEf123") as Share.MapsLink).name)
    }

    @Test fun sharePlacePrefersBangOverAt() {
        val r = Share.parse(place) as Share.Coords
        assertEquals(6.9270, r.la, 1e-9)
        assertEquals(79.8455, r.lo, 1e-9)
        assertNull(r.name)
    }

    @Test fun shareCoordsForms() {
        assertEquals(6.9271 to 79.8612, Share.coordsFromUrl("https://www.google.com/maps/@6.9271,79.8612,15z"))
        assertEquals(6.9271 to 79.8612, Share.coordsFromUrl("https://maps.google.com/?q=6.9271,79.8612"))
        assertEquals(6.9271 to 79.8612, Share.coordsFromUrl("https://www.google.com/maps/search/?api=1&query=6.9271%2C79.8612"))
        assertEquals(-33.8 to 151.2, Share.coordsFromUrl("https://maps.google.com/maps?ll=-33.8,151.2&z=12"))
        val c = Share.parse("Lunch\nhttps://maps.google.com/?q=6.9271,79.8612") as Share.Coords
        assertEquals("Lunch", c.name)
    }

    @Test fun shareCoordsRanges() {
        assertNull(Share.coordsFromUrl("https://www.google.com/maps/@91.0,79.8,15z"))
        assertNull(Share.coordsFromUrl("https://www.google.com/maps/@6.9,180.5,15z"))
        assertNull(Share.coordsFromUrl("https://www.google.com/maps/@6.9,1800,15z"))
        assertNull(Share.coordsFromUrl("https://maps.google.com/?q=Galle+Face"))
        // A bad !3d!4d falls back to @.
        assertEquals(6.9 to 79.8, Share.coordsFromUrl("https://www.google.com/maps/@6.9,79.8,15z/data=!3d99.0!4d79.0"))
    }

    @Test fun shareMapsHostsAndPaths() {
        assertTrue(Share.parse("https://goo.gl/maps/xyz123") is Share.MapsLink)
        assertTrue(Share.parse("https://maps.google.com/maps?cid=123") is Share.MapsLink)
        assertNull(Share.parse("https://goo.gl/abc"))
        assertNull(Share.parse("https://www.google.com/search?q=6.9,79.8"))
        assertNull(Share.parse("https://evil.com/maps/@6.9,79.8,15z"))
        assertNull(Share.parse("https://maps.google.com.evil.com/?q=6.9,79.8"))
        assertNull(Share.parse("https://maps.google.com@evil.com/?q=6.9,79.8"))
        assertNull(Share.parse("http://maps.app.goo.gl/AbCdEf123"))
        assertEquals("Just some text, no link", (Share.parse("Just some text, no link") as Share.Place).text)
        assertTrue(Share.parse("HTTPS://MAPS.APP.GOO.GL/AbCdEf123") is Share.MapsLink)
    }

    @Test fun shareYouTube() {
        for (s in listOf("https://youtu.be/dQw4w9WgXcQ?si=abc", "https://www.youtube.com/watch?feature=share&v=dQw4w9WgXcQ",
            "https://youtube.com/shorts/dQw4w9WgXcQ", "https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=42",
            "Watch this\nhttps://youtube.com/shorts/dQw4w9WgXcQ?si=x")) {
            assertEquals(s, "dQw4w9WgXcQ", (Share.parse(s) as Share.YouTube).id)
        }
    }

    @Test fun shareYouTubeRejects() {
        for (s in listOf("https://youtu.be/dQw4w9WgXc", "https://youtu.be/dQw4w9WgXcQQ", "https://music.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://youtube.com.evil.com/watch?v=dQw4w9WgXcQ", "https://evil.com/watch?v=dQw4w9WgXcQ", "http://youtu.be/dQw4w9WgXcQ",
            "https://www.youtube.com/watch?vv=dQw4w9WgXcQ", "https://www.youtube.com/watch?v=dQw4w9WgX!Q")) {
            assertNull(s, Share.parse(s))
        }
    }

    @Test fun mayFollowOnlyMapsHostsOverHttps() {
        assertTrue(Share.mayFollow("https://maps.app.goo.gl/AbCdEf123"))
        assertTrue(Share.mayFollow("https://goo.gl/maps/xyz"))
        assertTrue(Share.mayFollow(place))
        assertTrue(Share.mayFollow("https://google.com/maps"))
        for (s in listOf("https://maps.google.com/?q=Galle+Face", "https://www.google.com/mapsx", "https://google.com/search",
            "https://maps.app.goo.gl.evil.com/x", "https://goo.gl.evil.com/maps/x", "https://evil.com/maps.app.goo.gl",
            "https://user@maps.app.goo.gl/x", "https://maps.app.goo.gl./x", "https://maps.app.goo.gl\u200B/x",
            "https://maps.app.goo\u202E.gl/x", "javascript:alert(1)//https://maps.app.goo.gl/x",
            "intent://maps.app.goo.gl/x#Intent;scheme=https;end",
            "http://maps.app.goo.gl/AbCdEf123", "https://maps.google.com@evil.com/", "https://maps.google.com.evil.com/",
            "https://evil.com/maps.google.com", "https://evil.com/?u=https://maps.app.goo.gl/x", "https://maps.app.goo.gl:8443/x",
            "https://maps.app.goo.gl\\@evil.com/", "https://www.google.com/url?q=https://evil.com", "https://goo.gl/abc",
            "https://consent.google.com/maps", "ftp://maps.google.com/", "")) {
            assertFalse(s, Share.mayFollow(s))
        }
    }

    // ---- Share, hostile input (review 2026-12-22). The car only ever gets an 11-char id or "@lat,lng Name".

    /** No URL, and no scheme at all, can reach the car or the Geocoder through a share. */
    private fun noUrlOut(r: Share.Result?) {
        val out = when (r) {
            null -> return
            is Share.YouTube -> r.id.also { assertTrue(it, Regex("[A-Za-z0-9_-]{11}").matches(it)) }
            is Share.Place -> r.text
            is Share.Coords -> r.name.orEmpty()
            is Share.MapsLink -> r.name.orEmpty()
        }
        assertFalse(out, Regex("[A-Za-z][A-Za-z0-9+.-]*:\\S").containsMatchIn(out))
    }

    @Test fun shareCapsTextAt2000() {
        val pad = "x".repeat(10_000)
        assertNull(Share.parse(" ".repeat(Share.MAX_TEXT) + "https://maps.app.goo.gl/AbCdEf123")) // the link is past the cut
        assertEquals(Share.MAX_TEXT, (Share.parse(pad) as Share.Place).text.length)
        assertEquals(Share.MAX_TEXT, (Share.parse(pad + "\nhttps://youtu.be/dQw4w9WgXcQ") as Share.Place).text.length)
        assertTrue(Share.parse("https://youtu.be/dQw4w9WgXcQ\n$pad") is Share.YouTube)
    }

    @Test fun shareHostileLinksNeverFollowOrSend() {
        for (s in listOf("http://maps.app.goo.gl/AbCdEf123", "http://www.google.com/maps/@6.9,79.8,15z",
            "https://maps.app.goo.gl.evil.com/AbCdEf123", "https://goo.gl.evil.com/maps/x", "https://evil.com/maps.app.goo.gl",
            "https://evil.com/maps.app.goo.gl/@6.9,79.8", "https://user@maps.app.goo.gl/AbCdEf123", "https://maps.app.goo.gl:8443/AbCdEf123",
            "javascript:alert(1)", "javascript://maps.app.goo.gl/%0Aalert(1)", "intent://maps.app.goo.gl/x#Intent;scheme=https;end",
            "intent:#Intent;action=android.intent.action.VIEW;S.browser_fallback_url=https%3A%2F%2Fevil.com;end",
            "https://maps.app.goo.gl\u200B/AbCdEf123", "https://maps.app.goo.gl\u202E/AbCdEf123", "https://\u202Egoo.gl/maps/x",
            "https://maps.app.goo\u200D.gl/x", "https://www.google.com\\@evil.com/maps")) {
            val r = Share.parse(s)
            assertNull(s, r) // nothing but the link: nothing to send, nothing to geocode
            assertFalse(s, Share.mayFollow(s))
        }
        // With a name line, a refused link leaves only the name for the Geocoder.
        val r = Share.parse("Galle Face Green\nhttps://maps.app.goo.gl.evil.com/x") as Share.Place
        assertEquals("Galle Face Green", r.text)
        assertEquals("Lunch here", (Share.parse("Lunch javascript:alert(1) here") as Share.Place).text.replace(Regex(" +"), " "))
        for (s in listOf("Galle Face Green\nhttps://maps.app.goo.gl/AbCdEf123", "See intent://x#Intent;end and http://evil.com",
            "x https://youtu.be/dQw4w9WgXcQ", "\u202Ehttps://evil.com\u202C Colombo")) noUrlOut(Share.parse(s))
    }

    @Test fun shareYouTubeIdsExactly11() {
        for (id in listOf("dQw4w9WgXc", "dQw4w9WgXcQQ", "dQw4w9.gXcQ", "dQw4w9WgX.Q", "dQw4w9WgXc\u200B", "../../../ab", "dQw4w9WgX%51")) {
            for (u in listOf("https://youtu.be/$id", "https://www.youtube.com/watch?v=$id", "https://youtube.com/shorts/$id")) {
                assertFalse(u, Share.parse(u) is Share.YouTube)
            }
        }
        assertEquals("a_b-C0123zZ", (Share.parse("https://youtu.be/a_b-C0123zZ") as Share.YouTube).id)
    }

    @Test fun shareCoordsHostile() {
        for (u in listOf("https://www.google.com/maps/@90.0001,0,15z", "https://www.google.com/maps/@-90.5,0,15z",
            "https://www.google.com/maps/@0,180.0001,15z", "https://www.google.com/maps/@0,-181,15z",
            "https://www.google.com/maps/@NaN,NaN,15z", "https://www.google.com/maps/@Infinity,-Infinity,15z",
            "https://maps.google.com/?q=NaN,NaN", "https://maps.google.com/?q=1e3,2e3", "https://maps.google.com/?q=0x10,0x20",
            "https://www.google.com/maps/@6.9.1,79.8,15z", "https://www.google.com/maps/@١٢,٣٤,15z")) {
            assertNull(u, Share.coordsFromUrl(u))
            assertFalse(u, Share.parse(u) is Share.Coords)
        }
        assertEquals(90.0 to -180.0, Share.coordsFromUrl("https://www.google.com/maps/@90,-180,15z"))
    }

    // ---- Diag (crash and exit lines)

    @Test fun diagCrashLineHasNoMessage() {
        val e = IllegalStateException("secret 0771234567 at Galle Face")
        e.stackTrace = arrayOf(StackTraceElement("com.iamuvin.copilot.link.LinkService", "session", "LinkService.kt", 412))
        assertEquals("java.lang.IllegalStateException at com.iamuvin.copilot.link.LinkService.session:412", Diag.crash(e))
        e.stackTrace = arrayOf()
        assertEquals("java.lang.IllegalStateException", Diag.crash(e))
    }

    @Test fun diagExitLine() {
        val utc = ZoneId.of("UTC")
        val t = Instant.parse("2026-12-22T08:33:07Z").toEpochMilli()
        assertEquals("Link crash 2026-12-22 08:33:07 imp 125 pss 210 MB rss 380 MB · java.lang.X at a.B.c:1",
            Diag.exit("crash", t, utc, 125, 210 * 1024L, 380 * 1024L, "java.lang.X at a.B.c:1"))
        assertEquals("Link ANR 2026-12-22 08:33:07 imp 100", Diag.exit("ANR", t, utc, 100, 0, 0, null))
        assertEquals(Diag.MAX, Diag.exit("crash", t, utc, 100, 1, 1, "x".repeat(500)).length)
        assertEquals("crash", Diag.reason(android.app.ApplicationExitInfo.REASON_CRASH))
        assertEquals("native crash", Diag.reason(android.app.ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertEquals("ANR", Diag.reason(android.app.ApplicationExitInfo.REASON_ANR))
        assertEquals("low-memory kill", Diag.reason(android.app.ApplicationExitInfo.REASON_LOW_MEMORY))
        assertNull(Diag.reason(android.app.ApplicationExitInfo.REASON_USER_REQUESTED))
    }

    // ---- DriveActs (C1)

    @Test fun driveActSets() {
        assertEquals(setOf("home", "status", "brief", "lim", "talk", "mute", "end"), DriveActs.ANY_SPEED)
        assertEquals(setOf("say", "sp", "fuel", "done", "spin", "yt", "welcome", "dp", "roads", "spots", "spot_del", "warns", "warn_mark"), DriveActs.PARKED)
        for (a in DriveActs.ANY_SPEED) { assertTrue(DriveActs.enabled(a, "", true, emptySet())); assertTrue(DriveActs.enabled(a, "", false, emptySet())) }
        for (a in DriveActs.PARKED) { assertFalse(DriveActs.enabled(a, "x", true, emptySet())); assertTrue(DriveActs.enabled(a, "x", false, emptySet())) }
        assertFalse(DriveActs.enabled("reboot", "", false, emptySet()))
    }

    @Test fun driveGo() {
        val places = setOf("Office", "Gym")
        assertTrue(DriveActs.enabled("go", "@6.9271,79.8612 Galle Face", true, places))
        assertTrue(DriveActs.enabled("go", "@-6.9,79.8", true, places))
        assertTrue(DriveActs.enabled("go", "home", true, places))
        assertTrue(DriveActs.enabled("go", "Office", true, places))
        assertFalse(DriveActs.enabled("go", "Pizza near me", true, places))
        assertTrue(DriveActs.enabled("go", "Pizza near me", false, places))
        assertFalse(DriveActs.enabled("go", "@91.0,79.8 Nowhere", true, places))
        assertFalse(DriveActs.enabled("go", "@6.9,181 Nowhere", true, places))
        assertFalse(DriveActs.enabled("go", "  ", false, places))
        assertFalse(DriveActs.enabled("go", "", true, places))
    }

    // ---- Mic

    @Test fun micPreemption() {
        val m = MicOwner()
        assertEquals(Mic.NONE, m.holder)
        assertTrue(m.request(Mic.SIREN)); assertNull(m.preempted())
        assertTrue(m.request(Mic.TALK)); assertEquals(Mic.SIREN, m.preempted()); assertNull(m.preempted())
        assertFalse(m.request(Mic.SIREN)); assertEquals(Mic.TALK, m.holder)
        assertTrue(m.request(Mic.TALK)); assertNull(m.preempted()) // same rank: granted, nobody stopped
        assertTrue(m.request(Mic.CRASH)); assertEquals(Mic.TALK, m.preempted())
        m.release(Mic.TALK); m.release(Mic.SIREN) // the preempted ones can't free the crash's mic
        assertEquals(Mic.CRASH, m.holder)
        m.release(Mic.CRASH)
        assertEquals(Mic.NONE, m.holder)
        assertTrue(m.request(Mic.SIREN))
    }

    // ---- LeaveBy (0.11)

    @Test fun leaveByTime() {
        val start = 1_000_000_000L
        assertEquals(start - 40 * 60_000L - 5 * 60_000L, LeaveBy.leaveBy(start, 40 * 60L))
        assertEquals(start - 5 * 60_000L, LeaveBy.leaveBy(start, 0))
    }

    @Test fun leaveByDueWindows() {
        val s = 10_000_000L
        val m = 60_000L
        assertNull(LeaveBy.due(s, s - 60 * m - 1, emptySet()))
        assertEquals(60, LeaveBy.due(s, s - 60 * m, emptySet()))
        assertEquals(60, LeaveBy.due(s, s - 55 * m - 1, emptySet()))
        assertNull(LeaveBy.due(s, s - 55 * m, emptySet()))
        assertNull(LeaveBy.due(s, s - 60 * m, setOf(60)))
        assertNull(LeaveBy.due(s, s - 30 * m, emptySet()))
        assertEquals(20, LeaveBy.due(s, s - 20 * m, setOf(60)))
        assertEquals(20, LeaveBy.due(s, s - 15 * m - 1, emptySet()))
        assertNull(LeaveBy.due(s, s - 15 * m, emptySet()))
        assertNull(LeaveBy.due(s, s - 20 * m, setOf(60, 20)))
        assertNull(LeaveBy.due(s, s, emptySet()))
    }

    @Test fun leaveByWake() {
        val m = 60_000L
        val now = 1_000_000_000L
        assertEquals(now + 15 * m, LeaveBy.wake(emptyList(), now))
        assertEquals(now + 15 * m, LeaveBy.wake(listOf(now - m), now)) // a past minute is not waited for
        assertEquals(now + 15 * m, LeaveBy.wake(listOf(now + 120 * m), now)) // far: the 15 min tick
        assertEquals(now + 10 * m, LeaveBy.wake(listOf(now + 20 * m), now)) // half way
        assertEquals(now + 6 * m, LeaveBy.wake(listOf(now + 6 * m), now)) // near: the minute itself
        assertEquals(now + m, LeaveBy.wake(listOf(now + 10_000L), now)) // never under a minute
        assertEquals(now + 5 * m, LeaveBy.wake(listOf(now + 40 * m, now + 5 * m), now)) // the earliest
        // Half way, even fired 3/4 late, never passes the minute: now + 1.75 × (t − now) / 2 < t.
        val t = now + 14 * m
        val w = LeaveBy.wake(listOf(t), now)
        assertTrue(w + (w - now) * 3 / 4 < t)
    }

    @Test fun leaveByLine() {
        val start = Instant.parse("2026-12-22T03:30:00Z").toEpochMilli() // 09:00 in Colombo (+05:30)
        val leave = LeaveBy.leaveBy(start, 40 * 60L)
        assertEquals("Leave by 08:15 for Dentist at 09:00 (40 min)", LeaveBy.line("Dentist", leave, start, 40, ZoneId.of("Asia/Colombo")))
        val late = Instant.parse("2026-12-22T15:05:00Z").toEpochMilli() // 20:35
        assertEquals("Leave by 20:35 for Dinner at 20:35 (0 min)", LeaveBy.line("Dinner", late, late, 0, ZoneId.of("Asia/Colombo")))
    }

    // ---- Thermal and Cameras (0.10)

    @Test fun thermalStepDown() {
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6), listOf(Thermal.NONE, Thermal.LIGHT, Thermal.MODERATE, Thermal.SEVERE,
            Thermal.CRITICAL, Thermal.EMERGENCY, Thermal.SHUTDOWN))
        assertTrue(Thermal.fullPower(true, Thermal.MODERATE))
        assertFalse(Thermal.fullPower(true, Thermal.SEVERE))
        assertFalse(Thermal.fullPower(false, Thermal.NONE))
        // 1.0.0 final changed the rule: MODERATE keeps Vision at 10 Hz and stops the live video; SEVERE stops Vision.
        assertTrue(Thermal.vision(Thermal.LIGHT))
        assertTrue(Thermal.vision(Thermal.MODERATE))
        assertFalse(Thermal.vision(Thermal.SEVERE))
        assertTrue(Thermal.video(Thermal.LIGHT))
        assertFalse(Thermal.video(Thermal.MODERATE))
        assertEquals(67L, Thermal.visionGapMs(Thermal.LIGHT))
        assertEquals(100L, Thermal.visionGapMs(Thermal.MODERATE))
        assertTrue(Thermal.cameraAndSound(Thermal.MODERATE))
        assertFalse(Thermal.cameraAndSound(Thermal.SEVERE))
        assertFalse(Thermal.cameraAndSound(Thermal.SHUTDOWN))
    }

    @Test fun cameraPlan() {
        assertEquals(true to true, Cameras.plan(true, 12, 0))
        assertEquals(true to true, Cameras.plan(true, 23, 200))
        assertEquals(false to true, Cameras.plan(false, 20, 30))
        assertEquals(true to false, Cameras.plan(false, 21, 30))
        assertEquals(true to false, Cameras.plan(false, 0, 0))
        assertEquals(true to false, Cameras.plan(false, 4, 30))
        assertEquals(false to true, Cameras.plan(false, 5, 30))
        assertEquals(false to true, Cameras.plan(false, 12, 89))
        assertEquals(true to false, Cameras.plan(false, 12, 90))
    }

    // ---- Fatigue (Guardian Eye)

    // Frames every [step] ms over [from, to]; returns (t, what) for each emission.
    private fun Fatigue.run(from: Long, to: Long, step: Long = 100, kmh: Float = 50f, face: (Long) -> Boolean = { true },
                            eyes: (Long) -> Float? = { 1f }, yaw: (Long) -> Float? = { 0f }): List<Pair<Long, String>> {
        val out = ArrayList<Pair<Long, String>>()
        var t = from
        while (t <= to) { feed(t, kmh, face(t), eyes(t), eyes(t), yaw(t))?.let { out += t to it }; t += step }
        return out
    }

    // 30 s of a face looking ahead, so the baseline is 0.
    private fun warm(kmh: Float = 50f) = Fatigue().also { assertTrue(it.run(0, 30_000, kmh = kmh).isEmpty()); assertEquals(0f, it.baseline) }

    private fun closedIn(vararg r: LongRange): (Long) -> Float = { t -> if (r.any { t in it }) 0.1f else 1f }

    @Test fun fatigue2AtOneAndAHalfSeconds() {
        assertEquals(listOf(41_500L to "fatigue2"), warm().run(40_000, 45_000, step = 10, eyes = closedIn(40_000..41_500L)))
        assertTrue(warm().run(40_000, 45_000, step = 10, eyes = closedIn(40_000..41_490L)).isEmpty())
    }

    @Test fun fatigue2OncePerClosure() {
        val f = warm()
        assertEquals(listOf(41_500L to "fatigue2"), f.run(40_000, 51_000, eyes = closedIn(40_000..50_000L)))
        assertEquals(listOf(53_500L to "fatigue2"), f.run(52_000, 55_000, eyes = closedIn(52_000..54_000L)))
    }

    @Test fun eyesMustBothBeClosed() {
        val f = warm()
        var t = 40_000L
        while (t <= 45_000) { assertNull(f.feed(t, 50f, true, 0.1f, 0.5f, 0f)); assertNull(f.feed(t + 50, 50f, true, 0.1f, null, 0f)); t += 100 }
    }

    @Test fun fatigue1ThreeClosuresWithin60s() {
        val f = warm()
        val out = f.run(40_000, 102_000, eyes = closedIn(40_000..40_600L, 70_000..70_600L, 100_000..100_600L))
        assertEquals(listOf(100_700L to "fatigue1"), out)
    }

    @Test fun fatigue1NotOver61s() {
        assertTrue(warm().run(40_000, 103_000, eyes = closedIn(40_000..40_600L, 70_000..70_600L, 101_000..101_600L)).isEmpty())
    }

    @Test fun closuresUnderHalfASecondNotCounted() {
        assertTrue(warm().run(40_000, 50_000, eyes = closedIn(40_000..40_400L, 42_000..42_400L, 44_000..44_400L)).isEmpty())
        assertEquals(listOf(44_600L to "fatigue1"), warm().run(40_000, 50_000, eyes = closedIn(40_000..40_500L, 42_000..42_500L, 44_000..44_500L)))
    }

    @Test fun fatigue1WindowResets() {
        val f = warm()
        val out = f.run(40_000, 60_000, eyes = closedIn(40_000..40_600L, 42_000..42_600L, 44_000..44_600L,
            46_000..46_600L, 48_000..48_600L, 50_000..50_600L, 52_000..52_600L))
        assertEquals(listOf(44_700L to "fatigue1", 50_700L to "fatigue1"), out)
    }

    @Test fun distractAfterThreeSecondsOver30Degrees() {
        val away = { t: Long -> if (t in 40_000..50_000L) 30.1f else 0f }
        assertEquals(listOf(43_000L to "distract"), warm().run(40_000, 52_000, step = 10, yaw = away))
        assertTrue(warm().run(40_000, 42_990, step = 10, yaw = away).isEmpty())
        assertTrue(warm().run(40_000, 52_000, step = 10, yaw = { t -> if (t in 40_000..50_000L) 30f else 0f }).isEmpty())
        assertEquals(listOf(43_000L to "distract"), warm().run(40_000, 52_000, step = 10, yaw = { t -> if (t in 40_000..50_000L) -30.1f else 0f }))
    }

    @Test fun distractOncePerTurnAway() {
        val f = warm()
        val out = f.run(40_000, 60_000, yaw = { t -> if (t in 40_000..45_000L || t in 50_000..55_000L) 45f else 0f })
        assertEquals(listOf(43_000L to "distract", 53_000L to "distract"), out)
    }

    @Test fun baselineIsTheMedianOfTheFirst30s() {
        val f = Fatigue()
        // Ahead at 10°, with glances to 90° before 30 s: no distract before the baseline exists.
        assertTrue(f.run(0, 30_000, yaw = { t -> if (t % 1000 == 0L && t < 10_000) 90f else 10f }).isEmpty())
        assertEquals(10f, f.baseline)
        assertTrue(f.run(30_100, 40_000, yaw = { 40f }).isEmpty())
        assertEquals(listOf(43_000L to "distract"), f.run(40_000, 45_000, yaw = { 40.5f }))
    }

    @Test fun slowSaysNothingButKeepsTheBaseline() {
        val f = warm(kmh = 10f)
        assertTrue(f.run(40_000, 50_000, kmh = 19.9f, eyes = closedIn(40_000..50_000L), yaw = { 45f }).isEmpty())
        assertEquals(listOf(53_000L to "distract"), f.run(50_000, 55_000, kmh = 20f, yaw = { 45f }))
    }

    @Test fun slowResetsTheTimers() {
        val f = warm()
        assertTrue(f.run(40_000, 41_000, eyes = { 0.1f }).isEmpty())
        assertTrue(f.run(41_100, 41_100, kmh = 15f, eyes = { 0.1f }).isEmpty())
        assertEquals(listOf(42_700L to "fatigue2"), f.run(41_200, 43_000, eyes = { 0.1f }))
    }

    @Test fun noFaceIsSilentAndResetsAfter30s() {
        val f = warm()
        val noFace = { t: Long -> t !in 40_600..70_600L }
        // Eyes closed from 40 s, face gone 30 s, back with the eyes still closed: the closure starts again.
        assertTrue(f.run(40_000, 71_000, face = noFace, eyes = { 0.1f }, yaw = { 60f }).isEmpty())
        assertEquals(listOf(72_200L to "fatigue2"), f.run(71_100, 73_000, eyes = { 0.1f }))
    }

    @Test fun lostFaceEndsAnEyeClosure() {
        // Closed, face lost 4.4 s (a blind-spot check), back with the eyes closed: the closure starts again at 45.1 s.
        val noFace = { t: Long -> t !in 40_600..45_000L }
        assertEquals(listOf(46_600L to "fatigue2"), warm().run(40_000, 47_000, face = noFace, eyes = { 0.1f }))
        // Blink, a 4 s gap, blink: nothing, and no 4 s closure counted toward fatigue1.
        val f = warm()
        val gaps = { t: Long -> t !in 40_100..44_000L && t !in 46_100..50_000L && t !in 52_100..56_000L }
        assertTrue(f.run(40_000, 60_000, face = gaps, eyes = closedIn(40_000..40_000L, 44_100..44_100L, 46_000..46_000L,
            50_100..50_100L, 52_000..52_000L, 56_100..56_100L)).isEmpty())
    }

    @Test fun shortNoFaceKeepsTheTurnTimer() {
        // Turned away 1 s, the face lost 1.5 s, back still turned away: distract 3 s after the turn began.
        val noFace = { t: Long -> t !in 41_000..42_500L }
        assertEquals(listOf(43_000L to "distract"), warm().run(40_000, 45_000, face = noFace, yaw = { 45f }))
    }

    @Test fun noFaceNeverBuildsABaseline() {
        val f = Fatigue()
        assertTrue(f.run(0, 60_000, face = { false }, yaw = { 50f }).isEmpty())
        assertNull(f.baseline)
    }

    // ---- SirenGate

    @Test fun sirenTwoWindowsInARow() {
        val g = SirenGate()
        assertFalse(g.feed(0.6f, 50f, 0, false))
        assertTrue(g.feed(0.5f, 50f, 1000, false))
        val h = SirenGate()
        assertFalse(h.feed(0.6f, 50f, 0, false)); assertFalse(h.feed(0.49f, 50f, 1000, false)); assertFalse(h.feed(0.6f, 50f, 2000, false))
        assertTrue(h.feed(0.6f, 50f, 3000, false))
    }

    @Test fun sirenSpeedGate() {
        val g = SirenGate()
        assertFalse(g.feed(0.9f, 9.9f, 0, false)); assertFalse(g.feed(0.9f, 10f, 1000, false))
        assertTrue(g.feed(0.9f, 10f, 2000, false))
        val h = SirenGate()
        assertFalse(h.feed(0.9f, 50f, 0, false)); assertFalse(h.feed(0.9f, 9.9f, 1000, false)); assertFalse(h.feed(0.9f, 50f, 2000, false))
    }

    @Test fun sirenPauseBreaksThePair() {
        val g = SirenGate()
        assertFalse(g.feed(0.9f, 50f, 0, false))
        assertFalse(g.feed(0.9f, 50f, 1000, true))
        assertFalse(g.feed(0.9f, 50f, 2000, false))
        assertTrue(g.feed(0.9f, 50f, 3000, false))
    }

    @Test fun sirenCooldown() {
        val g = SirenGate()
        g.feed(0.9f, 50f, 0, false)
        assertTrue(g.feed(0.9f, 50f, 1000, false))
        assertFalse(g.feed(0.9f, 50f, 59_900, false))
        assertFalse(g.feed(0.9f, 50f, 60_900, false)) // 59.9 s after the alert
        assertTrue(g.feed(0.9f, 50f, 61_000, false))  // 60 s
        assertFalse(g.feed(0.9f, 50f, 62_000, false)) // a fresh pair and a fresh cooldown
    }

    // ---- Ttc (forward collision)

    // h(t) every 100 ms over [0, toMs]; the times that warned.
    private fun Ttc.run(toMs: Long, cx: Float = 0.5f, kmh: Float = 50f, from: Long = 0, h: (Double) -> Double): List<Long> {
        val out = ArrayList<Long>()
        var t = from
        while (t <= toMs) { if (feed(t, h(t / 1000.0).toFloat(), cx, kmh)) out += t; t += 100 }
        return out
    }

    private val ramp = { s: Double -> 0.2 + 0.2 * s } // ttc = 1 + t s

    @Test fun ttcNeedsThreeSamples() {
        assertEquals(listOf(200L), Ttc().run(1000, h = ramp))
    }

    @Test fun ttcCentreGate() {
        assertTrue(Ttc().run(1000, cx = 0.32f, h = ramp).isEmpty())
        assertEquals(listOf(200L), Ttc().run(1000, cx = 0.34f, h = ramp))
        assertEquals(listOf(200L), Ttc().run(1000, cx = 0.66f, h = ramp))
        assertTrue(Ttc().run(1000, cx = 0.68f, h = ramp).isEmpty())
    }

    @Test fun ttcSpeedGate() {
        assertTrue(Ttc().run(1000, kmh = 29.9f, h = ramp).isEmpty())
        assertEquals(listOf(200L), Ttc().run(1000, kmh = 30f, h = ramp))
    }

    @Test fun ttcSizeGate() {
        assertTrue(Ttc().run(1000) { 0.05 + 0.05 * it }.isEmpty()) // close in time, but under 0.15 of the frame
        assertEquals(listOf(600L), Ttc().run(1000) { 0.1 + 0.1 * it }) // 0.15 at 0.5 s is not over it
    }

    @Test fun ttcNotWhenSlowlyGrowingOrShrinking() {
        assertTrue(Ttc().run(3000) { 0.3 + 0.05 * it }.isEmpty()) // ttc 6 s and more
        assertTrue(Ttc().run(3000) { 0.5 - 0.1 * it }.isEmpty())
        assertTrue(Ttc().run(3000) { 0.4 }.isEmpty())
    }

    @Test fun ttcOncePerApproachThenRearms() {
        val t = Ttc()
        assertEquals(listOf(200L), t.run(1500, h = ramp))
        // Falls back (shrinking: re-arms), then closes in again.
        assertTrue(t.run(3000, from = 1600) { 0.5 - 0.1 * (it - 1.6) }.isEmpty())
        assertEquals(listOf(4300L), t.run(5000, from = 4100) { 0.2 + 0.2 * (it - 4.1) }) // a 1 s gap: a fresh fit
    }

    @Test fun ttcLostRearms() {
        val t = Ttc()
        assertEquals(listOf(200L), t.run(1000, h = ramp))
        t.lost()
        assertEquals(listOf(1300L), t.run(2000, from = 1100) { 0.2 + 0.2 * (it - 1.1) })
    }

    @Test fun ttcSyntheticApproach() {
        // A car 3 m tall-ish (h = 3 / d) 40 m ahead, closing at 10 m/s while we do 50 km/h.
        val out = Ttc().run(3900) { 3.0 / (40 - 10 * it) }
        assertEquals(1, out.size)
        val trueTtc = (40 - 10 * out[0] / 1000.0) / 10
        assertTrue("warned at ${out[0]} ms, true ttc $trueTtc s", trueTtc > 0.5 && trueTtc < 2.0)
    }

    @Test fun ttcIgnoresNaN() {
        val t = Ttc()
        assertFalse(t.feed(0, Float.NaN, 0.5f, 50f))
        assertEquals(listOf(200L), t.run(1000, h = ramp))
    }

    // ---- Signs

    @Test fun signTwiceWithinThreeSeconds() {
        val s = Signs()
        assertNull(s.feed(60, 0))
        assertEquals(60, s.feed(60, 3000))
        val u = Signs()
        assertNull(u.feed(60, 0))
        assertNull(u.feed(60, 3100))
        assertEquals(60, u.feed(60, 3200)) // paired with the read at 3.1 s
    }

    @Test fun signOnlySriLankanLimits() {
        val s = Signs()
        for (v in listOf(30, 55, 90, 120, 0, -60)) { assertNull(s.feed(v, 0)); assertNull(s.feed(v, 500)) }
        for (v in Signs.LIMITS) { assertNull(s.feed(v, 1000)); assertEquals(v, s.feed(v, 1500)) }
    }

    @Test fun signOnceUntil30s() {
        val s = Signs()
        val out = (0..40).mapNotNull { s.feed(70, it * 1000L)?.let { v -> it to v } }
        assertEquals(listOf(1 to 70, 31 to 70), out)
    }

    @Test fun signAgainAfterADifferentLimit() {
        val s = Signs()
        s.feed(60, 0); assertEquals(60, s.feed(60, 1000))
        s.feed(50, 2000); assertEquals(50, s.feed(50, 3000))
        assertEquals(60, s.feed(60, 4000)) // paired with the read at 1 s
    }

    @Test fun signPairsWithTheSameValueAcrossNoise() {
        val s = Signs()
        assertNull(s.feed(60, 0))
        assertNull(s.feed(50, 1000))
        assertEquals(60, s.feed(60, 2000))
    }

    // Review 2026-12-22: the Pixel matches the car's go rules, no lost preemption, NaN speed is slow.
    @Test fun reviewFixes() {
        assertTrue(DriveActs.enabled("go", "Home", true, setOf("Office")))
        assertTrue(DriveActs.enabled("go", " office ", true, setOf("Office")))
        assertTrue(DriveActs.enabled("go", "@+6.9,79.8 X", true, emptySet()))
        assertFalse(DriveActs.enabled("go", "@6.9,79.8,1 X", true, emptySet()))
        val m = MicOwner()
        m.request(Mic.SIREN); m.request(Mic.TALK); m.request(Mic.CRASH)
        assertEquals(Mic.SIREN, m.preempted()); assertEquals(Mic.TALK, m.preempted()); assertEquals(null, m.preempted())
        val f = Fatigue()
        for (t in 0L..40_000L step 100) assertEquals(null, f.feed(t, Float.NaN, true, 0.1f, 0.1f, 0f))
    }

    // ---- Alert gate (0.10)

    @Test fun alertGateTenSecondsPerKind() {
        val g = AlertGate()
        assertTrue(g.allow("fatigue", 0))
        assertFalse(g.allow("fatigue", 9_999)) // refused: the clock stays at 0
        assertTrue(g.allow("siren", 5_000)) // another kind has its own clock
        assertTrue(g.allow("fatigue", 10_000))
        assertFalse(g.allow("fatigue", 19_999))
    }

    // 0.10 test mode: parked and car on only; real movement, car off or 15 min end it.
    @Test fun testMode() {
        val m = TestMode()
        assertFalse(m.start(0, moving = true, carOn = true))
        assertFalse(m.start(0, moving = false, carOn = false))
        assertTrue(m.start(1000, moving = false, carOn = true))
        assertTrue(m.on(2000, moving = false, carOn = true))
        assertEquals(15, m.minutesLeft(1000))
        assertFalse(m.on(3000, moving = true, carOn = true)); assertFalse(m.on(4000, false, true)) // movement ends it for good
        assertTrue(m.start(10_000, false, true))
        assertTrue(m.on(10_000 + 15 * 60_000L - 1, false, true)); assertFalse(m.on(10_000 + 15 * 60_000L, false, true))
        assertTrue(m.start(0, false, true)); assertFalse(m.on(1, false, carOn = false))
        assertTrue(TestMode.KMH >= 30f)
    }

    // ---- Live camera view (7016), parked only ----

    @Test fun liveViewParkedOnly() {
        assertNull(LiveView.why(true, true, true, 0f, Thermal.NONE))
        assertNull(LiveView.why(true, true, true, -1f, Thermal.LIGHT)) // no fresh fix, but a parked snap: allowed
        assertNull(LiveView.why(true, true, true, 0.9f, Thermal.NONE))
        assertEquals("switched off", LiveView.why(false, true, true, 0f, Thermal.NONE))
        assertEquals("no car link", LiveView.why(true, false, true, 0f, Thermal.NONE))
        assertEquals("not parked", LiveView.why(true, true, false, 0f, Thermal.NONE))
        assertEquals("not parked", LiveView.why(true, true, false, -1f, Thermal.NONE)) // no fix and no parked snap: closed
        assertEquals("moving", LiveView.why(true, true, true, 1f, Thermal.NONE))
        assertEquals("moving", LiveView.why(true, true, true, Float.NaN, Thermal.NONE))
        assertEquals("hot", LiveView.why(true, true, true, 0f, Thermal.MODERATE))
        assertEquals("hot", LiveView.why(true, true, true, 0f, Thermal.SEVERE))
    }
}
