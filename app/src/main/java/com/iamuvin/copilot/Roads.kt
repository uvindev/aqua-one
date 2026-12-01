package com.iamuvin.copilot

import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The road under the car, online only (offline the last answer stays, marked by its age):
 * - OpenStreetMap (Overpass API, free, no key): road name, ref and legal speed limit (`maxspeed`).
 * - TomTom Traffic Flow (optional, free tier with a key provisioned over adb, never in the APK): live speed against
 *   free-flow speed, and closures.
 * Calls run on their own thread with 3 s timeouts (CLAUDE.md rule 3); results land on [onUpdate] on that thread.
 */
object Roads {
    data class Road(val name: String?, val ref: String?, val limit: Int?, val at: Long)
    data class Traffic(val kmh: Int, val freeKmh: Int, val closed: Boolean, val at: Long)

    @Volatile var road: Road? = null
    @Volatile var traffic: Traffic? = null
    @Volatile private var busy = false
    private var lastLa = 0.0
    private var lastLo = 0.0
    private var lastAt = -600_000L

    /** Looks up the road every 250 m or 20 s while moving, every 5 minutes parked. */
    fun check(c: Context, la: Double, lo: Double, moving: Boolean, online: Boolean, onUpdate: () -> Unit) {
        val now = SystemClock.elapsedRealtime()
        val moved = FloatArray(1).also { android.location.Location.distanceBetween(lastLa, lastLo, la, lo, it) }[0]
        val due = if (moving) moved >= 250f || now - lastAt >= 20_000 else now - lastAt >= 300_000
        if (!online || busy || !due) return
        busy = true
        lastAt = now
        lastLa = la
        lastLo = lo
        val key = MainActivity.prefs(c).getString("tomtom_key", null)?.takeIf { it.isNotBlank() }
        Thread {
            try {
                osm(la, lo)?.let { road = it }
                if (key != null && moving) tomtom(la, lo, key)?.let { traffic = it }
                onUpdate()
            } catch (e: Exception) {
                Log.i(MainActivity.TAG, "roads skipped: ${e.javaClass.simpleName}") // offline or slow: keep the last answer
            } finally { busy = false }
        }.start()
    }

    private fun get(url: String, body: String? = null): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 3000
        conn.readTimeout = 3000
        conn.setRequestProperty("User-Agent", "AquaOne/${BuildConfig.VERSION_NAME} (car co-pilot)")
        if (body != null) {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.outputStream.use { it.write(("data=" + URLEncoder.encode(body, "UTF-8")).toByteArray()) }
        }
        return conn.inputStream.bufferedReader().use { it.readText() }
    }

    /** Ways within 25 m that cars use; the nearest one by distance to its geometry. */
    private fun osm(la: Double, lo: Double): Road? {
        val q = String.format(Locale.US, "[out:json][timeout:3];way(around:25,%.6f,%.6f)[highway~\"%s\"];out tags geom 6;", la, lo, CAR_ROADS)
        val ways = JSONObject(get("https://overpass-api.de/api/interpreter", q)).optJSONArray("elements") ?: return null
        var best: Pair<Double, JSONObject>? = null
        for (i in 0 until ways.length()) {
            val w = ways.getJSONObject(i)
            val g = w.optJSONArray("geometry") ?: continue
            val pts = (0 until g.length()).map { g.getJSONObject(it).let { p -> p.getDouble("lat") to p.getDouble("lon") } }
            val d = distanceToLine(la, lo, pts)
            if (best == null || d < best.first) best = d to w
        }
        val tags = best?.second?.optJSONObject("tags") ?: return Road(null, null, null, System.currentTimeMillis())
        return Road(tags.optString("name").ifBlank { null }, tags.optString("ref").ifBlank { null },
            parseMaxspeed(tags.optString("maxspeed")), System.currentTimeMillis())
    }

    private fun tomtom(la: Double, lo: Double, key: String): Traffic? {
        val url = String.format(Locale.US,
            "https://api.tomtom.com/traffic/services/4/flowSegmentData/absolute/10/json?point=%.5f,%.5f&unit=KMPH&key=%s", la, lo, URLEncoder.encode(key, "UTF-8"))
        val f = JSONObject(get(url)).optJSONObject("flowSegmentData") ?: return null
        return Traffic(f.optInt("currentSpeed"), f.optInt("freeFlowSpeed"), f.optBoolean("roadClosure"), System.currentTimeMillis())
    }

    // Roads a car drives on (OSM highway values); paths, footways and tracks are left out.
    private const val CAR_ROADS = "^(motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|service|" +
        "motorway_link|trunk_link|primary_link|secondary_link|tertiary_link)$"

    /** OSM maxspeed: "50", "50 mph", "60;80" (first), "LK:urban" and other zone codes are unknown (null). */
    fun parseMaxspeed(v: String): Int? {
        val m = Regex("^\\s*(\\d{1,3})\\s*(mph)?").find(v) ?: return null
        val n = m.groupValues[1].toInt()
        return if (m.groupValues[2] == "mph") (n * 1.609).roundToInt() else n
    }

    /** Metres from a point to a polyline, on a local flat projection (fine within 25 m). */
    fun distanceToLine(la: Double, lo: Double, pts: List<Pair<Double, Double>>): Double {
        if (pts.isEmpty()) return Double.MAX_VALUE
        val k = cos(Math.toRadians(la)) * 111_320.0
        fun xy(p: Pair<Double, Double>) = (p.second - lo) * k to (p.first - la) * 110_540.0
        if (pts.size == 1) return xy(pts[0]).let { hypot(it.first, it.second) }
        return pts.zipWithNext().minOf { (a, b) ->
            val (ax, ay) = xy(a)
            val (bx, by) = xy(b)
            val dx = bx - ax
            val dy = by - ay
            val t = if (dx == 0.0 && dy == 0.0) 0.0 else ((-ax) * dx + (-ay) * dy) / (dx * dx + dy * dy)
            val c = t.coerceIn(0.0, 1.0)
            hypot(ax + c * dx, ay + c * dy)
        }
    }
}
