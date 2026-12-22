package com.iamuvin.copilot

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

/** 1.0.0 final Part 4, car side: objs on the car's clock, Captain Live, live view framing, decoder choice. */
class Vision10Test {
    private fun car(id: Int, d: Double, x: Double = 0.0, k: String = "car") = Obj(id, k, d, x, 0.0)

    @Test fun offsetConvertsPixelTimeAndUnsyncedIsNeverUsed() {
        val v = VisionTrack()
        v.feed(ts = 50_100, offsetMs = 50_000, synced = false, o = listOf(car(1, 10.0)), now = 100)
        assertTrue(v.at(100).isEmpty()) // no pong yet: no offset, nothing used
        v.feed(ts = 50_100, offsetMs = 50_000, synced = true, o = listOf(car(1, 10.0)), now = 120) // car time 100
        assertEquals(1, v.at(120).size)
        assertEquals(1, v.at(400).size) // 300 ms old: still fresh
        assertTrue(v.at(401).isEmpty()) // older than 300 ms: never used
    }

    @Test fun aFrameFromTheFutureIsABadClock() {
        val v = VisionTrack()
        v.feed(ts = 1_040, offsetMs = 1_000, synced = true, o = listOf(car(1, 10.0)), now = 0) // 40 ms ahead: jitter, now
        assertEquals(10.0, v.at(0).single().d, 1e-9)
        v.feed(ts = 1_200, offsetMs = 1_000, synced = true, o = listOf(car(2, 5.0)), now = 0) // 200 ms ahead
        assertEquals(listOf(1), v.at(0).map { it.id })
    }

    @Test fun interpolatesAlongTheLastTwoFrames() {
        val v = VisionTrack()
        v.feed(1000, 0, true, listOf(car(7, 20.0, x = 1.0)), 1000)
        v.feed(1100, 0, true, listOf(car(7, 19.0, x = 0.5)), 1100) // 10 m/s nearer, 5 m/s left
        val o = v.at(1150).single()
        assertEquals(18.5, o.d, 1e-9); assertEquals(0.25, o.x, 1e-9)
        v.feed(1050, 0, true, listOf(car(7, 99.0)), 1150) // an older frame changes nothing
        assertEquals(18.5, v.at(1150).single().d, 1e-9)
        v.feed(1200, 0, true, listOf(car(8, 3.0, k = "boat"), car(9, Double.NaN)), 1200) // unknown class, NaN: dropped
        assertEquals(listOf(7), v.at(1200).map { it.id })
    }

    @Test fun atMostTwelveNearestFirst() {
        val v = VisionTrack()
        v.feed(0, 0, true, (1..15).map { car(it, 100.0 - it) }, 0)
        val o = v.at(0)
        assertEquals(12, o.size); assertEquals(88.0, o.first().d, 1e-9) // the first 12 sent, nearest first
    }

    @Test fun visionPausedAfterHalfASecondWithoutObjs() {
        val v = VisionTrack()
        assertFalse(v.paused(10_000)) // none yet this session: not paused, just not running
        v.feed(0, 0, true, emptyList(), 1000) // a clear road
        assertFalse(v.paused(1500)); assertTrue(v.paused(1501))
        v.reset(); assertFalse(v.paused(5000))
    }

    @Test fun gapUnderOneSecondForFiveSeconds() {
        val c = CaptainLive()
        // 36 km/h = 10 m/s, 8 m ahead in our lane = 0.8 s
        for (t in 0L..4_900L step 100) assertTrue(c.feed(t, listOf(car(1, 8.0, x = 1.0)), 36.0, false).isEmpty())
        assertEquals(listOf(CaptainLive.GAP), c.feed(5_000, listOf(car(1, 8.0)), 36.0, false).map { it.text })
        for (t in 5_100L..9_000L step 100) assertTrue(c.feed(t, listOf(car(1, 8.0)), 36.0, false).isEmpty()) // once per event
    }

