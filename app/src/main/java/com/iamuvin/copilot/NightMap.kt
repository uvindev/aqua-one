package com.iamuvin.copilot

/**
 * Night map (1.1 F/G): the live map's type and style for day or night, and the 35% shade over satellite at night.
 * [day] and [night] are the Road/Satellite choices for each period. With the `night_map` switch off ([look]'s `on`) there is
 * one choice ([day]), no style is set and there is no shade: the 1.0 behaviour. No Android here.
 */
class NightMap(var day: Int = SATELLITE, var night: Int = ROAD) {
    /** [style] null: leave the day style alone (the 1.0 map); LIGHT the day style, DARK res/raw/map_night.json. */
    data class Look(val type: Int, val style: Int?, val scrim: Boolean)

    fun look(isNight: Boolean, on: Boolean): Look = when {
        !on -> Look(day, null, false)
        isNight -> Look(night, DARK, night == SATELLITE)
        else -> Look(day, LIGHT, false)
    }

    /** The Road/Satellite button: the other type, kept as the choice for the period it was tapped in. */
    fun tap(isNight: Boolean, on: Boolean) {
        val t = if (look(isNight, on).type == ROAD) SATELLITE else ROAD
        if (on && isNight) night = t else day = t
    }

    companion object {
        const val ROAD = 1
        const val SATELLITE = 2
        const val LIGHT = 0
        const val DARK = 1

        /** The saved choices with `map_memory` on (anything unknown falls back), else the defaults: satellite by day, Road at night. */
        fun load(memory: Boolean, day: Int, night: Int) = NightMap(
            if (memory && (day == ROAD || day == SATELLITE)) day else SATELLITE,
            if (memory && (night == ROAD || night == SATELLITE)) night else ROAD,
        )
    }
}
