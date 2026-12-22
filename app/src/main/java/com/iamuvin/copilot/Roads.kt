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
 * - TomTom (optional, free tier, key provisioned over adb into prefs, never in the APK): Traffic Flow on the current
 *   road every 60 s and Incident Details in a box around the car every 5 min, both only while driving and online;
 *   Reverse Geocoding only when the driver asks "what road is this". About 75 calls an hour of driving.
 * Calls run on their own thread with 3 s timeouts (CLAUDE.md rule 3); results land on [onUpdate] on that thread.
 */
object Roads {
    /** [id]: the OpenStreetMap way, so a camera-read sign limit (0.10) clears when the road changes; null from TomTom. */
    data class Road(val name: String?, val ref: String?, val limit: Int?, val at: Long, val id: Long? = null)
    data class Traffic(val kmh: Int, val freeKmh: Int, val closed: Boolean, val at: Long)
    /** A traffic incident ahead: TomTom iconCategory, description, metres away, road, delay in seconds. */
    data class Incident(val id: String, val category: Int, val text: String, val metres: Int, val road: String?, val delaySec: Int)

    @Volatile var road: Road? = null
    @Volatile var traffic: Traffic? = null
    @Volatile var incident: Incident? = null
    @Volatile private var busy = false
    @Volatile private var tBusy = false
    private var flowAt = -60_000L
    private var incidentsAt = -300_000L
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
        Thread {
            try {
                osm(la, lo)?.let { road = it }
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
        val w = best?.second ?: return Road(null, null, null, System.currentTimeMillis())
        val id = w.optLong("id").takeIf { it > 0 }
        val tags = w.optJSONObject("tags") ?: return Road(null, null, null, System.currentTimeMillis(), id)
        return Road(tags.optString("name").ifBlank { null }, tags.optString("ref").ifBlank { null },
            parseMaxspeed(tags.optString("maxspeed")), System.currentTimeMillis(), id)
    }

    // ---- Google Routes (traffic-aware ETA): the only live traffic that covers Sri Lanka -------------

    /** One Google route: seconds with and without traffic, metres, the encoded line for the map, and where it ends. */
    class Route(val secs: Int, val staticSecs: Int, val metres: Int, val polyline: String?, val endLa: Double?, val endLo: Double?)

    /** The route from here to [to]: "lat,lng", or any text Google can find (a spoken road or place, 1.0). Blocking; null on any failure. */
    fun routeDelay(c: Context, la: Double, lo: Double, to: String): Route? {
        val p = MainActivity.prefs(c)
        val k = Vault.get(c, "google_key")?.takeIf { it.isNotBlank() } ?: return null
        // Stays free: at most 140 calls a day, counted here, under the 150/day quota set in Google Cloud.
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())
        val used = if (p.getString("gr_day", null) == day) p.getInt("gr_n", 0) else 0
        if (used >= GOOGLE_DAILY_MAX) return null
        p.edit().putString("gr_day", day).putInt("gr_n", used + 1).apply()
        fun ll(a: Double, b: Double) = JSONObject().put("location", JSONObject().put("latLng", JSONObject().put("latitude", a).put("longitude", b)))
        val xy = to.split(',').mapNotNull { it.trim().toDoubleOrNull() }.takeIf { it.size == 2 && Regex("^-?[0-9.]+, ?-?[0-9.]+$").matches(to.trim()) }
        val dest = if (xy != null) ll(xy[0], xy[1]) else JSONObject().put("address", to.take(200))
        val body = JSONObject().put("origin", ll(la, lo)).put("destination", dest)
            .put("travelMode", "DRIVE").put("routingPreference", "TRAFFIC_AWARE").toString()
        val conn = URL("https://routes.googleapis.com/directions/v2:computeRoutes").openConnection() as HttpURLConnection
        conn.connectTimeout = 3000
        conn.readTimeout = 3000
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("X-Goog-Api-Key", k)
        conn.setRequestProperty("X-Goog-FieldMask", "routes.duration,routes.staticDuration,routes.distanceMeters,routes.polyline.encodedPolyline,routes.legs.endLocation")
        // The key is restricted to this app: Google checks the package and the signing certificate's SHA-1.
        conn.setRequestProperty("X-Android-Package", c.packageName)
        conn.setRequestProperty("X-Android-Cert", signingSha1(c) ?: RELEASE_SHA1) // the release key's SHA-1, as restricted in Cloud
        conn.outputStream.use { it.write(body.toByteArray()) }
        val code = conn.responseCode
        if (code !in 200..299) {
            // A refused key (403) or quota (429) won't fix itself today: stop calling until tomorrow, and say why.
            Logbook.gpsLog(c, "Google Routes HTTP $code")
            if (code == 403 || code == 429) p.edit().putInt("gr_n", GOOGLE_DAILY_MAX).apply()
            return null
        }
        val r = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optJSONArray("routes")?.optJSONObject(0) ?: return null
        fun secs(v: String) = v.removeSuffix("s").toDoubleOrNull()?.roundToInt()
        val end = r.optJSONArray("legs")?.optJSONObject(0)?.optJSONObject("endLocation")?.optJSONObject("latLng")
        return Route(secs(r.optString("duration")) ?: return null, secs(r.optString("staticDuration")) ?: return null, r.optInt("distanceMeters"),
            r.optJSONObject("polyline")?.optString("encodedPolyline")?.takeIf { it.isNotEmpty() },
            end?.optDouble("latitude", Double.NaN)?.takeIf { !it.isNaN() }, end?.optDouble("longitude", Double.NaN)?.takeIf { !it.isNaN() })
    }

