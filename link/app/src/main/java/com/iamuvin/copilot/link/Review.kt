package com.iamuvin.copilot.link

/**
 * 1.1 Trip review and warning quality (docs/ROAD-INTELLIGENCE-1.1-PROMPT.md › C), the pure parts: pure, no Android.
 * ReviewTest.
 */

/**
 * One logged warning: [t] wall-clock ms, where, [type] the rule (`gap`, `pull`, `bike`, `person`, `elephant`, `animal`,
 * `pothole`, `flood`), [values] its numbers as a JSON object, [clip] the dashcam clip's name or null, [mark] Uvin's.
 */
class Warning(
    val id: Long, val t: Long, val lat: Double, val lon: Double, val type: String, val values: String,
    val clip: String?, val mark: Int = UNMARKED,
) {
    fun marked(m: Int) = Warning(id, t, lat, lon, type, values, clip, m)

    companion object {
        const val UNMARKED = 0
        const val RIGHT = 1
        const val WRONG = -1
    }
}

object Review {
    const val WHILE_DRIVING = "Opens when you park"
    const val MOVING_KMH = 5f
    private const val DAY_MS = 86_400_000L

    /** Parked, as the Link's MainActivity.driving() reads it: the car's snap `s` when there is one, else the Pixel's own speed. */
    fun parked(snapState: String?, kmh: Float) = if (snapState != null) snapState != "driving" else kmh < MOVING_KMH

    /** Board 13 opens, and a Right/Wrong tap counts, only when [parked]. */
    fun opens(parked: Boolean) = parked

    /** [w] marked [m], or null while driving: nothing to tap then. */
    fun mark(w: Warning, m: Int, parked: Boolean): Warning? = if (opens(parked)) w.marked(m) else null

    /** The trip's warnings: [t] from [tripStart] (ms) on. */
    fun trip(all: List<Warning>, tripStart: Long) = all.filter { it.t >= tripStart }

    fun wrong(ws: List<Warning>) = ws.count { it.mark == Warning.WRONG }

    /** Warnings per 100 km over the 30 days up to [now], given the km driven in them; null with no km. */
    fun per100km(all: List<Warning>, km30: Double, now: Long): Double? {
        if (!(km30 > 0)) return null
        return all.count { it.t > now - 30 * DAY_MS && it.t <= now } * 100.0 / km30
    }

    /** What the car said, for a Trip review row (car 1.1.7 rule names). */
    fun label(type: String) = when (type) {
        "pothole" -> "Pothole ahead"
        "bump" -> "Speed bump ahead"
        "jolt" -> "Speed bump ahead (learned)"
        "rough" -> "Rough road ahead"
        "dog" -> "Dogs often here"
        "flood" -> "Flooding reported ahead"
        "hazard" -> "Hazard ahead"
        "slow" -> "You usually slow down ahead"
        "fast" -> "Faster than usual here"
        else -> type.replaceFirstChar { it.uppercase() }
    }

    /** "4 warnings, 1 marked wrong": the trip report line. */
    fun tripLine(trip: List<Warning>) = "${trip.size} warning${if (trip.size == 1) "" else "s"}, ${wrong(trip)} marked wrong"

    /** Diagnostics: "Gap rule: 2 of 15 wrong" per rule, out of all of that rule's [ws], most warnings first. */
    fun wrongRates(ws: List<Warning>): List<String> = ws.groupBy { it.type }.entries
        .sortedWith(compareByDescending<Map.Entry<String, List<Warning>>> { it.value.size }.thenBy { it.key })
        .map { (type, list) -> "${type.replaceFirstChar { it.uppercase() }} rule: ${wrong(list)} of ${list.size} wrong" }
}