    @Test fun gapRestartsOnALapseAndOutsideTheLane() {
        val c = CaptainLive()
        for (t in 0L..3_000L step 100) c.feed(t, listOf(car(1, 8.0)), 36.0, false)
        for (t in 3_500L..7_900L step 100) assertTrue(c.feed(t, listOf(car(1, 8.0)), 36.0, false).isEmpty()) // 500 ms without objs: the 5 s start again
        for (t in 0L..6_000L step 100) assertTrue(CaptainLive().feed(t, listOf(car(1, 8.0, x = 2.0)), 36.0, false).isEmpty())
        val l = CaptainLive() // a traffic light in the lane is no car
        for (t in 0L..6_000L step 100) assertTrue(l.feed(t, listOf(car(1, 8.0, k = "light")), 36.0, false).isEmpty())
    }

    @Test fun gapReArmsWhenClearButNotWithinThirtySeconds() {
        val c = CaptainLive()
        var said = 0
        fun run(from: Long, to: Long, d: Double) { for (t in from..to step 100) said += c.feed(t, listOf(car(1, d)), 36.0, false).size }
        run(0, 5_000, 8.0); assertEquals(1, said)
        run(5_100, 6_000, 30.0) // 3 s: clear, re-armed
        run(6_100, 20_000, 8.0); assertEquals(1, said) // a new event inside 30 s: silent
        run(20_100, 34_900, 8.0); assertEquals(1, said)
        run(35_000, 35_000, 8.0); assertEquals(2, said) // the same event, once 30 s have passed since the last
    }

    @Test fun carAheadPullsAwayWhileStopped() {
        val c = CaptainLive()
        val out = mutableListOf<CaptainLive.Line>()
        for (t in 0L..3_000L step 100) out += c.feed(t, listOf(car(4, 5.0)), 0.0, false) // stopped 3 s, the car still
        assertTrue(out.isEmpty())
        for (t in 3_100L..4_500L step 100) out += c.feed(t, listOf(car(4, 5.0 + (t - 3_000) / 400.0)), 0.0, false) // 2.5 m/s away
        assertEquals(listOf(CaptainLive.PULL), out.map { it.text }); assertFalse(out.single().safety)
        val p = CaptainLive() // a person walking away isn't the car ahead
        assertTrue((0L..6_000L step 100).flatMap { t -> p.feed(t, listOf(car(4, 5.0 + t / 400.0, k = "person")), 0.0, false) }.isEmpty())
        val m = CaptainLive() // moving: not this rule
        assertTrue((0L..6_000L step 100).flatMap { t -> m.feed(t, listOf(car(4, 20.0 + t / 400.0)), 30.0, false) }.isEmpty())
    }

    @Test fun chatIsSilentInACallSafetyIsNot() {
        val c = CaptainLive()
        val out = mutableListOf<CaptainLive.Line>()
        for (t in 0L..4_500L step 100) out += c.feed(t, listOf(car(4, if (t <= 3_000) 5.0 else 5.0 + (t - 3_000) / 400.0)), 0.0, true)
        assertTrue(out.isEmpty())
        out += c.feed(4_600, listOf(car(4, 9.0)), 0.0, false) // the call ended, still pulling away: said now
        assertEquals(listOf(CaptainLive.PULL), out.map { it.text })
        val b = CaptainLive()
        assertEquals(listOf(CaptainLive.BIKE), b.feed(0, listOf(car(2, 10.0, x = 4.0, k = "bike")), 30.0, true).map { it.text })
    }

    @Test fun bikeAndPersonCloseByWhileMoving() {
        val c = CaptainLive()
        assertTrue(c.feed(0, listOf(car(2, 10.0, x = 4.0, k = "bike")), 3.0, false).isEmpty()) // not moving
        assertTrue(c.feed(100, listOf(car(2, 16.0, k = "bike"), car(3, 10.0, x = 6.0, k = "person"), car(5, 5.0, k = "moto")), 30.0, false).isEmpty())
        val l = c.feed(200, listOf(car(2, 14.0, k = "bike"), car(3, 10.0, x = -5.0, k = "person")), 30.0, false)
        assertEquals(listOf(CaptainLive.BIKE, CaptainLive.PERSON), l.map { it.text }); assertTrue(l.all { it.safety })
        assertTrue(c.feed(300, listOf(car(2, 12.0, k = "bike")), 30.0, false).isEmpty()) // once per event
    }

