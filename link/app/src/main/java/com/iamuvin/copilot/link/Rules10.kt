package com.iamuvin.copilot.link

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/**
 * Share to car (C4): a Google Maps place or a YouTube video out of shared text. No network here: the caller follows a
 * short link only when [mayFollow] allows it, and parses where it lands again.
 * The URL shapes are [UNVERIFIED]: taken from shares seen in 2026 (maps.app.goo.gl/…, goo.gl/maps/…,
 * /maps/place/NAME/@LAT,LNG,17z/data=…!3dLAT!4dLNG, ?q=LAT,LNG, ?api=1&query=LAT%2CLNG, youtu.be/ID?si=…,
 * /watch?…&v=ID, /shorts/ID), not from a Google spec, and Google changes them without notice.
 */
object Share {
    sealed class Result
    class MapsLink(val url: String, val name: String?) : Result()
    class Coords(val la: Double, val lo: Double, val name: String?) : Result()
    class YouTube(val id: String) : Result()
    /** No Maps or YouTube link: [text] (every URL removed) is for the Pixel's Geocoder. */
    class Place(val text: String) : Result()

    const val MAX_TEXT = 2000 // shared text is cut to this before anything reads it
    const val HOPS = 3        // redirect hops the caller may follow

    private val URL = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
    private val ANY_URL = Regex("""[A-Za-z][A-Za-z0-9+.-]*:\S+""") // javascript:, intent:, http: …: never Geocoder text
    private val PARTS = Regex("""^([A-Za-z]+)://([^/?#]*)([^?#]*)(?:\?([^#]*))?""") // scheme, authority, path, query
    private val ID = Regex("""[A-Za-z0-9_-]{11}""")
    private const val NUM = """(-?\d{1,3}(?:\.\d+)?)(?![\d.])"""
    private val BANG = Regex("""!3d$NUM!4d$NUM""")
    private val AT = Regex("""@$NUM,$NUM""")
    private val Q = Regex("""[?&](?:q|query|ll)=$NUM(?:,|%2C)$NUM""", RegexOption.IGNORE_CASE)

    /**
     * [text] (cut to [MAX_TEXT]) as a [Result]: its first URL as YouTube, or a Maps link with coordinates ([Coords]) or
     * without ([MapsLink]); anything else is a [Place] of the text without its URLs, or null when nothing is left. https only.
     */
    // ponytail: only the first URL counts, and the name is the first line left once URLs go, never the /place/NAME/ segment.
    fun parse(text: String): Result? {
        val t = text.take(MAX_TEXT)
        val name = name(t)
        val url = URL.find(t)?.value ?: return name?.let(::Place)
        val (host, path, query) = https(url) ?: return name?.let(::Place)
        youTubeId(host, path, query)?.let { return YouTube(it) }
        if (!maps(host, path)) return name?.let(::Place)
        val c = coordsFromUrl(url) ?: return MapsLink(url, name)
        return Coords(c.first, c.second, name)
    }

    /** The first non-blank line of [text] once every URL-like token (any scheme) is removed, or null. */
    private fun name(text: String) = text.lineSequence().map { it.replace(ANY_URL, " ").trim() }.firstOrNull { it.isNotEmpty() }

    /** (lat, lng) written in a Maps URL: !3dLAT!4dLNG first (the place itself), then @LAT,LNG (the view), then q= / query= / ll=. Out of range is null. */
    fun coordsFromUrl(url: String): Pair<Double, Double>? {
        for (r in listOf(BANG, AT, Q)) {
            val m = r.find(url) ?: continue
            val la = m.groupValues[1].toDouble()
            val lo = m.groupValues[2].toDouble()
            if (la in -90.0..90.0 && lo in -180.0..180.0) return la to lo
        }
        return null
    }

    /**
     * A redirect hop the Pixel may follow: https with a bare host (no user info, port or backslash), and only
     * maps.app.goo.gl, or goo.gl, google.com and www.google.com with a /maps… path. Not maps.google.com (review 2026-12-22).
     */
    fun mayFollow(url: String): Boolean = https(url)?.let { (host, path) ->
        host == "maps.app.goo.gl" || (host in setOf("goo.gl", "google.com", "www.google.com") && mapsPath(path))
    } ?: false

    /** (lowercased host, path, query) of an https URL whose authority is a bare host, else null. */
    private fun https(url: String): Triple<String, String, String>? {
        val (scheme, auth, path, query) = PARTS.find(url)?.destructured ?: return null
        if (!scheme.equals("https", true) || auth.isEmpty() || auth.any { it == '@' || it == '\\' || it == ':' }) return null
        return Triple(auth.lowercase(), path, query)
    }

