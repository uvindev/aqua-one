package com.iamuvin.copilot.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.0.0 final Pixel Vision: labels, distance, tracker ids, objs line, frame pacing, the hot alert. */
class VisionTest {
    private val f = 1000.0 // focalPx
    private val w = 1280f
    // A box centred at [cx] (pixels from the left), [bw] wide, from y 300 to 400.
    private fun box(cx: Float, bw: Float, label: String = "car") = Box(label, cx - bw / 2, 300f, cx + bw / 2, 400f)

    @Test fun labelsAreTheModelsAndMapToWireK() {
        // EfficientDet-Lite0's labels.txt (in the .tflite, 2026-12-22): these seven lines exist there, spelt so.
        assertEquals(setOf("car", "bus", "truck", "motorcycle", "bicycle", "person", "traffic light"), Vision.LABELS.toSet())
        assertEquals(listOf("car", "bus", "truck", "moto", "bike", "person", "light"), Vision.LABELS.map { Vision.k(it) })
        assertNull(Vision.k("dog"))
        assertTrue(Tracker().feed(0, listOf(box(640f, 100f, "dog")), f, w).isEmpty()) // a class we don't send is never tracked
    }

    @Test fun focalFromLensAndSensorEitherOrientation() {
        assertEquals(640.0, Vision.focalPx(4f, 8f, 1280, 720), 1e-9)
        assertEquals(640.0, Vision.focalPx(4f, 8f, 720, 1280), 1e-9) // upright portrait: the long side is still the sensor width
        assertTrue(Vision.focalPx(null, 8f, 1280, 720).isNaN())
        assertTrue(Vision.focalPx(4f, 0f, 1280, 720).isNaN())
    }

    @Test fun distanceBearingLane() {
        val o = Tracker().feed(0, listOf(box(640f, 100f)), f, w).single()
        assertEquals(18.0, o.d, 1e-9) // 1000 × 1.8 / 100
        assertEquals(0.0, o.x, 1e-9)
        assertEquals(0, o.lane)
        val r = Tracker().feed(0, listOf(box(940f, 100f)), f, w).single() // 300 px right of centre
        assertEquals(5.4, r.x, 1e-9) // 18 × tan(atan(0.3))
        assertEquals(2, r.lane) // round(5.4 / 3.5)
        val p = Tracker().feed(0, listOf(box(340f, 50f, "person")), f, w).single()
        assertEquals(10.0, p.d, 1e-9) // 1000 × 0.5 / 50
        assertEquals(-3.0, p.x, 1e-9) // left is minus
        assertEquals(-1, p.lane)
    }

    @Test fun idsStayWhileMatchedNewOnesOtherwise() {
        val t = Tracker()
        val a = t.feed(0, listOf(box(400f, 100f), box(900f, 100f)), f, w)
        val ids = a.map { it.id }.toSet()
        assertEquals(2, ids.size)
        val b = t.feed(66, listOf(box(410f, 104f), box(890f, 98f)), f, w) // both moved a little
        assertEquals(ids, b.map { it.id }.toSet())
        val c = t.feed(133, listOf(box(410f, 104f), box(200f, 60f)), f, w) // one gone, one new
        assertTrue(c.any { it.id in ids })
        assertTrue(c.any { it.id !in ids })
    }

    @Test fun greedyTakesTheBestPairFirst() {
        val t = Tracker()
        val first = t.feed(0, listOf(box(600f, 200f), box(700f, 200f)), f, w).associate { it.cx to it.id }
        // Each new box overlaps both tracks; each must keep the track it overlaps most.
        val next = t.feed(66, listOf(box(605f, 200f), box(695f, 200f)), f, w).associate { it.cx to it.id }
        assertEquals(first[600f], next[605f])
        assertEquals(first[700f], next[695f])
    }

    @Test fun classBlindSoAFlickerKeepsTheId() {
        val t = Tracker()
        val id = t.feed(0, listOf(box(640f, 100f, "car")), f, w).single().id
        val o = t.feed(66, listOf(box(640f, 100f, "truck")), f, w).single()
        assertEquals(id, o.id)
        assertEquals("truck", o.k)
        assertEquals(25.0, o.d, 1e-9) // the truck's width now
        assertEquals(0.0, t.feed(600, listOf(box(640f, 100f, "truck")), f, w).single().v, 1e-9) // not −14 m/s from 18 → 25
        assertEquals(0.0, t.feed(700, listOf(box(640f, 100f, "car")), f, w).single().v, 1e-9) // nor back
    }

    @Test fun lowOverlapIsANewObject() {
        val t = Tracker()
        val id = t.feed(0, listOf(box(640f, 100f)), f, w).single().id
        assertTrue(t.feed(66, listOf(box(720f, 100f)), f, w).single().id != id) // IoU 20/180 < 0.3
    }

