package com.iamuvin.copilot.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.1 H, the Pixel side: np and npa lines, the track id, cuts, chunking, and mc. */
class NowPlayingTest {
    @Suppress("UNCHECKED_CAST")
    private fun obj(line: String) = TestJson.parse(line.removeSuffix("\n")) as Map<String, Any?>

    @Test fun tidIsEightHexFromAppTitleArtistAndDuration() {
        val a = NowPlaying.tid("Spotify", "Song", "Artist", 200_000)
        assertTrue(Regex("^[0-9a-f]{8}$").matches(a))
        assertEquals(a, NowPlaying.tid("Spotify", "Song", "Artist", 200_000))
        assertNotEquals(a, NowPlaying.tid("YouTube Music", "Song", "Artist", 200_000))
        assertNotEquals(a, NowPlaying.tid("Spotify", "Song 2", "Artist", 200_000))
        assertNotEquals(a, NowPlaying.tid("Spotify", "Song", "Other", 200_000))
        assertNotEquals(a, NowPlaying.tid("Spotify", "Song", "Artist", 201_000))
        // The separator keeps "ab"+"c" apart from "a"+"bc".
        assertNotEquals(NowPlaying.tid("a", "bc", "", 0), NowPlaying.tid("ab", "c", "", 0))
    }

    @Test fun cutsAre40And120And80CodePointsWithBracketsReplaced() {
        val n = NowPlaying.of("A".repeat(50), "T".repeat(130), "R".repeat(90), 1000, 10, "play")
        assertEquals(40, n.app.length); assertEquals(120, n.ti.length); assertEquals(80, n.ar.length)
        assertEquals("Song (Live) (2024)", NowPlaying.cut("Song [Live] {2024}", 120))
        assertEquals("a b", NowPlaying.cut("a\nb", 10)) // no control characters
        // An emoji is one code point: never split in half.
        val emoji = "🎵".repeat(45)
        val cut = NowPlaying.cut(emoji, 40)
        assertEquals(40, cut.codePointCount(0, cut.length))
        assertFalse(Character.isHighSurrogate(cut.last()))
    }

    @Test fun npLineHasExactlyTheFields() {
        val n = NowPlaying.of("Spotify", "Song [x]", "Artist {y}", 200_000, 61_000, "play")
        val o = obj(NowPlaying.line(n, 3))
        assertEquals(listOf("t", "app", "ti", "ar", "dur", "pos", "st", "tid", "art"), o.keys.toList())
        assertEquals("np", o["t"]); assertEquals("Spotify", o["app"]); assertEquals("Song (x)", o["ti"]); assertEquals("Artist (y)", o["ar"])
        assertEquals("200000", (o["dur"] as Num).text); assertEquals("61000", (o["pos"] as Num).text)
        assertEquals("play", o["st"]); assertEquals(n.tid, o["tid"]); assertEquals("3", (o["art"] as Num).text)
        assertTrue(Wire.shallow(NowPlaying.line(n, 3)))
    }

    @Test fun noneHasEmptyFields() {
        val o = obj(NowPlaying.line(NowPlaying.of("Spotify", "Song", "Artist", 1, 1, "none"), 0))
        assertEquals("none", o["st"]); assertEquals("", o["app"]); assertEquals("", o["ti"]); assertEquals("", o["ar"]); assertEquals("", o["tid"])
        assertEquals("0", (o["art"] as Num).text)
    }

    @Test fun stateMapping() {
        assertEquals("play", NowPlaying.st(3)); assertEquals("pause", NowPlaying.st(2))
        for (s in listOf(6, 8, 9, 10, 11)) assertEquals("buf", NowPlaying.st(s))
        for (s in listOf(0, 1, 7)) assertEquals("none", NowPlaying.st(s))
    }

    @Test fun positionMovesOnOnlyWhilePlaying() {
        assertEquals(15_000L, NowPlaying.pos(10_000, 1_000, 1f, true, 6_000))
        assertEquals(10_000L, NowPlaying.pos(10_000, 1_000, 1f, false, 6_000))
        assertEquals(20_000L, NowPlaying.pos(10_000, 1_000, 2f, true, 6_000))
    }

