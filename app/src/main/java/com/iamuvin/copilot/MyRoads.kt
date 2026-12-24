package com.iamuvin.copilot

import kotlin.math.cos
import kotlin.math.floor

/**
 * My Roads (1.1 I.2): which 50 m cells Uvin drives on 3 or more different days in 30, counted live from GPS fixes.
 * The cell history stays on the player only: never in the snapshot, Telegram, the Mini App or a log line. No Android.
 */
object MyRoads {
    const val CELL_M = 50.0
    const val DAYS = 30
    const val MIN_DAYS = 3
    private const val STEP_M = 25.0   // fill every cell crossed between two fixes
    private const val JUMP_M = 2000.0 // farther apart than this is a GPS jump, not driving: not filled
    private const val DEG_M = 111_320.0

    /** The 50 m grid cell of a point: rows of latitude, columns scaled by cos(latitude). */
    fun cell(la: Double, lo: Double): String {
        val row = floor(la * DEG_M / CELL_M).toLong()
        val col = floor(lo * DEG_M * cos(Math.toRadians(row * CELL_M / DEG_M)) / CELL_M).toLong()
        return "$row:$col"
    }

    /** Every cell from (la1, lo1) to (la2, lo2), so a 5 s gap at speed skips none. */
    fun cellsAlong(la1: Double, lo1: Double, la2: Double, lo2: Double): Set<String> {
        val d = Geo.metres(la1, lo1, la2, lo2)
        if (d > JUMP_M) return setOf(cell(la2, lo2))
        val n = (d / STEP_M).toInt() + 1
        return (0..n).map { cell(la1 + (la2 - la1) * it / n, lo1 + (lo2 - lo1) * it / n) }.toSet()
    }

    /** [index] (cell → epoch days) with [cells] driven on [day], days older than 30 dropped. */
    fun add(index: MutableMap<String, MutableSet<Int>>, cells: Set<String>, day: Int) {
        for (c in cells) index.getOrPut(c) { mutableSetOf() }.add(day)
        val it = index.entries.iterator()
        while (it.hasNext()) { val e = it.next(); e.value.removeAll { d -> d <= day - DAYS }; if (e.value.isEmpty()) it.remove() }
    }

    /** One of Uvin's roads: driven on [MIN_DAYS] or more different days in the 30 up to [today]. */
    fun mine(index: Map<String, Set<Int>>, cell: String, today: Int) = (index[cell]?.count { it in today - DAYS + 1..today } ?: 0) >= MIN_DAYS
}
