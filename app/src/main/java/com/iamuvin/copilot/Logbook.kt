package com.iamuvin.copilot

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * What the car remembers about itself, in prefs JSON: GPS distance total, the current and last trip,
 * fuel fills, service reminders, hazard spots and voice notes. Only measured numbers: no litres unless
 * Uvin gives them, no range guess. UI thread only.
 * ponytail: prefs JSON with small caps (50 fills, 30 hazards); move to SQLite (Db.kt, M2) when trip history is needed.
 */
object Logbook {

    private fun p(c: Context) = MainActivity.prefs(c)
    /** File appends (gps.log, the trip track) in order, off the main thread (1.0.0 final Part 3). */
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()

    /**
     * "trip" and "last_trip" parsed once per write, not on every read of the 1 s tick (Part 3). The prefs keep the very
     * String put in, so a reference check sees a change; any other writer just costs one parse. Main thread.
     */
    private val parsed = HashMap<String, Pair<String, JSONObject>>()
    private fun cached(c: Context, key: String): JSONObject? {
        val raw = p(c).getString(key, null) ?: return null
        parsed[key]?.let { if (it.first === raw) return it.second }
        return JSONObject(raw).also { parsed[key] = raw to it }
    }
    /** Writes [t] as the trip and keeps it as the parsed copy. */
    private fun putTrip(e: android.content.SharedPreferences.Editor, t: JSONObject): android.content.SharedPreferences.Editor =
        t.toString().let { parsed["trip"] = it to t; e.putString("trip", it) }
    private fun arr(c: Context, key: String) = JSONArray(p(c).getString(key, null) ?: "[]")
    private fun obj(c: Context, key: String) = JSONObject(p(c).getString(key, null) ?: "{}")
    private val nf = { n: Number -> String.format(Locale.UK, "%,d", n.toLong()) }

    // ---- Distance and trips ---------------------------------------------------------------------

    /** GPS kilometres driven since install, the car's own odometer for fuel and service maths. */
    fun km(c: Context): Double = p(c).getFloat("odo_m", 0f) / 1000.0

    /** Called for each moving GPS step. Starts a trip on the first one. */
    /** One second of driving: [metres] from the speed on screen (any source); the position only when one is known. */
    fun onMove(c: Context, metres: Float, kmh: Float, la: Double?, lo: Double?) {
        val e = p(c).edit().putFloat("odo_m", p(c).getFloat("odo_m", 0f) + metres)
        val trip = cached(c, "trip")
            ?: JSONObject().put("t0", MainActivity.wallNow()).put("m", 0.0).put("max", 0)
        if (la != null && lo != null) {
            if (!trip.has("la0")) trip.put("la0", la).put("lo0", lo)
            trip.put("la1", la).put("lo1", lo)
        }
        trip.put("m", trip.optDouble("m") + metres).put("max", maxOf(trip.optInt("max"), kmh.roundToInt())).put("t1", MainActivity.wallNow())
        putTrip(e, trip).apply()
    }

    fun tripRunning(c: Context) = p(c).contains("trip")

    private fun bumpTrip(c: Context, key: String, by: Double) {
        val trip = cached(c, "trip") ?: return // only during a trip
        putTrip(p(c).edit(), trip.put(key, trip.optDouble(key, 0.0) + by)).apply()
    }

    /** Seconds above the speed limit in the current trip. */
    fun addOver(c: Context, seconds: Float) = bumpTrip(c, "over", seconds.toDouble())

    /** A harsh brake or acceleration in the current trip (rate-limited by the caller). */
    fun onHarsh(c: Context, brake: Boolean) = bumpTrip(c, if (brake) "hb" else "ha", 1.0)

    /** A Smooth Landing score from the Pixel (stop {score}): the trip report says their average. */
    fun onLanding(c: Context, score: Int) { bumpTrip(c, "ls", score.toDouble()); bumpTrip(c, "ln", 1.0) }

    /** A pothole hit in the current trip (a bump at a spot not relabelled as a speed bump). */
    fun onPothole(c: Context) = bumpTrip(c, "ph", 1.0)

    /** Seconds driven while the last weather reading had precipitation. */
    fun addRain(c: Context, seconds: Float) = bumpTrip(c, "rs", seconds.toDouble())