    @Test fun sendsOnTrackStateOrJumpOnly() {
        val a = NowPlaying.of("S", "One", "X", 300_000, 10_000, "play")
        assertTrue(NowPlaying.changed(null, 0, a, 0))
        // 4 s later, 4 s on: the same, nothing to send.
        assertFalse(NowPlaying.changed(a, 1_000, a.copy(pos = 14_000), 5_000))
        // A seek: far from where it should be.
        assertTrue(NowPlaying.changed(a, 1_000, a.copy(pos = 100_000), 5_000))
        assertTrue(NowPlaying.changed(a, 1_000, a.copy(st = "pause"), 1_500))
        assertTrue(NowPlaying.changed(a, 1_000, NowPlaying.of("S", "Two", "X", 300_000, 0, "play"), 1_500))
        assertTrue(NowPlaying.changed(a, 1_000, NowPlaying.NONE, 1_500))
        assertFalse(NowPlaying.changed(NowPlaying.NONE, 1_000, NowPlaying.NONE, 9_000))
        // Paused: the position should stay put.
        val p = a.copy(st = "pause")
        assertFalse(NowPlaying.changed(p, 1_000, p, 60_000))
    }

    @Test fun coverOnlyOnTrackChange() {
        val a = NowPlaying.of("S", "One", "X", 300_000, 0, "play")
        assertTrue(NowPlaying.withArt(null, a)) // link up
        assertFalse(NowPlaying.withArt(a, a.copy(st = "pause", pos = 5_000))) // same track
        assertFalse(NowPlaying.withArt(a, a.copy(pos = 100_000))) // a seek
        assertTrue(NowPlaying.withArt(a, NowPlaying.of("S", "Two", "X", 300_000, 0, "play")))
        assertFalse(NowPlaying.withArt(a, NowPlaying.NONE))
        assertTrue(NowPlaying.withArt(NowPlaying.NONE, a)) // back from nothing playing
    }

    @Test fun atMostTwoASecond() {
        assertEquals(0L, NowPlaying.wait(0, 5_000))
        assertEquals(300L, NowPlaying.wait(5_000, 5_200))
        assertEquals(0L, NowPlaying.wait(5_000, 5_600))
    }

    @Test fun coverChunksFitSixteenAndEachLineFitsTheCap() {
        assertNull(NowPlaying.chunks(""))
        assertNull(NowPlaying.chunks("A".repeat(16 * 2400 + 1)))
        val c = NowPlaying.chunks("A".repeat(16 * 2400))!!
        assertEquals(16, c.size)
        assertTrue(c.all { it.length == 2400 })
        assertEquals(3, NowPlaying.chunks("A".repeat(2 * 2400 + 1))!!.size)
        // Sealing grows a line by a third: the npa line still fits Wire.MAX_LINE with room for the seal's header.
        val tid = NowPlaying.tid("a", "b", "c", 1)
        val line = NowPlaying.npa(tid, 15, 16, c[15])
        assertTrue(line.length * 4 / 3 + 64 < Wire.MAX_LINE)
        val o = obj(line)
        assertEquals(listOf("t", "tid", "i", "n", "d"), o.keys.toList())
        assertEquals("npa", o["t"]); assertEquals(tid, o["tid"]); assertEquals("15", (o["i"] as Num).text); assertEquals("16", (o["n"] as Num).text)
    }

    @Test fun coverScaledTo256OnTheLongSide() {
        assertEquals(256 to 144, NowPlaying.scaled(1920, 1080))
        assertEquals(144 to 256, NowPlaying.scaled(540, 960))
        assertEquals(200 to 100, NowPlaying.scaled(200, 100)) // never up
    }

    @Test fun mcMapping() {
        for (a in listOf("play", "pause", "next", "previous")) assertEquals(a, NowPlaying.mc(a, -1))
        assertEquals("seek", NowPlaying.mc("seek", 90_000))
        assertNull(NowPlaying.mc("seek", -1)) // a seek needs its position
        assertNull(NowPlaying.mc("toggle", -1))
        assertNull(NowPlaying.mc("stop", 0))
    }

    @Test fun mcIsACommandAndAResentCidRunsOnce() {
        assertTrue("mc" in CidSet.COMMANDS)
        assertTrue("media" in CidSet.COMMANDS) // kept for Telegram and the Mini App
        val cids = CidSet()
        val cid = "0123456789abcdef"
        assertTrue(CidSet.CID.matches(cid))
        var runs = 0
        repeat(3) { if (!cids.seen(cid)) runs++ } // the car resends until it has the ack
        assertEquals(1, runs)
        assertFalse(cids.seen("fedcba9876543210"))
    }

    /** 1.1.5 blend: down to about 35%, never to 0, one step at a time each way. */
    @Test fun blendFade() {
        assertEquals(5, Blend.low(15)); assertEquals(1, Blend.low(2)); assertEquals(1, Blend.low(1)); assertEquals(0, Blend.low(0))
        assertEquals(listOf(14, 13, 12, 11, 10, 9, 8, 7, 6, 5), Blend.steps(15, 5))
        assertEquals(listOf(6, 7, 8), Blend.steps(5, 8))
        assertEquals(emptyList<Int>(), Blend.steps(5, 5))
    }
}
