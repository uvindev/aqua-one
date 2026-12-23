package com.iamuvin.copilot

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Pixel Vision Live, car side (brief § 7.3, 7.4, 7.5), and Road View's camera, sprites and gates. */
class VisionLiveTest {
    // LINK.md test vectors: secret 32 × 0xa5, nCar 16 × 0x00, nPixel 16 × 0x11.
    private val secret = ByteArray(32) { 0xa5.toByte() }
    private val nCar = ByteArray(16)
    private val nPixel = ByteArray(16) { 0x11 }
    private val key = PixelLink.sessionKey(secret, nCar, nPixel, VliveWire.LABEL)
    private val vectorPlain = """{"s":1,"t":123456789000,"o":[[7,"car",-0.25,18.4,0,-2.5]]}"""
    private val vectorHex = "0000000000000001df101b28af498c88a448dd4f013b8043c40dc9762873fc0532ee8fd8517deca265f189cfde209c9e54858585c0ed819a08bc11e4fbc847c7991019b99d6e1d39aa90b3bed441a5432b39"

    private fun dg(seq: Long, plain: String, k: ByteArray = key) = VliveWire.seal(k, seq, plain.toByteArray())
    private fun pass(s: Long, t: Long = 1000) = """{"s":$s,"t":$t,"o":[]}"""

    // ---- 7.5 UDP: the vectors open; replayed, old and tampered datagrams are rejected ----

    @Test fun linkVectorsSealAndOpen() {
        assertEquals("ec4232fca05131221a99446262db6873ab8b6e627a23fb82c68ddd8890a1668e", PixelLink.hex(key))
        val d = dg(1, vectorPlain)
        assertEquals(82, d.size)
        assertEquals(vectorHex, PixelLink.hex(d))
        val p = VliveIn().udp(key, PixelLink.unhex(vectorHex), 82, fromPeer = true, now = 5)
        assertNotNull(p); p!!
        assertEquals(1L, p.s); assertEquals(123_456_789_000L, p.t)
        val o = p.o.single()
        assertEquals(7, o.id); assertEquals("car", o.k)
        assertArrayEquals(doubleArrayOf(-0.25, 18.4, 0.0, -2.5), doubleArrayOf(o.x, o.z, o.vx, o.vz), 1e-12)
    }

    @Test fun replayedOldAndTamperedAreRejectedAndCounted() {
        val inp = VliveIn()
        val d1 = dg(1, pass(1))
        assertNotNull(inp.udp(key, d1, d1.size, true, 10))
        assertNull(inp.udp(key, d1, d1.size, true, 20)) // replayed
        val d5 = dg(5, pass(5)); assertNotNull(inp.udp(key, d5, d5.size, true, 30))
        val d3 = dg(3, pass(3)); assertNull(inp.udp(key, d3, d3.size, true, 40)) // old: under the last accepted
        assertEquals(2L, inp.drops[VliveIn.SEQ])
        val t = dg(6, pass(6)).also { it[20] = (it[20].toInt() xor 1).toByte() } // a flipped ciphertext bit
        assertNull(inp.udp(key, t, t.size, true, 50))
        val h = dg(6, pass(6)).also { it[7] = 7 } // the header says 7, the seal was made for 6
        assertNull(inp.udp(key, h, h.size, true, 60))
        val other = dg(6, pass(6), k = PixelLink.sessionKey(secret, nCar, ByteArray(16) { 0x12 }, VliveWire.LABEL)) // another session's key
        assertNull(inp.udp(key, other, other.size, true, 70))
        assertEquals(3L, inp.drops[VliveIn.OPEN])
        val s = dg(6, pass(7)); assertNull(inp.udp(key, s, s.size, true, 80)) // s differs from the header's seq
        assertEquals(1L, inp.drops[VliveIn.S])
        val j = dg(6, "not json"); assertNull(inp.udp(key, j, j.size, true, 90))
        assertEquals(1L, inp.drops[VliveIn.JSON])
        val good = dg(6, pass(6))
        assertNull(inp.udp(key, good, good.size, fromPeer = false, now = 100)) // not the 7014 peer
        assertEquals(1L, inp.drops[VliveIn.SRC])
        assertNull(inp.udp(key, good, 24, true, 110)); assertNull(inp.udp(key, ByteArray(1201), 1201, true, 120)) // under 25, over 1200
        assertEquals(2L, inp.drops[VliveIn.SIZE])
        assertNotNull(inp.udp(key, good, good.size, true, 130)) // nothing above moved the seq rule
    }