    /** Pothole Memory hits (RoadMemory.kt), kept in prefs: [{t, la, lo, d, b, k (voice marks only)}]. */
    fun potholes(c: Context): List<Potholes.Hit> {
        val a = arr(c, "potholes")
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let {
            Potholes.Hit(it.optLong("t"), it.optDouble("la"), it.optDouble("lo"), it.optInt("d"), it.optBoolean("b"), it.optString("k"))
        } }
    }

    fun savePotholes(c: Context, hits: List<Potholes.Hit>) {
        val a = org.json.JSONArray()
        for (h in hits) a.put(JSONObject().put("t", h.t).put("la", h.la).put("lo", h.lo).put("d", h.day).put("b", h.bump).apply { if (h.kind.isNotEmpty()) put("k", h.kind) })
        p(c).edit().putString("potholes", a.toString()).apply()
    }

    /** Monsoon Mode flood spots: [[la, lo]]. */
    fun floods(c: Context): List<Pair<Double, Double>> {
        val a = arr(c, "floods")
        return (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { it.optDouble(0) to it.optDouble(1) } }
    }

    fun saveFloods(c: Context, spots: List<Pair<Double, Double>>) {
        val a = org.json.JSONArray()
        for ((la, lo) in spots) a.put(org.json.JSONArray().put(la).put(lo))
        p(c).edit().putString("floods", a.toString()).apply()
    }

    /** (top km/h, rounded minutes over the limit) for the current trip, else the last one. */
    fun tripStats(c: Context): Pair<Int, Int>? {
        val t = (p(c).getString("trip", null) ?: p(c).getString("last_trip", null))?.let { JSONObject(it) } ?: return null
        return t.optInt("max") to (t.optDouble("over", 0.0) / 60).roundToInt()
    }

    /** Flight score of the trip under way, else the last one: the Mini App's formula, 100 − 4 per harsh brake or start − 2 per minute over. */
    fun score(c: Context): Int? {
        val t = cached(c, "trip") ?: cached(c, "last_trip") ?: return null // every cockpit() second
        return (100 - 4 * t.optDouble("hb", 0.0).toInt() - 4 * t.optDouble("ha", 0.0).toInt() - 2 * (t.optDouble("over", 0.0) / 60).roundToInt()).coerceIn(0, 100)
    }

    /** The last finished trip for the Mini App: [km×10, min, top, avg, min over the limit, harsh brakes, harsh accels, end unix s]. */
    fun tripArray(c: Context): org.json.JSONArray? {
        val t = p(c).getString("last_trip", null)?.let { JSONObject(it) } ?: return null
        val secs = t.optLong("secs")
        val avg = if (secs > 0) (t.optDouble("m") / 1000 / (secs / 3600.0)).roundToInt() else 0
        return org.json.JSONArray().put((t.optDouble("m") / 100).roundToInt()).put(secs / 60).put(t.optInt("max")).put(avg)
            .put((t.optDouble("over", 0.0) / 60).roundToInt()).put(t.optDouble("hb", 0.0).toInt()).put(t.optDouble("ha", 0.0).toInt())
            .put(t.optLong("t1") / 1000)
            // 0.9 flight report, read by the Mini App 1.0 (tripOk 8..10): Smooth Landing 0-100 or -1 (no stops scored),
            // potholes hit, minutes of rain.
            .put(t.optDouble("ln", 0.0).toInt().let { n -> if (n > 0) (t.optDouble("ls", 0.0) / n).roundToInt() else -1 })
            .put(t.optDouble("ph", 0.0).toInt()).put((t.optDouble("rs", 0.0) / 60).roundToInt())
    }

    fun currentTripLine(c: Context): String? {
        val t = p(c).getString("trip", null)?.let { JSONObject(it) } ?: return null
        val secs = ((t.optLong("t1") - t.optLong("t0")) / 1000).coerceAtLeast(0)
        return "${km1(t.optDouble("m"))} km in ${hm(secs)}, top ${t.optInt("max")} km/h"
    }

    /** Average, minutes over the limit and harsh events, as the trip report and Trips screen say them. */
    private fun details(t: JSONObject, secs: Long): String {
        val avg = if (secs > 0) (t.optDouble("m") / 1000 / (secs / 3600.0)).roundToInt() else 0
        val over = (t.optDouble("over", 0.0) / 60).roundToInt()
        val hb = t.optDouble("hb", 0.0).toInt()
        val ha = t.optDouble("ha", 0.0).toInt()
        return "average $avg km/h, $over min over the limit, $hb harsh brake${if (hb == 1) "" else "s"}, " +
            "$ha harsh acceleration${if (ha == 1) "" else "s"}"
    }

    /** The 0.9 additions to the report: Smooth Landing average, potholes hit and minutes of rain (hard brakes are in details). */
    private fun flight(t: JSONObject): String {
        val n = t.optDouble("ln", 0.0).toInt()
        val ph = t.optDouble("ph", 0.0).toInt()
        val rain = (t.optDouble("rs", 0.0) / 60).roundToInt()
        val landing = if (n > 0) "Smooth Landing ${(t.optDouble("ls", 0.0) / n).roundToInt()} over $n stop${if (n == 1) "" else "s"}" else "no Smooth Landing score"
        return " $landing, $ph pothole${if (ph == 1) "" else "s"} hit, $rain min of rain."
    }

    /**
     * Ends the current trip. Returns the landing report, or null for no trip or a hop under 200 m. The GPX is built on
     * the io worker, after the track's last queued points, and handed to [gpxReady] on the main thread, so after the report.
     */
    fun endTrip(c: Context, gpxReady: (java.io.File) -> Unit): String? {
        val trip = p(c).getString("trip", null)?.let { JSONObject(it) } ?: return null
        p(c).edit().remove("trip").apply()
        val m = trip.optDouble("m")
        if (m < 200) return null
        val secs = ((trip.optLong("t1") - trip.optLong("t0")) / 1000).coerceAtLeast(0)
        trip.put("secs", secs)
        p(c).edit().putString("last_trip", trip.toString()).apply()
        val t0 = trip.optLong("t0")
        io.execute { gpx(c, t0)?.let { f -> android.os.Handler(android.os.Looper.getMainLooper()).post { gpxReady(f) } } } // one worker: after the appends
        val cost = costPerKm(c)?.let { " Fuel about Rs ${nf((m / 1000 * it).roundToInt())}." }.orEmpty()
        val route = if (trip.has("la0") && trip.has("la1"))
            "\nFrom ${link(trip.optDouble("la0"), trip.optDouble("lo0"))}\nTo ${link(trip.optDouble("la1"), trip.optDouble("lo1"))}" else ""
        return "Trip: ${km1(m)} km in ${hm(secs)}, top ${trip.optInt("max")} km/h, ${details(trip, secs)}.${flight(trip)}$cost$route"
    }

    fun lastTripLine(c: Context): String? {
        val t = p(c).getString("last_trip", null)?.let { JSONObject(it) } ?: return null
        val ended = SimpleDateFormat("EEE HH:mm", Locale.UK).format(Date(t.optLong("t1")))
        return "${km1(t.optDouble("m"))} km in ${hm(t.optLong("secs"))}, top ${t.optInt("max")} km/h, ${details(t, t.optLong("secs"))}, ended $ended"
    }

    // ---- Recording: GPS log and trip tracks (files in filesDir) ----------------------------------

    private var trackAt = 0L

    /** One line in gps.log: sources, first fix, assist results. Kept under 200 KB. Shown in System › Diagnostics. */
    fun gpsLog(c: Context, line: String) {
        val f = java.io.File(c.filesDir, "gps.log")
        val text = SimpleDateFormat("MM-dd HH:mm:ss", Locale.UK).format(Date()) + "  " + line + "\n"
        io.execute {
            if (f.length() > 200_000) f.writeText(f.readLines().takeLast(500).joinToString("\n", postfix = "\n"))
            f.appendText(text)
        }
    }

    fun gpsLogTail(c: Context, n: Int): List<String> =
        java.io.File(c.filesDir, "gps.log").takeIf { it.exists() }?.readLines()?.takeLast(n).orEmpty()

    /** A point every 5 s of the current trip: time, position, speed, accuracy, satellites used. */
    fun track(c: Context, l: android.location.Location, kmh: Float, sats: Int) {
        val trip = cached(c, "trip") ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - trackAt < 5000) return
        trackAt = now
        val dir = java.io.File(c.filesDir, "tracks")
        val f = java.io.File(dir, "${trip.optLong("t0")}.csv")
        val line = String.format(Locale.US, "%d,%.6f,%.6f,%.0f,%.0f,%d\n", l.time, l.latitude, l.longitude, kmh, if (l.hasAccuracy()) l.accuracy else -1f, sats)
        io.execute { dir.mkdirs(); f.appendText(line) }
    }

    /** The finished trip's track as GPX (opens in Google Earth, Strava, GPX viewers), or null with no track. */
    private fun gpx(c: Context, t0: Long): java.io.File? {
        val csv = java.io.File(java.io.File(c.filesDir, "tracks"), "$t0.csv").takeIf { it.exists() } ?: return null
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        val pts = csv.readLines().mapNotNull { line ->
            val f = line.split(',')
            if (f.size < 4) null else "<trkpt lat=\"${f[1]}\" lon=\"${f[2]}\"><time>${iso.format(Date(f[0].toLong()))}</time>" +
                "<extensions><speed>${String.format(Locale.US, "%.1f", f[3].toFloat() / 3.6f)}</speed></extensions></trkpt>"
        }
        if (pts.size < 2) return null
        // A trip resumed after a short off keeps its t0, so its second part gets "-2" (then "-3", ...): never over a
        // part that may still be queued for Telegram by path.
        val base = "aqua-trip-${SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date(t0))}"
        val out = generateSequence(1) { it + 1 }.map { java.io.File(java.io.File(c.filesDir, "tracks"), base + (if (it == 1) "" else "-$it") + ".gpx") }.first { !it.exists() }
        out.writeText("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Aqua One\" xmlns=\"http://www.topografix.com/GPX/1/1\">" +
            "<trk><name>Aqua One trip</name><trkseg>" + pts.joinToString("") + "</trkseg></trk></gpx>\n")
        csv.delete()
        // Keep the 30 newest GPX files; older ones have already gone to Telegram.
        java.io.File(c.filesDir, "tracks").listFiles { f -> f.name.endsWith(".gpx") }?.sortedByDescending { it.lastModified() }?.drop(30)?.forEach { it.delete() }
        return out
    }

    // ---- Fuel -----------------------------------------------------------------------------------

    /** "/fuel 5000" or "/fuel 5000 16.4" (rupees, optional litres). Returns the reply. */
    fun fuel(c: Context, args: String): String {
        val parts = args.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return fuelSummary(c)
        val lkr = parts[0].replace(",", "").toDoubleOrNull()?.takeIf { it in 100.0..200_000.0 }
            ?: return "Send /fuel 5000 (rupees), or /fuel 5000 16.4 with litres."
        val litres = parts.getOrNull(1)?.removeSuffix("L")?.removeSuffix("l")?.toDoubleOrNull()?.takeIf { it in 1.0..60.0 }
        val fills = arr(c, "fuel")
        fills.put(JSONObject().put("ts", System.currentTimeMillis()).put("lkr", lkr).put("km", km(c)).apply { litres?.let { put("l", it) } })
        while (fills.length() > 50) fills.remove(0)
        p(c).edit().putString("fuel", fills.toString()).apply()
        return "Logged Rs ${nf(lkr)}${litres?.let { " for $it L" }.orEmpty()}.\n" + fuelSummary(c)
    }

    /** Rupees per GPS km across logged fills: everything spent before the latest fill, over the km driven between them. */
    fun costPerKm(c: Context): Double? {
        val f = arr(c, "fuel")
        if (f.length() < 2) return null
        val spent = (0 until f.length() - 1).sumOf { f.getJSONObject(it).optDouble("lkr") }
        val km = f.getJSONObject(f.length() - 1).optDouble("km") - f.getJSONObject(0).optDouble("km")
        return if (km >= 20) spent / km else null
    }

    /** km per litre from the latest two fills, only when the latest one has litres (full-to-full). */
    fun kmPerLitre(c: Context): Double? {
        val f = arr(c, "fuel")
        if (f.length() < 2) return null
        val last = f.getJSONObject(f.length() - 1)
        val l = last.optDouble("l", Double.NaN).takeIf { !it.isNaN() } ?: return null
        val km = last.optDouble("km") - f.getJSONObject(f.length() - 2).optDouble("km")
        return if (km >= 20) km / l else null
    }

    fun fuelLine(c: Context): String? {
        val f = arr(c, "fuel")
        if (f.length() == 0) return null
        val last = f.getJSONObject(f.length() - 1)
        val since = (km(c) - last.optDouble("km")).roundToInt()
        val parts = mutableListOf("$since km since Rs ${nf(last.optDouble("lkr"))}")
        costPerKm(c)?.let { parts += "Rs ${String.format(Locale.UK, "%.1f", it)}/km" }
        kmPerLitre(c)?.let { parts += "${String.format(Locale.UK, "%.1f", it)} km/l" }
        return parts.joinToString(" · ")
    }

    private fun fuelSummary(c: Context) = fuelLine(c)?.let { "Fuel: $it" } ?: "No fills logged yet. Send /fuel 5000 after filling up."

    // ---- Reminders ------------------------------------------------------------------------------

    /** "/remind oil 5000km", "/remind insurance 12m", "/remind licence 2027-03-15", or "/remind" to list. */
    fun remind(c: Context, args: String): String {
        val a = args.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (a.isEmpty()) return reminders(c)
        if (a.size < 2) return "Send /remind oil 5000km, /remind insurance 12m or /remind licence 2027-03-15."
        val name = a[0].lowercase(Locale.UK).take(24)
        val v = a[1].lowercase(Locale.UK)
        val r = JSONObject()
        when {
            v.endsWith("km") && v.removeSuffix("km").toIntOrNull() != null ->
                r.put("every_km", v.removeSuffix("km").toInt()).put("at_km", km(c) + v.removeSuffix("km").toInt())
            v.endsWith("m") && v.removeSuffix("m").toIntOrNull() != null ->
                r.put("every_months", v.removeSuffix("m").toInt()).put("due", addMonths(System.currentTimeMillis(), v.removeSuffix("m").toInt()))
            parseDate(v) != null -> r.put("due", parseDate(v))
            else -> return "I couldn't read \"${a[1]}\". Use 5000km, 12m or 2027-03-15."
        }
        val all = obj(c, "reminders").put(name, r)
        p(c).edit().putString("reminders", all.toString()).apply()
        return "Reminder set: ${due(c, name, r)}."
    }

    /** "/done oil": restarts a repeating reminder from today and this km; a one-off date is cleared. */
    fun done(c: Context, args: String): String {
        val name = args.trim().lowercase(Locale.UK).take(24)
        val all = obj(c, "reminders")
        val r = all.optJSONObject(name) ?: return if (name.isEmpty()) "Send /done oil (the reminder's name)." else "No reminder called $name. Send /remind to see them."
        if (r.has("every_km")) r.put("at_km", km(c) + r.getInt("every_km"))
        if (r.has("every_months")) r.put("due", addMonths(System.currentTimeMillis(), r.getInt("every_months")))
        if (!r.has("every_km") && !r.has("every_months")) {
            all.remove(name)
            p(c).edit().putString("reminders", all.toString()).apply()
            return "Done: $name. Set the next date with /remind $name YYYY-MM-DD."
        }
        p(c).edit().putString("reminders", all.put(name, r).toString()).apply()
        return "Done: $name. Next: ${due(c, name, r)}."
    }

    private fun reminders(c: Context): String {
        val all = obj(c, "reminders")
        if (all.length() == 0) return "No reminders yet. Send /remind oil 5000km to add one."
        return all.keys().asSequence().map { due(c, it, all.getJSONObject(it)) }.joinToString("\n")
    }

    /** The soonest reminder's key ("oil"), for the Mini App's Mark done. */
    fun nextReminderKey(c: Context): String? {
        val all = obj(c, "reminders")
        return all.keys().asSequence().minByOrNull { name ->
            val r = all.getJSONObject(name)
            val days = r.optLong("due", 0).takeIf { it > 0 }?.let { (it - System.currentTimeMillis()) / 86_400_000.0 } ?: Double.MAX_VALUE
            val kmLeft = r.optDouble("at_km", Double.NaN).takeIf { !it.isNaN() }?.let { (it - km(c)) / 30.0 } ?: Double.MAX_VALUE
            minOf(days, kmLeft)
        }
    }

    /** The soonest reminder, scored in days (km converted at the recent daily average, 30 km/day fallback). */
    fun nextReminder(c: Context, withinDays: Int? = null, withinKm: Int? = null): String? {
        val all = obj(c, "reminders")
        var best: Pair<Double, String>? = null
        for (name in all.keys()) {
            val r = all.getJSONObject(name)
            val days = r.optLong("due", 0).takeIf { it > 0 }?.let { (it - System.currentTimeMillis()) / 86_400_000.0 }
            val kmLeft = r.optDouble("at_km", Double.NaN).takeIf { !it.isNaN() }?.let { it - km(c) }
            if (withinDays != null || withinKm != null) {
                val soon = (days != null && withinDays != null && days <= withinDays) || (kmLeft != null && withinKm != null && kmLeft <= withinKm)
                if (!soon) continue
            }
            val score = minOf(days ?: Double.MAX_VALUE, kmLeft?.let { it / 30.0 } ?: Double.MAX_VALUE)
            if (best == null || score < best.first) best = score to due(c, name, r)
        }
        return best?.second
    }

    private fun due(c: Context, name: String, r: JSONObject): String {
        val bits = mutableListOf<String>()
        r.optDouble("at_km", Double.NaN).takeIf { !it.isNaN() }?.let {
            val left = (it - km(c)).roundToInt()
            bits += if (left <= 0) "${nf(-left)} km overdue" else "in ${nf(left)} km"
        }
        r.optLong("due", 0).takeIf { it > 0 }?.let {
            val d = ((it - System.currentTimeMillis()) / 86_400_000.0).let { x -> kotlin.math.ceil(x).toInt() }
            bits += when { d < 0 -> "${-d} days overdue"; d == 0 -> "today"; d == 1 -> "tomorrow"; else -> "in $d days" }
        }
        return "${name.replaceFirstChar { it.titlecase(Locale.UK) }} ${bits.joinToString(" or ")}"
    }

    private fun parseDate(s: String): Long? = try {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }.parse(s)?.time
    } catch (e: Exception) { null }

    private fun addMonths(t: Long, n: Int) = Calendar.getInstance().apply { timeInMillis = t; add(Calendar.MONTH, n) }.timeInMillis

    // ---- Hazards --------------------------------------------------------------------------------

    fun markHazard(c: Context, la: Double, lo: Double) {
        val h = arr(c, "hazards").put(JSONObject().put("la", la).put("lo", lo))
        while (h.length() > 30) h.remove(0)
        p(c).edit().putString("hazards", h.toString()).apply()
    }

    /** Index of a marked hazard within [metres], or -1. */
    fun hazardNear(c: Context, la: Double, lo: Double, metres: Float = 300f): Int {
        val h = arr(c, "hazards")
        val out = FloatArray(1)
        for (i in 0 until h.length()) {
            val o = h.getJSONObject(i)
            android.location.Location.distanceBetween(la, lo, o.optDouble("la"), o.optDouble("lo"), out)
            if (out[0] <= metres) return i
        }
        return -1
    }

    // ---- Voice notes ----------------------------------------------------------------------------

    fun addNote(c: Context, text: String) {
        val n = arr(c, "notes").put(text.filterNot { it.isISOControl() }.trim().take(300))
        while (n.length() > 5) n.remove(0)
        p(c).edit().putString("notes", n.toString()).apply()
    }

    /** The waiting voice notes, oldest first. Not cleared: [clearNotes] runs once the greeting has really been spoken. */
    fun peekNotes(c: Context): List<String> = arr(c, "notes").let { n -> (0 until n.length()).map { n.getString(it) } }

    /** Drops the first [count] notes (the ones just read); a note that arrived meanwhile waits for the next start. */
    fun clearNotes(c: Context, count: Int) {
        val n = arr(c, "notes")
        val rest = org.json.JSONArray()
        for (i in count until n.length()) rest.put(n.get(i))
        p(c).edit().putString("notes", rest.toString()).apply()
    }

    // ---- Formatting -----------------------------------------------------------------------------

    private fun km1(m: Double) = String.format(Locale.UK, "%.1f", m / 1000)
    private fun hm(secs: Long) = "${secs / 3600}:${String.format(Locale.US, "%02d", secs / 60 % 60)}"
    fun link(la: Double, lo: Double) = String.format(Locale.US, "https://maps.google.com/?q=%.5f,%.5f", la, lo)
}
