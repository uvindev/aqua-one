package com.iamuvin.copilot.link

import kotlin.math.abs
import kotlin.math.round
import kotlin.math.sqrt

/**
 * Turns one linear-acceleration sample into LINK.md imu events. Pure, so it's tested.
 *
 * Axes: gravity gives "up", so the phone may sit at any tilt. The vent mount holds the screen towards the driver,
 * so the device z axis (out of the screen) flattened onto the road plane points backwards; forward is its opposite
 * and lateral is up × forward. A phone lying nearly flat has no usable forward axis: then only bumps are reported.
 */
object Imu {
    private const val G = 9.80665f
    // Calibration knobs (LINK.md). The real mount and suspension may need them nudged after a drive.
    const val BRAKE_G = 0.36f
    const val BUMP_G = 0.5f
    const val JOLT_G = 0.25f // 1.1.2: smaller vertical jolts (speed bumps taken slowly) go to the car as "jolt" for its log
    const val CORNER_G = 0.4f

    /** [lin] TYPE_LINEAR_ACCELERATION and [grav] TYPE_GRAVITY in m/s², device axes. Returns kind to g, rounded. */
    fun classify(lin: FloatArray, grav: FloatArray): List<Pair<String, Double>> {
        val gn = norm(grav)
        if (gn < 1f) return emptyList() // no gravity reference yet
        val up = floatArrayOf(grav[0] / gn, grav[1] / gn, grav[2] / gn)
        val out = ArrayList<Pair<String, Double>>(1)
        val vert = dot(lin, up)
        if (abs(vert) >= BUMP_G * G) out += "bump" to g(vert) else if (abs(vert) >= JOLT_G * G) out += "jolt" to g(vert)
        val fwd = fwdOf(up) ?: return out
        val lat = floatArrayOf(
            up[1] * fwd[2] - up[2] * fwd[1],
            up[2] * fwd[0] - up[0] * fwd[2],
            up[0] * fwd[1] - up[1] * fwd[0],
        )
        val lon = dot(lin, fwd)
        if (lon <= -BRAKE_G * G) out += "brake" to g(lon)
        val side = dot(lin, lat)
        if (abs(side) >= CORNER_G * G) out += "corner" to g(side)
        return out
    }

    /** Forward acceleration in m/s² (braking is negative), or null with no gravity yet or the phone near flat. */
    fun forward(lin: FloatArray, grav: FloatArray): Float? {
        val gn = norm(grav)
        if (gn < 1f) return null
        return fwdOf(floatArrayOf(grav[0] / gn, grav[1] / gn, grav[2] / gn))?.let { dot(lin, it) }
    }

    /** The unit forward axis from the unit [up]: the device z flattened onto the road plane, reversed. */
    private fun fwdOf(up: FloatArray): FloatArray? {
        // z flattened onto the road plane: z - (z·up)·up, with z = (0,0,1).
        val zh = floatArrayOf(-up[2] * up[0], -up[2] * up[1], 1 - up[2] * up[2])
        val zn = norm(zh)
        if (zn < 0.3f) return null // screen within ~17° of flat: forward is unknown
        return floatArrayOf(-zh[0] / zn, -zh[1] / zn, -zh[2] / zn)
    }

    private fun g(ms2: Float) = round(abs(ms2) / G * 100.0) / 100.0
    private fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    private fun norm(a: FloatArray) = sqrt(dot(a, a))
}