    @Test fun droppedAfterOneSecondUnseen() {
        val t = Tracker()
        val id = t.feed(0, listOf(box(640f, 100f)), f, w).single().id
        assertTrue(t.feed(500, emptyList(), f, w).isEmpty()) // unseen frames send nothing for it
        assertEquals(id, t.feed(999, listOf(box(640f, 100f)), f, w).single().id) // 999 ms unseen: still the same object
        assertTrue(t.feed(1999, listOf(box(640f, 100f)), f, w).single().id != id) // 1000 ms unseen: dropped, a new id
    }

    @Test fun closingSpeedOverHalfASecond() {
        val t = Tracker()
        assertEquals(0.0, t.feed(0, listOf(box(640f, 100f)), f, w).single().v, 1e-9) // d 18
        assertEquals(0.0, t.feed(250, listOf(box(640f, 110f)), f, w).single().v, 1e-9) // no sample 0.5 s old yet
        assertEquals(6.0, t.feed(500, listOf(box(640f, 120f)), f, w).single().v, 1e-9) // (18 − 15) / 0.5
        // At 600: the newest sample at least 0.5 s old is t = 0 (d 18): (18 − 12) / 0.6.
        assertEquals(10.0, t.feed(600, listOf(box(640f, 150f)), f, w).single().v, 1e-9)
        // Pulling away is negative: d 12 → 18 over the 0.5 s to 1100 (the 600 sample is the newest one 0.5 s old).
        assertEquals(-12.0, t.feed(1100, listOf(box(640f, 100f)), f, w).single().v, 1e-9)
    }

    @Test fun objsLineNearestFirstAtMostTwelveNoLane() {
        val t = Tracker()
        // 15 cars side by side, narrowest (farthest) on the left: 30..58 px wide.
        val seen = t.feed(7, (0 until 15).map { box(40f + it * 82f, 30f + it * 2f) }, f, w)
        val line = Vision.objsLine(42, seen)
        assertTrue(line.startsWith("{\"t\":\"objs\",\"ts\":42,\"o\":[{\"id\":15,\"k\":\"car\",\"d\":31.0,"))
        assertTrue(line.endsWith("}]}\n"))
        assertEquals(12, Regex("\"id\":").findAll(line).count())
        assertFalse(line.contains("lane"))
        val ds = Regex("\"d\":([0-9.]+)").findAll(line).map { it.groupValues[1].toDouble() }.toList()
        assertEquals(ds.sorted(), ds)
        assertTrue(Regex("[\\[{]").findAll(line).count() <= 32) // Wire.shallow's limit on the car
    }

    @Test fun objsLineExactAndEmpty() {
        val o = Tracker().feed(0, listOf(box(940f, 100f, "motorcycle")), f, w).single()
        assertEquals("{\"t\":\"objs\",\"ts\":9,\"o\":[{\"id\":1,\"k\":\"moto\",\"d\":8.0,\"x\":2.4,\"v\":0.0}]}\n", Vision.objsLine(9, listOf(o)))
        assertEquals("{\"t\":\"objs\",\"ts\":9,\"o\":[]}\n", Vision.objsLine(9, emptyList()))
        // No focal length: no distance, so the object is left out rather than sent as null.
        assertEquals("{\"t\":\"objs\",\"ts\":9,\"o\":[]}\n", Vision.objsLine(9, Tracker().feed(0, listOf(box(640f, 100f)), Double.NaN, w)))
    }

    // Frames of a [fps] camera over [ms]; how many the pace lets through.
    private fun paced(fps: Int, gap: Long, ms: Long = 3000): Int {
        val p = Pace()
        return (0 until (ms * fps / 1000).toInt()).count { p.due(Math.round(it * 1000.0 / fps), gap) }
    }

    @Test fun paceHoldsTheRateWhateverTheCamera() {
        assertEquals(30, paced(15, 100)) // 10 Hz from a 15 fps camera, not every other frame's 22
        assertEquals(30, paced(30, 100))
        assertTrue(paced(15, 67) in 44..45) // 15 Hz: nearly every frame
        assertTrue(paced(30, 67) in 44..45)
        val p = Pace()
        assertTrue(p.due(0, 67))
        assertFalse(p.due(30, 67))
        assertTrue(p.due(5000, 67)) // after a gap the schedule restarts
        assertFalse(p.due(5060, 67))
        assertTrue(p.due(5067, 67))
    }

    @Test fun hotOncePerSevereSpell() {
        val h = Hot()
        assertFalse(h.feed(Thermal.MODERATE, true))
        assertTrue(h.feed(Thermal.SEVERE, true))
        assertFalse(h.feed(Thermal.SEVERE, true))
        assertFalse(h.feed(Thermal.CRITICAL, true))
        assertFalse(h.feed(Thermal.MODERATE, true)) // cooler: re-armed, nothing said
        assertTrue(h.feed(Thermal.SEVERE, true))
        val n = Hot()
        assertFalse(n.feed(Thermal.SEVERE, false)) // Vision not wanted: no line
        assertTrue(n.feed(Thermal.SEVERE, true)) // wanted while still hot (plugged in, switch on): said then
    }
}