    private fun mapsPath(path: String) = path == "/maps" || path.startsWith("/maps/")

    private fun maps(host: String, path: String) = when (host) {
        "maps.app.goo.gl", "maps.google.com" -> true
        "goo.gl", "google.com", "www.google.com" -> mapsPath(path)
        else -> false
    }

    private fun youTubeId(host: String, path: String, query: String): String? = when (host) {
        "youtu.be" -> path.removePrefix("/").removeSuffix("/")
        "youtube.com", "www.youtube.com", "m.youtube.com" -> when {
            path == "/watch" -> query.split('&').firstOrNull { it.startsWith("v=") }?.substring(2)
            path.startsWith("/shorts/") -> path.removePrefix("/shorts/").removeSuffix("/")
            else -> null
        }
        else -> null // music.youtube.com is the Pixel's own Bluetooth music, never the car
    }?.takeIf { ID.matches(it) }
}

/**
 * The Pixel's Drive tab (C1), a mirror of the car's act rules: which controls are enabled. The car's own check is the
 * one that counts (it answers acted ok:false why:"moving"); this only greys buttons.
 */
object DriveActs {
    val ANY_SPEED = setOf("home", "status", "brief", "lim", "talk", "mute", "end") // end: End trip (1.0.4)
    // welcome: LINK.md › 1.0 lists it as parked (the name was typed); without it the Drive tab's guest box never enables.
    // dp: Remove a saved place (1.0.4). roads, spots, spot_del: Link › My Roads (1.1 I.5).
    val PARKED = setOf("say", "sp", "fuel", "done", "spin", "yt", "welcome", "dp", "roads", "spots", "spot_del", "warns", "warn_mark")

    /**
     * [a] with [q] while [driving]: ANY_SPEED always, PARKED only parked. `go` to "@lat,lng Name", "home" or a saved
     * place name (exact, as the car sent it in `places`) at any speed; free text parked only; a blank `go` never. Unknown actions never.
     */
    fun enabled(a: String, q: String, driving: Boolean, places: Set<String>): Boolean = when (a) {
        in ANY_SPEED -> true
        in PARKED -> !driving
        "go" -> q.isNotBlank() && (!driving || pinned(q.trim(), places))
        else -> false
    }

    /** The car's rule exactly (Acts.allowed, review 2026-12-22): case-insensitive names, coordinates parsed as numbers. */
    private fun pinned(q: String, places: Set<String>): Boolean {
        val t = q.lowercase()
        if (t == "home" || places.any { it.lowercase() == t }) return true
        if (!q.startsWith("@")) return false
        val xy = q.drop(1).substringBefore(' ').split(',')
        val la = xy.getOrNull(0)?.toDoubleOrNull() ?: return false
        val lo = xy.getOrNull(1)?.toDoubleOrNull() ?: return false
        return xy.size == 2 && la in -90.0..90.0 && lo in -180.0..180.0
    }
}

/** Microphone owners by priority: a crash countdown's "cancel" over Talk and the car's listen over the siren classifier. */
object Mic {
    const val NONE = 0
    const val SIREN = 1
    const val TALK = 2 // Talk and the car's listen
    const val CRASH = 3
}

/** The one microphone owner (Link integration). Called from the io, main and audio threads. */
// ponytail: a preempted owner doesn't get the mic back when the higher one releases; the caller restarts it if it wants.
class MicOwner {
    private var h = Mic.NONE
    private val pre = ArrayDeque<Int>() // every owner taken over, so two requests before a read never lose one (review)

    /** Who holds the mic now, [Mic.NONE] for nobody. */
    val holder: Int @Synchronized get() = h

    /** Granted when nobody holds it or [who] ranks at least as high; a higher [who] preempts the holder (see [preempted]). */
    @Synchronized fun request(who: Int): Boolean {
        if (h != Mic.NONE && who < h) return false
        if (h != Mic.NONE && who > h) pre.addLast(h)
        h = who
        return true
    }

    /** Frees the mic only if [who] holds it, so a preempted siren can't free the crash's mic. */
    @Synchronized fun release(who: Int) { if (h == who) h = Mic.NONE }

    /** The next owner a [request] took the mic from, for the caller to stop; each once, then null. */
    @Synchronized fun preempted(): Int? = pre.removeFirstOrNull()
}

