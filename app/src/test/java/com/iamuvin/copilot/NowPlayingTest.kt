package com.iamuvin.copilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.1 H on the car: the route falls back to Bluetooth when the link drops, the cover only from a whole set, the position. */
class NowPlayingTest {
    private fun np(st: String) = NowPlaying.np("YouTube Music", "Song", "Artist", 200_000, 10_000, st, "0a1b2c3d", now = 1_000)

    @Test fun routeCoverAndPosition() {
        assertTrue(NowPlaying.viaPixel(true, np("play")))
        assertFalse(NowPlaying.viaPixel(false, np("play")))  // link down: Bluetooth (AVRCP)
        assertFalse(NowPlaying.viaPixel(true, np("none")))   // no session on the Pixel
        assertFalse(NowPlaying.viaPixel(true, null))         // nothing heard on this link yet

        val c = NowPlaying.Cover()
        assertNull(c.add("aaaa0000", 0, 2, "AB"))
        assertNull(c.add("bbbb1111", 1, 2, "CD"))            // track changed: the unfinished set is dropped
        assertNull(c.add("bbbb1111", 1, 2, "CD"))
        assertEquals("ABCD", c.add("bbbb1111", 0, 2, "AB"))
        assertNull(c.add("bbbb1111", 5, 2, "XX"))            // out of range

        assertEquals(15_000, np("play").posAt(6_000))
        assertEquals(10_000, np("pause").posAt(6_000))
        assertEquals(200_000, np("play").posAt(10_000_000))  // never past the duration
    }
}