    @Test fun oneSeqRuleAcrossTransportsAndTheUdpCopyStillProvesUdp() {
        val inp = VliveIn()
        assertNotNull(inp.tcp(pass(4))) // objv first
        val d4 = dg(4, pass(4))
        assertNull(inp.udp(key, d4, d4.size, true, 500)) // its UDP copy: never fed twice
        assertEquals(500L, inp.udpAt) // but authentic and recent: UDP is alive (the fallback switches back)
        assertNull(inp.tcp(pass(4))); assertNull(inp.tcp(pass(2)))
        val d5 = dg(5, pass(5)); assertNotNull(inp.udp(key, d5, d5.size, true, 600))
        assertNull(inp.tcp(pass(5))) // the UDP copy came first this time
        inp.reset(); assertNotNull(inp.tcp(pass(1))) // a new session starts at 1 again
    }

    @Test fun parserTakesOnlyTheContract() {
        assertNotNull(VliveWire.parse("""{"o":[],"t":5,"s":2}""")) // any key order
        assertEquals(0, VliveWire.parse("""{"s":1,"t":1,"o":[[1,"boat",0,1,0,0]]}""")!!.o.size) // an unknown kind is skipped
        assertEquals(VisionTrack.MAX, VliveWire.parse("""{"s":1,"t":1,"o":[${(1..15).joinToString(",") { "[$it,\"car\",0,$it,0,0]" }}]}""")!!.o.size)
        for (bad in listOf("""{"s":1,"t":1}""", """{"s":1,"t":1,"o":[],"x":1}""", """{"s":1,"t":1,"o":[]} x""", """{"s":1,"t":1,"o":[[1,"car",0,1,0]]}""",
            """{"s":1,"t":1,"o":[[1,"c\"ar",0,1,0,0]]}""", """{"s":"1","t":1,"o":[]}""", "", "[]")) assertNull(bad, VliveWire.parse(bad))
    }

    @Test fun transportFallsBackAfterTwoSecondsAndBackOnTheNextDatagram() {
        val t = Transport()
        t.start(1000)
        assertNull(t.tick(2999, 0, pixelRuns = true))
        assertNull(t.tick(5000, 0, pixelRuns = false)) // the Pixel says Vision isn't running: nothing to fall back for
        assertEquals(true, t.tick(3000, 0, pixelRuns = true)); assertTrue(t.tcp)
        assertNull(t.tick(9000, 0, true)) // asked once
        assertEquals(false, t.datagram()); assertFalse(t.tcp)
        assertNull(t.datagram())
        assertNull(t.tick(10_999, 9000, true)); assertEquals(true, t.tick(11_000, 9000, true))
    }

    // ---- 7.3 Clock offset with a fake asymmetric link ----

    @Test fun minRttOffsetHoldsOnAnAsymmetricLink() {
        val r = Random(7)
        val offset = 123_456L // Pixel − car
        val c = ClockSync()
        val est = ArrayList<Long>()
        for (i in 0 until 10) { // 20 s of 2 s pings
            val ts = 10_000L + i * 2000
            val up = 2L + r.nextInt(3) // car → Pixel: quick and steady
            val down = 2L + if (r.nextDouble() < 0.7) r.nextInt(80) else r.nextInt(3) // Pixel → car: mostly queued behind traffic
            c.pong(ts, ts + up + offset, ts + up + down)
            est += ts + up + offset - (ts + ts + up + down) / 2
        }
        assertTrue("min-RTT error ${c.offsetMs - offset}", abs(c.offsetMs - offset) <= 2)
        assertTrue("a median would be off by more", abs(ClockSync.median(est) - offset) > 5)
    }

    // ---- 7.4 Prediction and smoothing ----

    @Test fun thirtyHzWithTenPercentDropsNeverStepsOverHalfAMetre() {
        val r = Random(11)
        val scene = RoadScene()
        val arrivals = ArrayList<Pair<Double, Pass>>() // (car ms it arrives, pass); Pixel clock = car clock here
        var t = 0.0
        var s = 1L
        while (t < 3000) {
            val z = 60.0 - 20.0 * t / 1000 + (r.nextDouble() - 0.5) * 0.2 // closing at 20 m/s, ±0.1 m from the Pixel's filter
            if (r.nextDouble() >= 0.10) arrivals += (t + 50 + r.nextDouble() * 30) to Pass(s, (t * 1e6).toLong(), listOf(LiveObj(1, "car", 0.2, z, 0.0, -20.0)))
            s++; t += 1000.0 / 30
        }
        arrivals.sortBy { it.first } // jitter can reorder them: an older pass changes nothing
        val n = IntArray(1)
        var prev = Double.NaN
        var worst = 0.0
        var frames = 0
        var f = 100.0
        var next = 0
        while (f < 3000) { // the player's display at 60 Hz [UNVERIFIED rate on the head unit]
            while (next < arrivals.size && arrivals[next].first <= f) scene.feed(arrivals[next++].second, f.toLong())
            scene.step((f * 1e6).toLong(), 1.0 / 60, f.toLong(), n)
            if (n[0] == 1) {
                val z = scene.drawn[0].z
                if (!prev.isNaN()) worst = maxOf(worst, abs(z - prev))
                prev = z; frames++
            }
            f += 1000.0 / 60
        }
        assertTrue(frames > 150)
        assertTrue("worst step $worst m", worst <= 0.5)
    }