    // LINK.md test vectors: secret 32 × 0xa5, nCar 16 × 0x00, nPixel 16 × 0x11.
    private val secret = ByteArray(32) { 0xa5.toByte() }
    private val nCar = ByteArray(16)
    private val nPixel = ByteArray(16) { 0x11 }
    private val k = PixelLink.sessionKey(secret, nCar, nPixel, VideoWire.LABEL)
    private val vector = PixelLink.unhex("0000002a222222222222222222222222afe813a099e50232a03e905b943410afe0b55f6d159d4291e62120c7fc60")

    @Test fun videoKeyAndFrameVectors() {
        assertEquals("5c2a5d64ace3c8de5331fe4ba871a6350de26c6c1515a4efb9786d80ffd81b0d", PixelLink.hex(k))
        assertEquals("0de620b96fc2330224486297726bd57370f750c59babe5383b1402191dc25af7", PixelLink.hex(PixelLink.sessionKey(secret, nCar, nPixel)))
        val payload = PixelLink.unhex("0000000167")
        assertArrayEquals(vector, VideoWire.seal(k, PixelLink.FROM_PIXEL, 1, VideoWire.CONFIG, 1000, payload, ByteArray(12) { 0x22 }))
        val f = VideoWire.read(ByteArrayInputStream(vector), k, PixelLink.FROM_PIXEL, 1)
        assertEquals(VideoWire.CONFIG, f.type); assertEquals(1000L, f.ptsUs); assertArrayEquals(payload, f.payload)
    }

    @Test fun videoFramingRefusesWrongCounterDirectionAndLength() {
        fun fails(b: ByteArray, dir: Byte = PixelLink.FROM_PIXEL, ctr: Long = 1) =
            try { VideoWire.read(ByteArrayInputStream(b), k, dir, ctr); false } catch (e: IOException) { true }
        assertTrue(fails(vector, ctr = 2)); assertTrue(fails(vector, dir = PixelLink.TO_PIXEL))
        assertTrue(fails(vector.copyOf(vector.size - 1))) // cut short
        assertTrue(fails(byteArrayOf(0, 8, 0, 1))) // 524,289: refused before any body is read
        assertTrue(fails(byteArrayOf(0, 0, 0, 36) + ByteArray(36))) // under 12 + 9 + 16
        val req = VideoWire.seal(k, PixelLink.TO_PIXEL, 1, VideoWire.KEY_REQUEST, 0, ByteArray(0), ByteArray(12) { 7 })
        assertEquals(4 + VideoWire.MIN, req.size) // the keyframe request: empty payload, the shortest frame
        assertEquals(VideoWire.KEY_REQUEST, VideoWire.read(ByteArrayInputStream(req), k, PixelLink.TO_PIXEL, 1).type)
    }

    @Test fun decoderFallback() {
        val hw = Decoders.Dec("c2.rk.avc.decoder", hw = true, lowLatency = false)
        val sw = Decoders.Dec("c2.android.avc.decoder", hw = false, lowLatency = false)
        val hwLow = Decoders.Dec("c2.vendor.avc.low", hw = true, lowLatency = true)
        assertEquals(listOf(hw, sw), Decoders.order(listOf(sw, hw))) // hardware first, software as the fallback
        assertEquals(listOf(sw), Decoders.order(listOf(sw))) // no hardware decoder: software, no low latency
        assertFalse(Decoders.order(listOf(sw)).first().lowLatency)
        assertEquals(hwLow, Decoders.order(listOf(hw, sw, hwLow)).first())
        assertTrue(Decoders.order(emptyList()).isEmpty())
    }
}