    /** The signing certificate's SHA-1 for X-Android-Cert (Routes, Maps Static). */
    fun certSha1(c: Context): String = signingSha1(c) ?: RELEASE_SHA1

    /** SHA-1 of the app's signing certificate, upper-case hex without colons, as Google's Android key restriction expects. */
    private fun signingSha1(c: Context): String? = try {
        val pm = c.packageManager
        val sig = if (android.os.Build.VERSION.SDK_INT >= 28)
            pm.getPackageInfo(c.packageName, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners?.firstOrNull()
        else @Suppress("DEPRECATION") pm.getPackageInfo(c.packageName, android.content.pm.PackageManager.GET_SIGNATURES).signatures?.firstOrNull()
        if (sig == null) null else java.security.MessageDigest.getInstance("SHA-1").digest(sig.toByteArray()).joinToString("") { "%02X".format(it) }
    } catch (e: Exception) { null }

    private const val GOOGLE_DAILY_MAX = 140
    private const val RELEASE_SHA1 = "E456AAB6FAFA1188720B3E65D51923864310F2AF"

    private fun key(c: Context) = Vault.get(c, "tomtom_key")?.takeIf { it.isNotBlank() }

    /** Live traffic while driving and online: flow every 60 s, incidents ahead (by [bearing]) every 5 minutes. */
    fun traffic(c: Context, la: Double, lo: Double, bearing: Int, online: Boolean, onUpdate: () -> Unit) {
        if (!Vault.has(c, "tomtom_key")) return // the key is read on the thread below: the main thread only sees cached values
        val now = SystemClock.elapsedRealtime()
        val flowDue = now - flowAt >= 60_000
        val incDue = now - incidentsAt >= 300_000
        if (!online || tBusy || !(flowDue || incDue)) return
        tBusy = true
        if (flowDue) flowAt = now
        if (incDue) incidentsAt = now
        Thread {
            try {
                val k = key(c) ?: return@Thread // unreadable right now: tried again next round (finally clears tBusy)
                // No flow segment here (all of Sri Lanka, 1 Dec 2026: TomTom has no live flow there): back off 15 min.
                if (flowDue) try { tomtom(la, lo, k)?.let { traffic = it } } catch (e: java.io.IOException) { flowAt = SystemClock.elapsedRealtime() + 14 * 60_000L }
                if (incDue) incident = incidents(la, lo, bearing, k)
                onUpdate()
            } catch (e: Exception) {
                Log.i(MainActivity.TAG, "traffic skipped: ${e.javaClass.simpleName}") // offline: say nothing
            } finally { tBusy = false }
        }.start()
    }

    /**
     * Incident Details in a box of about 3 km around the car. Keeps the nearest one ahead (within 60° of the
     * heading, or any direction before the car has a heading) that matters: accidents, jams, closures, roadworks,
     * or a delay of moderate magnitude and up.
     */
    private fun incidents(la: Double, lo: Double, bearing: Int, key: String): Incident? {
        val dLa = 0.027
        val dLo = 0.027 / cos(Math.toRadians(la))
        val fields = "{incidents{type,geometry{type,coordinates},properties{id,iconCategory,magnitudeOfDelay,events{description},from,roadNumbers,delay}}}"
        val url = String.format(Locale.US, "https://api.tomtom.com/traffic/services/5/incidentDetails?bbox=%.5f,%.5f,%.5f,%.5f&fields=%s" +
            "&language=en-GB&timeValidityFilter=present&key=%s", lo - dLo, la - dLa, lo + dLo, la + dLa,
            URLEncoder.encode(fields, "UTF-8"), URLEncoder.encode(key, "UTF-8"))
        val list = JSONObject(get(url)).optJSONArray("incidents") ?: return null
        var best: Incident? = null
        for (i in 0 until list.length()) {
            val inc = list.getJSONObject(i)
            val pr = inc.optJSONObject("properties") ?: continue
            val cat = pr.optInt("iconCategory")
            if (cat !in IMPORTANT && pr.optInt("magnitudeOfDelay") < 2) continue
            val first = firstPoint(inc.optJSONObject("geometry")) ?: continue
            val d = FloatArray(2).also { android.location.Location.distanceBetween(la, lo, first.first, first.second, it) }
            if (bearing >= 0 && angle(bearing.toFloat(), d[1]) > 60f) continue // behind or beside the car
            if (best != null && d[0] >= best.metres) continue
            val text = pr.optJSONArray("events")?.optJSONObject(0)?.optString("description").orEmpty().ifBlank { CATEGORY[cat] ?: "Traffic" }
            val road = pr.optJSONArray("roadNumbers")?.optString(0)?.ifBlank { null } ?: pr.optString("from").ifBlank { null }
            best = Incident(pr.optString("id", "$cat@${first.first},${first.second}"), cat, text, d[0].roundToInt(), road, pr.optInt("delay"))
        }
        return best
    }

    /** "What road is this", on demand: TomTom Reverse Geocoding (street and its speed limit), else null. Blocking. */
    fun reverse(c: Context, la: Double, lo: Double): Road? {
        val k = key(c) ?: return null
        val url = String.format(Locale.US, "https://api.tomtom.com/search/2/reverseGeocode/%.5f,%.5f.json?returnSpeedLimit=true&radius=50&key=%s",
            la, lo, URLEncoder.encode(k, "UTF-8"))
        val a = JSONObject(get(url)).optJSONArray("addresses")?.optJSONObject(0)?.optJSONObject("address") ?: return null
        val limit = Regex("^(\\d+(?:\\.\\d+)?)(KPH|MPH)").find(a.optString("speedLimit"))?.let {
            val n = it.groupValues[1].toDouble()
            (if (it.groupValues[2] == "MPH") n * 1.609 else n).roundToInt()
        }
        return Road(a.optString("streetName").ifBlank { null }, a.optString("routeNumbers").ifBlank { null }?.trim('[', ']', '"'), limit, System.currentTimeMillis())
    }

    private fun firstPoint(g: JSONObject?): Pair<Double, Double>? {
        val co = g?.optJSONArray("coordinates") ?: return null
        val p = if (g.optString("type") == "Point") co else co.optJSONArray(0) ?: return null
        return p.optDouble(1) to p.optDouble(0) // GeoJSON is lon, lat
    }

    private fun angle(a: Float, b: Float): Float { val d = ((b - a) % 360 + 360) % 360; return if (d > 180) 360 - d else d }

    // TomTom iconCategory: 1 accident, 6 jam, 7 lane closed, 8 road closed, 9 road works, 14 broken-down vehicle.
    private val IMPORTANT = setOf(1, 6, 7, 8, 9, 14)
    private val CATEGORY = mapOf(1 to "Accident", 6 to "Traffic jam", 7 to "Lane closed", 8 to "Road closed", 9 to "Road works", 14 to "Broken-down vehicle")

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