    @Test fun fadesNeverSnapAndTheLeadHasHysteresis() {
        val scene = RoadScene()
        val n = IntArray(1)
        val d = scene.drawn
        fun o(id: Int, x: Double, z: Double) = LiveObj(id, "car", x, z, 0.0, 0.0)
        scene.feed(Pass(1, 0, listOf(o(1, 1.5, 10.0), o(2, 0.0, 30.0))), 0)
        scene.step(0, 1.0 / 60, 0, n)
        assertEquals(2, n[0]); assertEquals(0f, d[0].a, 0f) // fades in from nothing
        assertEquals(30.0 + RoadCam.BUMPER, d[0].z, 1e-9); assertEquals(1, scene.lead) // far first; it starts at its prediction
        scene.step(0, 1.0 / 60, 75, n); assertEquals(0.5f, d[1].a, 1e-3f)
        scene.feed(Pass(2, 1, listOf(o(1, 1.8, 10.0), o(2, 0.0, 30.0))), 200)
        repeat(60) { scene.step(1, 1.0 / 60, 200L + it, n) }
        assertEquals(1, scene.lead) // 1.8 m out: still the lead (it keeps it to 1.9)
        scene.feed(Pass(3, 2, listOf(o(1, 2.0, 10.0), o(2, 0.0, 30.0))), 300)
        repeat(60) { scene.step(2, 1.0 / 60, 300L + it, n) }
        assertEquals(2, scene.lead) // past 1.9 m: the next one in our lane
        scene.feed(Pass(4, 3, listOf(o(2, 0.0, 30.0))), 400) // track 1 missing: fades out over 200 ms
        scene.step(3, 1.0 / 60, 500, n)
        assertEquals(2, n[0]); assertEquals(0.5f, d.take(2).first { it.id == 1 }.a, 1e-3f)
        scene.feed(Pass(5, 4, listOf(o(1, 2.0, 10.0), o(2, 0.0, 30.0))), 550) // back: fades in from where it was, no jump
        scene.step(4, 1.0 / 60, 550, n); assertEquals(0.25f, d.take(2).first { it.id == 1 }.a, 0.01f) // where the fade-out had got to
        scene.feed(Pass(6, 5, listOf(o(2, 0.0, 30.0))), 700)
        scene.step(5, 1.0 / 60, 1000, n); assertEquals(1, n[0]) // faded out and gone
    }

    @Test fun aStillParkedSceneStopsAskingForFrames() {
        val scene = RoadScene()
        val n = IntArray(1)
        scene.feed(Pass(1, 0, listOf(LiveObj(1, "car", 0.0, 10.0, 0.0, 0.0))), 0)
        assertTrue(scene.step(0, 1.0 / 60, 0, n)) // fading in
        assertFalse(scene.step(0, 1.0 / 60, 200, n))
        scene.feed(Pass(2, 0, listOf(LiveObj(1, "car", 0.0, 10.0, 0.0, -1.0))), 300) // the same t: a repeated pass changes nothing
        assertFalse(scene.step(0, 1.0 / 60, 300, n))
        scene.feed(Pass(3, 1_000_000, listOf(LiveObj(1, "car", 0.0, 10.0, 0.0, -1.0))), 300)
        assertTrue(scene.step(2_000_000, 1.0 / 60, 300, n)) // closing at 1 m/s
        repeat(300) { scene.step(1_000_000_000, 1.0 / 60, 400, n) } // its pass is over 0.3 s old: the prediction stops there
        assertFalse(scene.step(1_000_000_000, 1.0 / 60, 400, n))
    }

    // ---- Road View camera (README › Camera projection, exact) ----

    @Test fun projectionIsTheReadmeFormula() {
        val p = Math.toRadians(16.7)
        val out = FloatArray(2)
        for ((x, y, z) in listOf(Triple(0.0, 0.0, 0.0), Triple(-1.75, 0.0, 20.0), Triple(3.5, 1.5, 7.0), Triple(14.75, 0.0, 160.0))) {
            val d = (z + 10) * cos(p) - (y - 6) * sin(p)
            val yc = (z + 10) * sin(p) + (y - 6) * cos(p)
            assertTrue(RoadCam.project(x, y, z, out))
            assertEquals(578 + 640 * x / d, out[0].toDouble(), 1e-3)
            assertEquals(342 - 640 * yc / d, out[1].toDouble(), 1e-3)
            assertEquals(10 / d, if (y == 0.0) RoadCam.scale(z) else 10 / d, 1e-12)
        }
        RoadCam.project(0.0, 0.0, 1e7, out); assertEquals(342 - 640 * Math.tan(p), out[1].toDouble(), 0.01) // the horizon row
        RoadCam.project(0.0, 0.0, -3.96, out); assertEquals(684.0, out[1].toDouble(), 0.5) // the bottom edge, 4 m behind the ego centre
    }