/** Leave-by (0.11): when to leave for a calendar event, and when to ask Routes (60 and 20 min before, at most twice per event). */
object LeaveBy {
    const val SPARE_MS = 5 * 60_000L          // the knob: minutes to walk to the car and park at the other end
    val CHECKS_MIN = intArrayOf(60, 20)       // Routes asks, minutes before the start
    const val CHECK_WINDOW_MS = 5 * 60_000L   // a check is due this long after its minute, so a late alarm still runs it
    private val HM = DateTimeFormatter.ofPattern("HH:mm")

    /** The event start minus the drive ([driveS] seconds, from Routes) minus [SPARE_MS]. */
    fun leaveBy(startMs: Long, driveS: Long): Long = startMs - driveS * 1000 - SPARE_MS

    /** 60 or 20 when [now] is in [start − N min, start − N min + 5 min) and N is not in [done], else null. */
    fun due(startMs: Long, now: Long, done: Set<Int>): Int? =
        CHECKS_MIN.firstOrNull { n -> n !in done && now - (startMs - n * 60_000L) in 0 until CHECK_WINDOW_MS }

    const val TICK_MS = 15 * 60_000L // the calendar scan while nothing is near
    const val EXACT_MS = 6 * 60_000L // an inexact alarm fires up to 3/4 of its delay late: 6 min out, it still lands in the 5 min window

    /**
     * The next alarm (wall clock) for the check minutes in [checks] (start − N min, not done). Over [EXACT_MS] away: half the
     * way there (at most [TICK_MS]), so even 3/4 late it lands before the minute; within it: the minute itself. Never
     * under a minute from [now], so a stale minute can't spin.
     */
    fun wake(checks: List<Long>, now: Long): Long {
        val t = checks.filter { it > now }.minOrNull() ?: return now + TICK_MS
        val at = if (t - now <= EXACT_MS) t else now + minOf(TICK_MS, (t - now) / 2)
        return maxOf(at, now + 60_000L)
    }

    /** "Leave by 08:15 for Dentist at 09:00 (40 min)", 24-hour clock in [zone]. */
    fun line(title: String, leaveMs: Long, startMs: Long, driveMin: Int, zone: ZoneId): String =
        "Leave by ${hm(leaveMs, zone)} for $title at ${hm(startMs, zone)} ($driveMin min)"

    private fun hm(ms: Long, zone: ZoneId) = HM.format(Instant.ofEpochMilli(ms).atZone(zone))
}

/**
 * Full Power step-down by PowerManager thermal status (1.0.0 final). MODERATE: no live video, Vision's detection at
 * 10 Hz instead of 15. SEVERE: Vision and every camera and sound AI off. Crash detection (accelerometer + GPS) is never
 * gated by heat: no function here may switch it off.
 */
object Thermal {
    // PowerManager.THERMAL_STATUS_* values.
    const val NONE = 0
    const val LIGHT = 1
    const val MODERATE = 2
    const val SEVERE = 3
    const val CRITICAL = 4
    const val EMERGENCY = 5
    const val SHUTDOWN = 6

    fun fullPower(charging: Boolean, status: Int) = charging && status < SEVERE
    fun vision(status: Int) = status < SEVERE
    fun cameraAndSound(status: Int) = status < SEVERE
    /** The live camera view (port 7016) may run. */
    fun video(status: Int) = status < MODERATE
    /** Vision's detection gap: 67 ms (15 Hz), 100 ms (10 Hz) from MODERATE. */
    fun visionGapMs(status: Int) = if (status >= MODERATE) 100L else 67L
    /** Vision Live's pass gap: 33 ms (30 passes/s), 50 ms ([slow]: 20/s, LiveRate); from MODERATE half that rate. */
    fun liveGapMs(status: Int, slow: Boolean) = (if (slow) 50L else 33L) * (if (status >= MODERATE) 2 else 1)
}

/**
 * Live camera view (7016), parked only: null when it may run, else why not (logged). [kmh] is LinkService.kmhNow(): -1
 * with no fresh fix, allowed only with [parked]; NaN counts as moving. [parked]: a snap saying parked on this 7014 session.
 */
object LiveView {
    fun why(on: Boolean, linked: Boolean, parked: Boolean, kmh: Float, heat: Int): String? = when {
        !on -> "switched off"
        !linked -> "no car link"
        !parked -> "not parked"
        !(kmh < 1f) -> "moving"
        !Thermal.video(heat) -> "hot"
        else -> null
    }
}

