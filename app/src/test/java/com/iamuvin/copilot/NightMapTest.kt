package com.iamuvin.copilot

import com.iamuvin.copilot.NightMap.Companion.DARK
import com.iamuvin.copilot.NightMap.Companion.LIGHT
import com.iamuvin.copilot.NightMap.Companion.ROAD
import com.iamuvin.copilot.NightMap.Companion.SATELLITE
import com.iamuvin.copilot.NightMap.Look
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Night map (1.1 F/G): colour scheme, Road at night, the shade over satellite, the day choice kept, map_memory. */
class NightMapTest {
    @Test fun colourSchemeDarkAtNightLightByDay() {
        val m = NightMap()
        assertEquals(DARK, m.look(isNight = true, on = true).scheme)
        assertEquals(LIGHT, m.look(isNight = false, on = true).scheme)
    }

    @Test fun nightFallsBackToRoad() {
        val m = NightMap() // opens on satellite by day, as 1.0 did
        assertEquals(Look(SATELLITE, LIGHT, false), m.look(isNight = false, on = true))
        assertEquals(Look(ROAD, DARK, false), m.look(isNight = true, on = true))
    }

    @Test fun scrimOnlyOverSatelliteAtNight() {
        val m = NightMap()
        m.tap(isNight = true, on = true) // Uvin taps Satellite at night
        assertEquals(Look(SATELLITE, DARK, true), m.look(isNight = true, on = true))
        assertFalse(m.look(isNight = false, on = true).scrim) // by day satellite has no shade
        assertFalse(m.look(isNight = true, on = false).scrim) // switch off: never
    }

    @Test fun dayChoiceRestoredAfterNight() {
        val m = NightMap()
        m.tap(isNight = false, on = true) // Road by day
        assertEquals(ROAD, m.day)
        m.tap(isNight = true, on = true) // Satellite at night...
        m.tap(isNight = true, on = true) // ...and back to Road
        assertEquals(ROAD, m.day)        // the night taps left the day choice alone
        m.tap(isNight = true, on = true)
        assertEquals(SATELLITE, m.night)
        assertEquals(ROAD, m.look(isNight = false, on = true).type) // morning: Road again, his day pick
        assertEquals(SATELLITE, m.look(isNight = true, on = true).type) // and the night pick waits for tonight
    }

    @Test fun switchOffKeepsOneChoiceAndNoScheme() {
        val m = NightMap()
        assertEquals(Look(SATELLITE, null, false), m.look(isNight = true, on = false))
        m.tap(isNight = true, on = false) // a night tap with the switch off is the one choice
        assertEquals(ROAD, m.day)
        assertEquals(ROAD, m.night) // untouched default
        assertEquals(Look(ROAD, null, false), m.look(isNight = false, on = false))
        assertNull(m.look(isNight = true, on = false).scheme)
    }

    @Test fun mapMemoryOnRestoresOffUsesDefaults() {
        val on = NightMap.load(memory = true, day = ROAD, night = SATELLITE)
        assertEquals(ROAD, on.day)
        assertEquals(SATELLITE, on.night)
        val off = NightMap.load(memory = false, day = ROAD, night = SATELLITE)
        assertEquals(SATELLITE, off.day)
        assertEquals(ROAD, off.night)
        val junk = NightMap.load(memory = true, day = 0, night = 7) // nothing saved yet (getInt default 0) or garbage
        assertEquals(SATELLITE, junk.day)
        assertEquals(ROAD, junk.night)
        assertTrue(junk.look(isNight = false, on = true).type == SATELLITE)
    }
}