    @Test fun spriteBucketsAndClasses() {
        assertEquals(24, RoadCam.yaw(3.5, 0.0)); assertEquals(0, RoadCam.yaw(1.0, 20.0)); assertEquals(-24, RoadCam.yaw(-100.0, 0.0))
        assertEquals(-12, RoadCam.yaw(-3.5, 10.0)) // atan2(-3.5, 20) = −9.9°
        assertEquals(24, RoadCam.pitch(0.0)); assertEquals(12, RoadCam.pitch(10.0)); assertEquals(12, RoadCam.pitch(30.0))
        assertEquals(Math.toDegrees(atan2(6.0, 10.0)), 30.96, 0.01) // the ego's own pitch: ego_rear_y0_p31
        assertEquals("car_rear_y0_p12", RoadCam.sprite(3, "car", 0.0, 30.0, -1.0, 10.0))
        assertEquals("hatch_rear_y0_p12", RoadCam.sprite(4, "car", 0.0, 30.0, -1.0, 10.0))
        assertEquals("suv_rear_y0_p12", RoadCam.sprite(-1, "car", 0.0, 30.0, -1.0, 10.0))
        assertEquals("motorcycle_rear_y0_p12", RoadCam.sprite(1, "bike", 0.0, 30.0, 0.0, 0.0))
        assertEquals("motorcycle_rear_y0_p12", RoadCam.sprite(1, "moto", 0.0, 30.0, 0.0, 0.0))
        assertEquals("person_any_y24_p24", RoadCam.sprite(1, "person", 5.0, 0.0, -20.0, 0.0))
        assertEquals("bus_front_y12_p12", RoadCam.sprite(1, "bus", 10.0, 30.0, -30.0, 13.9)) // right of the median, closing 30 > 13.9 + 3
        assertEquals("bus_rear_y12_p12", RoadCam.sprite(1, "bus", 10.0, 30.0, -15.0, 13.9)) // not clearly oncoming
        assertEquals("truck_rear_y0_p12", RoadCam.sprite(1, "truck", 0.0, 30.0, -30.0, 0.0)) // our side: never front
    }

    // ---- Road View gates ----

    @Test fun selfTestP95AndJankGuard() {
        assertTrue(JankGuard.selfTestOk(DoubleArray(100) { if (it < 4) 20.0 else 5.0 }))
        assertFalse(JankGuard.selfTestOk(DoubleArray(100) { if (it < 6) 20.0 else 5.0 }))
        assertFalse(JankGuard.selfTestOk(DoubleArray(10) { 1.0 })) // too few frames to say
        val g = JankGuard(25.0)
        var tripped = false
        repeat(3696) { tripped = g.frame(if (it < 36) 40.0 else 16.0) || tripped } // judged at 60 s drawn: 36 of 3696 slow
        assertFalse(tripped); assertEquals(0.97, g.pct, 0.01)
        repeat(3690) { tripped = g.frame(if (it < 40) 40.0 else 16.0) || tripped } // 40 of 3690: over 1%
        assertTrue(tripped); assertEquals(1.08, g.pct, 0.01)
        // A few frames now and then (hidden, idle or parked between): only the drawing time counts toward the minute.
        val h = JankGuard(25.0)
        repeat(120) { assertFalse(h.frame(if (it < 2) 40.0 else 16.7)) } // 2 s drawn, 1.7% slow so far: not judged yet
        assertEquals(-1.0, h.pct, 0.0)
        var t2 = false
        repeat(3600) { t2 = h.frame(16.7) || t2 }
        assertFalse(t2); assertTrue(h.pct in 0.0..1.0)
    }

    @Test fun visionLiveSelfTestLine() {
        assertTrue(VisionSelfTest.ok(29.5, 90.0, udp = true, tcpLogged = false))
        assertTrue(VisionSelfTest.ok(25.0, 140.0, udp = false, tcpLogged = true))
        assertFalse(VisionSelfTest.ok(19.0, 90.0, true, false))
        assertFalse(VisionSelfTest.ok(30.0, 150.0, true, false))
        assertFalse(VisionSelfTest.ok(30.0, -1.0, true, false)) // never measured
        assertFalse(VisionSelfTest.ok(30.0, 90.0, udp = false, tcpLogged = false))
    }
}