/** alert {k: hot} once per SEVERE spell while Vision is wanted (switch on, Camera check ticked, car linked, on the charger). */
class Hot {
    private var sent = false

    /** True once when a SEVERE (or hotter) [status] pauses a wanted Vision; cooler than SEVERE re-arms. */
    fun feed(status: Int, wanted: Boolean): Boolean {
        if (status < Thermal.SEVERE) { sent = false; return false }
        if (!wanted || sent) return false
        sent = true
        return true
    }
}

/** Camera time-sharing (0.10) when the Pixel has no concurrent front + back pair: (front, back). */
object Cameras {
    // The knobs: the driver's face matters most at night and on long drives; the road the rest of the time.
    const val NIGHT_FROM = 21
    const val NIGHT_TO = 5
    const val LONG_DRIVE_MIN = 90

    /** Both when [concurrent]; else the front from 21:00 to 04:59 or after 90 min driving, the back otherwise (exactly one). */
    fun plan(concurrent: Boolean, hour: Int, drivingMin: Int): Pair<Boolean, Boolean> {
        if (concurrent) return true to true
        val front = hour >= NIGHT_FROM || hour < NIGHT_TO || drivingMin >= LONG_DRIVE_MIN
        return front to !front
    }
}

/**
 * Guardian Eye (0.10) on ML Kit face frames. The yaw baseline is the median yaw of the 30 s from the first face frame
 * with a yaw. At 20 km/h or more: both eyes under 0.3 for 1.5 s is "fatigue2" (once per closure); closures of 0.5 s or
 * more (first to last closed frame) are counted at their end, and 3 starting within 60 s (inclusive) is "fatigue1",
 * then the count starts again; yaw more than 30° off the baseline for 3 s is "distract" (once per turn-away). A null
 * or NaN eye counts as open, a null or NaN yaw as looking ahead. No face: nothing is said, an eye closure ends uncounted, and
 * the turn-away timer keeps running for up to 30 s (a head turned far loses the face) and resets after 30 s. Below 20 km/h nothing is said and the timers reset, but
 * the baseline keeps building.
 */
class Fatigue {
    private var baseFrom: Long? = null
    private val yaws = ArrayList<Float>()
    var baseline: Float? = null; private set
    private var lastFace: Long? = null
    private var closedSince: Long? = null
    private var lastClosed = 0L
    private var longFired = false
    private val closures = ArrayDeque<Long>() // start times of counted closures
    private var awaySince: Long? = null
    private var awayFired = false

    fun feed(tMs: Long, kmh: Float, face: Boolean, leftOpen: Float?, rightOpen: Float?, yaw: Float?): String? {
        if (!face) {
            closedSince = null; longFired = false // "continuously closed" needs every frame seen, so a lost face ends a closure uncounted
            val seen = lastFace
            if (seen != null && tMs - seen >= NO_FACE_MS) reset()
            return null
        }
        lastFace = tMs
        val y = yaw?.takeIf { it.isFinite() }
        if (baseline == null && y != null) {
            val from = baseFrom ?: tMs.also { baseFrom = it }
            if (tMs - from < BASELINE_MS) yaws += y else baseline = median(yaws)
        }
        if (!(kmh >= MIN_KMH)) { reset(); return null } // NaN speed counts as slow
        val closed = leftOpen != null && rightOpen != null && leftOpen < CLOSED && rightOpen < CLOSED
        return eyes(tMs, closed) ?: look(tMs, y)
    }

    private fun eyes(t: Long, closed: Boolean): String? {
        val since = closedSince
        if (closed) {
            lastClosed = t
            if (since == null) { closedSince = t; return null }
            if (!longFired && t - since >= LONG_CLOSE_MS) { longFired = true; return "fatigue2" }
            return null
        }
        if (since == null) return null
        closedSince = null; longFired = false
        if (lastClosed - since < CLOSURE_MS) return null
        closures.addLast(since)
        while (closures.first() < since - WINDOW_MS) closures.removeFirst()
        if (closures.size < CLOSURES) return null
        closures.clear()
        return "fatigue1"
    }

    private fun look(t: Long, yaw: Float?): String? {
        val b = baseline
        if (b == null || yaw == null || abs(yaw - b) <= AWAY_DEG) { awaySince = null; awayFired = false; return null }
        val since = awaySince ?: t.also { awaySince = it }
        if (awayFired || t - since < AWAY_MS) return null
        awayFired = true
        return "distract"
    }

