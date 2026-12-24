package com.iamuvin.copilot.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.1 A2, A4, A5: the ring buffer, the clip window, eviction, the sidecar. */
class DashcamTest {
    private val s = 1_000_000L // 1 s in µs
    private val frameUs = s / 30

    /** [secs] of 30 fps, a keyframe every second, [bytes] each, from [fromUs]. */
    private fun feed(ring: DashRing, secs: Int, bytes: Int = 100, fromUs: Long = 0L) {
        for (sec in 0 until secs) for (j in 0 until 30) ring.add(Sample(ByteArray(bytes), fromUs + sec * s + j * frameUs, j == 0))
    }

    @Test fun ringKeepsTheLast45sAndCutsOnKeyframes() {
        val r = DashRing()
        feed(r, 60)
        // Newest pts 59 s + 29 frames; the front GOP goes only while the rest still covers 45 s, so 46 GOPs are held.
        assertEquals(14 * s, r.firstUs)
        assertEquals(46 * 30, r.size)
        assertTrue(r.since(0).first().key)
        assertEquals(46L * 30 * 100, r.bytes)
    }

    @Test fun ringStartsOnAKeyframeAndNeverDropsTheNewestGop() {
        val r = DashRing()
        r.add(Sample(ByteArray(10), 0, false)) // before any keyframe: useless to a muxer
        assertEquals(0, r.size)
        val tiny = DashRing(capBytes = 50)
        tiny.add(Sample(ByteArray(40), 0, true)); tiny.add(Sample(ByteArray(40), frameUs, false))
        assertEquals(2, tiny.size) // over the cap, but it is the only GOP
        tiny.add(Sample(ByteArray(40), 2 * frameUs, true))
        assertEquals(1, tiny.size) // the older GOP went whole
        assertEquals(2 * frameUs, tiny.firstUs)
    }

    @Test fun byteCapDropsWholeGopsEarly() {
        val r = DashRing(capBytes = 10L * 30 * 100) // 10 s worth
        feed(r, 30)
        assertEquals(10 * 30, r.size)
        assertEquals(20 * s, r.firstUs)
        assertTrue(r.bytes <= 10L * 30 * 100)
    }

    @Test fun clipStartsOnTheKeyframeAtLeast30sBefore() {
        val r = DashRing()
        feed(r, 45)
        val c = ClipWindow.open(r, 40 * s + s / 2)!! // trigger at 40.5 s: 10.5 s is the cut, keyframe 10 s
        assertEquals(10 * s, c.startUs)
        assertEquals(55 * s + s / 2, c.endUs)
        assertTrue(r.since(c.startUs).first().key)
        // Younger ring than 30 s: the oldest keyframe.
        val young = DashRing(); feed(young, 5, fromUs = 100 * s)
        assertEquals(100 * s, ClipWindow.open(young, 104 * s)!!.startUs)
        assertNull(ClipWindow.open(DashRing(), 10 * s))
    }

    @Test fun takesSamplesUntilTheEnd() {
        val c = ClipWindow(10 * s, 55 * s)
        assertTrue(c.takes(Sample(ByteArray(1), 10 * s, true)))
        assertTrue(c.takes(Sample(ByteArray(1), 55 * s, false)))
        assertFalse(c.takes(Sample(ByteArray(1), 55 * s + 1, false)))
        assertFalse(c.done(55 * s)); assertTrue(c.done(55 * s + 1))
    }

    @Test fun aSecondTriggerExtendsTheOpenClip() {
        val c = ClipWindow(10 * s, 55 * s) // a trigger at 40 s
        assertTrue(c.extend(50 * s))
        assertEquals(65 * s, c.endUs)
        assertTrue(c.extend(52 * s)) // a third, still inside: 52 + 15
        assertEquals(67 * s, c.endUs)
        assertFalse(c.extend(68 * s)) // after the end: a new clip
        assertFalse(c.extend(9 * s))
        assertEquals(67 * s, c.endUs)
    }

    @Test fun clipCappedAt90s() {
        val c = ClipWindow(10 * s, 55 * s)
        for (t in listOf(50, 64, 78, 92)) assertTrue(c.extend(t * s))
        assertEquals(100 * s, c.endUs) // 10 + 90, not 92 + 15
        assertTrue(c.extend(100 * s))
        assertEquals(100 * s, c.endUs)
        assertFalse(c.extend(100 * s + 1))
        val late = ClipWindow(0, 80 * s)
        assertTrue(late.extend(70 * s))
        assertEquals(85 * s, late.endUs)
    }

    @Test fun evictsOldestUnstarredFirstAndNeverStarred() {
        val gb = 1_000_000_000L
        val clips = listOf(
            ClipFile("a", gb, 1, starred = true),
            ClipFile("b", gb, 2, starred = false),
            ClipFile("c", gb, 3, starred = false),
            ClipFile("d", gb, 4, starred = false),
            ClipFile("e", gb, 5, starred = false),
        )
        assertEquals(listOf("b"), ClipStore.evict(clips).map { it.name }) // 5 GB → 4 GB
        assertEquals(emptyList<String>(), ClipStore.evict(clips.take(4)).map { it.name })
        // Shuffled input: still by age.
        assertEquals(listOf("b", "c"), ClipStore.evict(clips.reversed(), capBytes = 3 * gb).map { it.name })
        // Only starred left over the cap: nothing more goes.
        assertEquals(listOf("b", "c", "d", "e"), ClipStore.evict(clips, capBytes = 0).map { it.name })
    }

    @Test fun evictsBeyond200Clips() {
        val clips = (1..205).map { ClipFile("c$it", 10, it.toLong(), starred = it == 1) }
        assertEquals((2..6).map { "c$it" }, ClipStore.evict(clips).map { it.name })
    }

    @Test fun sidecarShape() {
        val fixes = listOf(
            Sidecar.Fix(1_000_400, 6.9271234, 79.8612344, 42.06),
            Sidecar.Fix(1_000_900, 6.9271300, 79.8612400, 42.5), // same second: dropped
            Sidecar.Fix(1_001_000, 6.9272, 79.8613, 43.0),
            Sidecar.Fix(1_002_000, Double.NaN, 79.8613, 43.0), // no place: dropped
        )
        val j = Sidecar.json(listOf("brake" to 1_000_500L, "captain" to 1_010_000L), fixes)
        @Suppress("UNCHECKED_CAST") val m = TestJson.parse(j) as Map<String, Any?>
        assertEquals(listOf("trigger", "time", "extended", "gps"), m.keys.toList())
        assertEquals("brake", m["trigger"])
        assertEquals("1000500", (m["time"] as Num).text)
        @Suppress("UNCHECKED_CAST") val ext = m["extended"] as List<Map<String, Any?>>
        assertEquals("captain", ext.single()["trigger"])
        @Suppress("UNCHECKED_CAST") val gps = m["gps"] as List<Map<String, Any?>>
        assertEquals(2, gps.size)
        assertEquals(listOf("t", "lat", "lon", "kmh"), gps[0].keys.toList())
        assertEquals("6.927123", (gps[0]["lat"] as Num).text)
        assertEquals("42.1", (gps[0]["kmh"] as Num).text)
        assertEquals("1001000", (gps[1]["t"] as Num).text)
        assertEquals("{\"trigger\":\"button\",\"time\":5,\"extended\":[],\"gps\":[]}", Sidecar.json(listOf("button" to 5L), emptyList()))
    }
}