    /** The below-speed reset; public so Ai can apply it to a frame it skips unread below [MIN_KMH] (no face model run). */
    fun reset() { closedSince = null; longFired = false; awaySince = null; awayFired = false }

    private fun median(v: List<Float>): Float {
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    companion object {
        // Calibration knobs (todo 0.10). The real Pixel session with a face in front of the camera tunes these.
        const val MIN_KMH = 20f
        const val CLOSED = 0.3f
        const val LONG_CLOSE_MS = 1500L
        const val CLOSURE_MS = 500L
        const val CLOSURES = 3
        const val WINDOW_MS = 60_000L
        const val AWAY_DEG = 30f
        const val AWAY_MS = 3000L
        const val NO_FACE_MS = 30_000L
        const val BASELINE_MS = 30_000L
    }
}

/** Siren Alert (0.10): YAMNet siren score in two windows in a row at speed, not paused (Captain listening), then a cooldown. */
// minKmh is public: Ai skips the classifier below it.
class SirenGate(private val threshold: Float = 0.5f, val minKmh: Float = 10f, private val cooldownMs: Long = 60_000L) {
    private var prevHot = false
    private var lastFire: Long? = null

    /** One classifier window: true when this and the previous window were hot and [cooldownMs] has passed since the last true. */
    fun feed(score: Float, kmh: Float, now: Long, paused: Boolean): Boolean {
        val hot = !paused && kmh >= minKmh && score >= threshold
        val pair = hot && prevHot
        prevHot = hot
        val last = lastFire
        if (!pair || (last != null && now - last < cooldownMs)) return false
        lastFire = now
        prevHot = false // the next alert needs a fresh pair
        return true
    }

    /** A skipped (slow) stretch breaks the pair: one hot window before it and one after must not fire (review 2026-12-22). */
    fun reset() { prevHot = false }
}

/**
 * Forward collision warning (0.10) from the tracked box's height: time to contact = h / (dh/dt), dh/dt a least-squares
 * line over the last 1 s (3 samples or more). Warns once per approach; re-arms when the time to contact goes over 4 s
 * (or the box stops growing) or the box is [lost].
 */
// ponytail: box height alone, no lane or ego-motion model; a car cutting in close and shrinking reads as safe.
class Ttc {
    private val hs = ArrayDeque<Pair<Long, Float>>()
    private var armed = true

    /** [h] box height and [cx] box centre x as fractions of the frame, [kmh] our speed. True once when a warning is due. */
    fun feed(tMs: Long, h: Float, cx: Float, kmh: Float): Boolean {
        if (!h.isFinite() || !cx.isFinite()) return false
        hs.addLast(tMs to h)
        while (hs.first().first < tMs - FIT_MS) hs.removeFirst()
        val ttc = ttc()
        if (ttc > REARM_S) armed = true
        if (!armed || !(kmh >= MIN_KMH) || cx < CX_FROM || cx > CX_TO || h <= MIN_H || ttc <= 0.0 || ttc >= WARN_S) return false
        armed = false
        return true
    }

    /** The box is gone (or a different one): forget it and re-arm. */
    fun lost() { hs.clear(); armed = true }

    // Seconds to contact by the newest height, +Inf with too few samples or a box that isn't growing.
    private fun ttc(): Double {
        if (hs.size < MIN_SAMPLES) return Double.POSITIVE_INFINITY
        val t0 = hs.first().first
        val mt = hs.sumOf { (it.first - t0) / 1000.0 } / hs.size
        val mh = hs.sumOf { it.second.toDouble() } / hs.size
        var num = 0.0
        var den = 0.0
        for ((t, h) in hs) { val dt = (t - t0) / 1000.0 - mt; num += dt * (h - mh); den += dt * dt }
        if (den == 0.0 || num <= 0.0) return Double.POSITIVE_INFINITY
        return hs.last().second / (num / den)
    }

    companion object {
        // Calibration knobs: a real drive's box heights beat these.
        const val MIN_KMH = 30f
        const val CX_FROM = 1f / 3
        const val CX_TO = 2f / 3
        const val MIN_H = 0.15f
        const val WARN_S = 2.0
        const val REARM_S = 4.0
        const val FIT_MS = 1000L
        const val MIN_SAMPLES = 3
    }
}

/** Speed sign reading (0.10): a Sri Lankan limit read twice within 3 s, said once until another limit is confirmed or 30 s pass. */
class Signs {
    private val seen = HashMap<Int, Long>() // the last time each limit was read
    private var said: Int? = null
    private var saidAt = 0L

    /** One OCR'd number: the limit when it is confirmed now, else null. */
    fun feed(value: Int, now: Long): Int? {
        if (value !in LIMITS) return null
        val prev = seen.put(value, now)
        if (prev == null || now - prev > PAIR_MS) return null
        if (value == said && now - saidAt < REPEAT_MS) return null
        said = value
        saidAt = now
        return value
    }

    companion object {
        val LIMITS = setOf(40, 50, 60, 70, 80, 100)
        const val PAIR_MS = 3000L
        const val REPEAT_MS = 30_000L
    }
}

/**
 * The same alert `k` at most every 10 s from the Pixel (LINK.md › alert), the car's AlertGate mirrored. Synchronized:
 * Guardian Eye, Vision and the siren feed it from their own threads. Per k only, so a fatigue 2 inside 10 s of a fatigue 1 waits.
 */
class AlertGate(private val gapMs: Long = 10_000L) {
    private val last = HashMap<String, Long>()

    /** True (and the clock restarts) when [k] was never allowed or last allowed [gapMs] or more ago; a refusal leaves the clock alone. */
    @Synchronized fun allow(k: String, now: Long): Boolean {
        val l = last[k]
        if (l != null && now - l < gapMs) return false
        last[k] = now
        return true
    }
}

/**
 * Crash, ANR and low-memory lines for the car's HQ › System (LINK.md › diag): class names, frames, times and numbers
 * only; never an exception message, ApplicationExitInfo's description or any user data.
 */
object Diag {
    const val MAX = 200
    private val TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    /** "java.lang.IllegalStateException at com.x.Y.z:42": the class and the top frame, built by hand (no file, no message). */
    fun crash(e: Throwable): String {
        val f = e.stackTrace.firstOrNull()
        return (e.javaClass.name + (f?.let { " at ${it.className}.${it.methodName}:${it.lineNumber}" } ?: "")).take(150)
    }

    /** The label of an ApplicationExitInfo reason we report (crash, native crash, ANR, low-memory kill), else null. */
    fun reason(r: Int): String? = when (r) {
        android.app.ApplicationExitInfo.REASON_CRASH -> "crash"
        android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
        android.app.ApplicationExitInfo.REASON_ANR -> "ANR"
        android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "low-memory kill"
        else -> null
    }

    /** "Link crash 2026-12-22 14:03:07 imp 125 pss 210 MB rss 380 MB · <crash>": pss/rss (KB in) only when known; at most [MAX]. */
    fun exit(label: String, tsMs: Long, zone: ZoneId, importance: Int, pssKb: Long, rssKb: Long, crash: String?): String {
        val b = StringBuilder("Link ").append(label).append(' ').append(TS.format(Instant.ofEpochMilli(tsMs).atZone(zone)))
            .append(" imp ").append(importance)
        if (pssKb > 0) b.append(" pss ").append(pssKb / 1024).append(" MB")
        if (rssKb > 0) b.append(" rss ").append(rssKb / 1024).append(" MB")
        if (crash != null) b.append(" · ").append(crash)
        return b.toString().take(MAX)
    }
}

/**
 * 0.10 test mode (Uvin, 2026-12-22): Guardian Eye, Siren and Vision checked while parked, never by driving badly. On
 * only after start() while parked, with the car on, for at most [maxMs]; real movement or car off ends it. While on,
 * the AI rules see [KMH], above every speed floor, and each alert says it is a test.
 */
class TestMode(private val maxMs: Long = 15 * 60_000L) {
    private var since = 0L

    /** Starts it; refused (false) while moving or with the car off. [now] is elapsedRealtime. */
    @Synchronized fun start(now: Long, moving: Boolean, carOn: Boolean): Boolean {
        if (moving || !carOn) return false
        since = now
        return true
    }

    @Synchronized fun stop() { since = 0L }

    /** On right now; moving or car off also ends it for good (start() again to resume). */
    @Synchronized fun on(now: Long, moving: Boolean, carOn: Boolean): Boolean {
        if (since == 0L) return false
        if (moving || !carOn || now - since >= maxMs) { since = 0L; return false }
        return true
    }

    /** Whole minutes left, for Settings. */
    @Synchronized fun minutesLeft(now: Long): Int = if (since == 0L) 0 else ((maxMs - (now - since) + 59_999) / 60_000).toInt().coerceAtLeast(0)

    companion object { const val KMH = 40f } // above Fatigue (20), SirenGate (10) and Ttc (30)
}

