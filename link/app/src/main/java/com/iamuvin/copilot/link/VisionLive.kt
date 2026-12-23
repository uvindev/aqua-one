package com.iamuvin.copilot.link

import java.math.BigDecimal
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Pixel Vision Live (docs/VISION-LIVE-PROMPT.md, LINK.md › Pixel Vision Live): the pure parts, all JVM-tested. Camera
 * geometry, the mount angle from gravity, distance, the Kalman tracker, the datagram plaintext, the rate ladder and the
 * parked detection log. Ai owns the camera and the detector; LinkService owns the sockets.
 */
object Live {
    /** Model label → (wire k, real width in metres). The widths are the brief's: calibration knobs. */
    private val CLASSES = mapOf(
        "car" to ("car" to 1.8), "bus" to ("bus" to 2.5), "truck" to ("truck" to 2.4), "motorcycle" to ("moto" to 0.8),
        "bicycle" to ("bike" to 0.6), "person" to ("person" to 0.5))
    val LABELS = CLASSES.keys.toList() // the LIVE_STREAM detector's allowlist, in the model's own spelling
    fun k(label: String) = CLASSES[label]?.first
    fun widthM(label: String) = CLASSES[label]?.second

    const val MAX = 12 // objects per pass, nearest first
    const val MAX_PLAIN = 1000 // bytes: the plaintext stays under 1 KB

    /** Two decimals, shortest form: 18.40 → "18.4", 0.00 and −0.00 → "0", −0.25 → "-0.25" (the LINK.md vector's spelling). */
    fun num(v: Double): String = BigDecimal.valueOf(Math.round(v * 100), 2).stripTrailingZeros().toPlainString()

    /** One object as the datagram's `[id,k,x,Z,vx,vZ]`. */
    fun row(id: Int, k: String, x: Double, z: Double, vx: Double, vz: Double) =
        "[$id,\"$k\",${num(x)},${num(z)},${num(vx)},${num(vz)}]"

    /**
     * The `o` array: confirmed [tracks] (nearest first, as LiveTracker returns them), at most [MAX], in the car's frame:
     * x + [offsetM] (the camera's offset right of the centre line), Z − [bumperM] (camera to front bumper).
     */
    fun objs(tracks: List<LiveTracker.T>, bumperM: Double, offsetM: Double): String {
        val b = StringBuilder(16 + 40 * min(tracks.size, MAX)).append('[')
        var n = 0
        for (t in tracks) {
            if (n == MAX) break
            if (!t.x.isFinite() || !t.z.isFinite() || !t.vx.isFinite() || !t.vz.isFinite()) continue
            val r = row(t.id, t.k, t.x + offsetM, t.z - bumperM, t.vx, t.vz)
            if (b.length + r.length + 64 > MAX_PLAIN) break // nearest first: the farthest go
            if (n++ > 0) b.append(',')
            b.append(r)
        }
        return b.append(']').toString()
    }

    /** The datagram (and objv) plaintext: `{"s":seq,"t":capture ns,"o":[...]}`. */
    fun plain(seq: Long, tNs: Long, o: String) = "{\"s\":$seq,\"t\":$tNs,\"o\":$o}"
}

/** The analysis frame's intrinsics, in its upright pixels. */
class Cam(val fx: Double, val fy: Double, val cx: Double, val cy: Double) {
    override fun toString() = String.format(java.util.Locale.US, "fx %.1f fy %.1f cx %.1f cy %.1f", fx, fy, cx, cy)
}

/**
 * The bound camera's characteristics that the intrinsics need, as plain numbers (CameraCharacteristics in Ai). [cal] is
 * LENS_INTRINSIC_CALIBRATION [fx, fy, cx, cy, s] (pre-correction active array pixels) or null; [focalMm] the first
 * LENS_INFO_AVAILABLE_FOCAL_LENGTHS; [physW]/[physH] SENSOR_INFO_PHYSICAL_SIZE (the pixel array's); [pixW]/[pixH]
 * SENSOR_INFO_PIXEL_ARRAY_SIZE; act* SENSOR_INFO_ACTIVE_ARRAY_SIZE and pre* PRE_CORRECTION_ACTIVE_ARRAY_SIZE's origin, both
 * in pixel array coordinates; [orientation] SENSOR_ORIENTATION.
 */
class Lens(val cal: FloatArray?, val focalMm: Float, val physW: Float, val physH: Float, val pixW: Int, val pixH: Int,
           val actL: Int, val actT: Int, val actW: Int, val actH: Int, val preL: Int, val preT: Int, val orientation: Int)

object Intrinsics {
    /** CameraX's turn of a back camera's frame to upright for a target rotation of [rotation] × 90°. */
    fun rotDeg(orientation: Int, rotation: Int) = ((orientation - rotation * 90) % 360 + 360) % 360

    /**
     * Intrinsics of a [frameW]×[frameH] upright frame that CameraX turned by [rotDeg] from the sensor. The stream is a
     * centred crop of the active array at the stream's aspect, scaled; LENS_INTRINSIC_CALIBRATION when present, else
     * derived from the focal length and the physical size (centre at the array's centre). Null when nothing usable.
     */
    fun of(l: Lens, frameW: Int, frameH: Int, rotDeg: Int): Cam? {
        val side = rotDeg % 180 != 0
        val sw = (if (side) frameH else frameW).toDouble() // the stream as the sensor sees it
        val sh = (if (side) frameW else frameH).toDouble()
        if (l.actW <= 0 || l.actH <= 0 || sw <= 0 || sh <= 0) return null
        val cropW: Double; val cropH: Double
        if (l.actW / l.actH.toDouble() > sw / sh) { cropH = l.actH.toDouble(); cropW = cropH * sw / sh } else { cropW = l.actW.toDouble(); cropH = cropW * sh / sw }
        val left = (l.actW - cropW) / 2; val top = (l.actH - cropH) / 2
        val c = l.cal?.takeIf { it.size >= 4 && it[0] > 0f && it[1] > 0f }
        val fxa: Double; val fya: Double; val cxa: Double; val cya: Double
        if (c != null) {
            fxa = c[0].toDouble(); fya = c[1].toDouble()
            cxa = c[2] + l.preL - l.actL.toDouble(); cya = c[3] + l.preT - l.actT.toDouble()
        } else {
            if (!(l.focalMm > 0f) || !(l.physW > 0f) || !(l.physH > 0f) || l.pixW <= 0 || l.pixH <= 0) return null
            fxa = l.focalMm.toDouble() * l.pixW / l.physW; fya = l.focalMm.toDouble() * l.pixH / l.physH
            cxa = l.actW / 2.0; cya = l.actH / 2.0
        }
        val s = sw / cropW
        val fx = fxa * s; val fy = fya * s; val cx = (cxa - left) * s; val cy = (cya - top) * s
        return when (rotDeg) {
            90 -> Cam(fy, fx, sh - cy, cx)
            180 -> Cam(fx, fy, sw - cx, sh - cy)
            270 -> Cam(fy, fx, cy, sw - cx)
            else -> Cam(fx, fy, cx, cy)
        }
    }
}

/**
 * Gravity (TYPE_GRAVITY at 50 Hz, device axes, pointing up) low-passed over 1 s: the camera's pitch and roll. Fed on the
 * sensor thread; [up] read on any.
 */
class Mount(private val tauNs: Long = 1_000_000_000L) {
    @Volatile var up: DoubleArray? = null; private set
    private var at = 0L

    fun feed(tNs: Long, x: Float, y: Float, z: Float) {
        val u = up
        if (u == null || tNs <= at || tNs - at > 5 * tauNs) { up = doubleArrayOf(x.toDouble(), y.toDouble(), z.toDouble()); at = tNs; return }
        val a = 1 - exp(-(tNs - at).toDouble() / tauNs)
        up = doubleArrayOf(u[0] + a * (x - u[0]), u[1] + a * (y - u[1]), u[2] + a * (z - u[2]))
        at = tNs
    }

    companion object {
        /** The target rotation (Surface.ROTATION_0..3) that turns the back camera's frame upright to the world for [u]. */
        fun rotation(u: DoubleArray): Int = if (abs(u[1]) >= abs(u[0])) (if (u[1] >= 0) 0 else 2) else (if (u[0] >= 0) 1 else 3)

        /**
         * (pitch, roll) in radians for an upright frame at target [rotation]. Pitch: the optical axis (device −Z) below the
         * horizon, + down. Roll: the angle from the frame's down to gravity's down, + toward the frame's right; undoing it
         * is a turn of the frame by +roll about (cx, cy).
         */
        fun pitchRoll(u: DoubleArray, rotation: Int): Pair<Double, Double> {
            val n = sqrt(u[0] * u[0] + u[1] * u[1] + u[2] * u[2])
            if (!(n > 0)) return 0.0 to 0.0
            // The frame's right and down in device axes: (x axis, y axis) as ±X/±Y.
            val (ix, iy) = when (rotation) { 1 -> -u[1] to -u[0]; 2 -> -u[0] to u[1]; 3 -> u[1] to u[0]; else -> u[0] to -u[1] }
            return asin((u[2] / n).coerceIn(-1.0, 1.0)) to atan2(-ix, -iy)
        }
    }
}

/** One pass's camera: intrinsics, mount and the camera height setting. */
class Geo(val cam: Cam, val pitch: Double, val roll: Double, val h: Double) {
    /** The horizon row: cy − fy·tan(pitch). */
    fun horizon() = cam.cy - cam.fy * tan(pitch)

    /**
     * (x, Z) in the road frame, metres, from the camera (x right, Z ahead), for a box of [label]; null for a class we
     * don't track or a degenerate box. Roll undone first: the axis-aligned box of a rectangle turned by roll gives back
     * the rectangle's own centre, width and height. Z: the ground method when its angle is over 0.5°, blended into the
     * width method by a = clamp((40 − Z_w) / 20, 0, 1); x = Z·(u − cx)/fx.
     */
    fun locate(label: String, l: Float, t: Float, r: Float, b: Float): DoubleArray? {
        val wm = Live.widthM(label) ?: return null
        if (!(r > l) || !(b > t)) return null
        val c = cos(roll); val s = abs(sin(roll))
        val bw = (r - l).toDouble(); val bh = (b - t).toDouble()
        val den = c * c - s * s
        var w = if (den > 0.5) (bw * c - bh * s) / den else bw
        var hh = if (den > 0.5) (bh * c - bw * s) / den else bh
        if (!(w > 0) || !(hh > 0)) { w = bw; hh = bh }
        val du = (l + r) / 2.0 - cam.cx; val dv = (t + b) / 2.0 - cam.cy
        val u = cam.cx + du * cos(roll) - dv * sin(roll) // turned by +roll: gravity's down back to the frame's down
        val vMid = cam.cy + du * sin(roll) + dv * cos(roll)
        val zw = cam.fx * wm / w
        val ang = pitch + atan((vMid + hh / 2 - cam.cy) / cam.fy)
        val a = if (ang > MIN_ANGLE) ((40 - zw) / 20).coerceIn(0.0, 1.0) else 0.0
        val z = if (a > 0) a * (h / tan(ang)) + (1 - a) * zw else zw
        return doubleArrayOf(z * (u - cam.cx) / cam.fx, z)
    }

    companion object { val MIN_ANGLE = Math.toRadians(0.5) }
}

/** A constant-velocity Kalman filter on one axis: (position, velocity), covariance [p00 p01; p01 p11]. */
class Kf(var p: Double, var v: Double = 0.0, r: Double, private val q: Double) {
    private var p00 = r; private var p01 = 0.0; private var p11 = V0 * V0

    fun predict(dt: Double) {
        if (!(dt > 0)) return
        p += v * dt
        val dt2 = dt * dt
        p00 += 2 * dt * p01 + dt2 * p11 + q * dt2 * dt2 / 4
        p01 += dt * p11 + q * dt2 * dt / 2
        p11 += q * dt2
    }

    fun update(z: Double, r: Double) {
        val s = p00 + r
        val k0 = p00 / s; val k1 = p01 / s
        val y = z - p
        p += k0 * y; v += k1 * y
        p11 -= k1 * p01; p01 *= 1 - k0; p00 *= 1 - k0
    }

    companion object { const val V0 = 10.0 } // m/s: the first velocity's spread
}

/**
 * Tracks in the road frame (VISION-LIVE-PROMPT.md › 3): one Kalman per track and axis, σ = 0.3 m + 0.04·Z. Matching per
 * pass: IoU ≥ 0.3 in the image first (greedy, best first), then the nearest in road space within 2 m + 0.1·Z. A track
 * is confirmed after 3 hits in its last 5 updates and stays confirmed (coasting included) until 0.6 s without a hit,
 * when it is dropped. Class: the most common of its last 10 labels. One thread.
 */
class LiveTracker {
    class Det(val label: String, val l: Float, val t: Float, val r: Float, val b: Float, val x: Double, val z: Double)

    class T(val id: Int, d: Det, val at0: Long) {
        internal val kx = Kf(d.x, r = sq(sigma(d.z)), q = Q_X)
        internal val kz = Kf(d.z, r = sq(sigma(d.z)), q = Q_Z)
        internal var l = d.l; internal var t = d.t; internal var r = d.r; internal var b = d.b
        internal var at = at0 // the state's time, ns
        internal var hitAt = at0
        internal var hits = 1 // the last 5 updates, newest in bit 0
        internal val labels = ArrayDeque<String>()
        var shown = false; internal set
        val x get() = kx.p
        val z get() = kz.p
        val vx get() = kx.v
        val vz get() = kz.v
        var k = ""; internal set

        internal fun label(s: String) {
            labels.addLast(s)
            while (labels.size > 10) labels.removeFirst()
            val counts = labels.groupingBy { it }.eachCount()
            val best = counts.values.max()
            k = Live.k(labels.last { counts[it] == best })!! // ties: the most recent of them
        }
    }

    private val tracks = ArrayList<T>()
    private var next = 1

    /** One pass at capture time [tNs] with its detections; the confirmed tracks, nearest first. */
    fun feed(tNs: Long, dets: List<Det>): List<T> {
        tracks.removeAll { tNs - it.hitAt > COAST_NS }
        for (tr in tracks) {
            val dt = (tNs - tr.at) / 1e9
            tr.kx.predict(dt); tr.kz.predict(dt); if (dt > 0) tr.at = tNs
        }
        val ds = dets.filter { Live.k(it.label) != null && it.z.isFinite() && it.x.isFinite() && it.z > 0 }
        val got = HashMap<Det, T>()
        val used = HashSet<T>()
        val byIou = ArrayList<Triple<Double, T, Det>>()
        for (tr in tracks) for (d in ds) iou(tr, d).let { if (it >= IOU_MIN) byIou += Triple(it, tr, d) }
        byIou.sortByDescending { it.first }
        for ((_, tr, d) in byIou) if (d !in got && tr !in used) { got[d] = tr; used += tr }
        val byRoad = ArrayList<Triple<Double, T, Det>>()
        for (tr in tracks) if (tr !in used) for (d in ds) if (d !in got) {
            val dist = sqrt(sq(tr.x - d.x) + sq(tr.z - d.z))
            if (dist <= 2 + 0.1 * tr.z) byRoad += Triple(dist, tr, d)
        }
        byRoad.sortBy { it.first }
        for ((_, tr, d) in byRoad) if (d !in got && tr !in used) { got[d] = tr; used += tr }
        for (tr in tracks) if (tr !in used) tr.hits = (tr.hits shl 1) and 0x1f
        for (d in ds) {
            val tr = got[d]
            if (tr == null) { tracks += T(next++, d, tNs).also { it.label(d.label) }; continue }
            val r = sq(sigma(d.z))
            tr.kx.update(d.x, r); tr.kz.update(d.z, r)
            tr.l = d.l; tr.t = d.t; tr.r = d.r; tr.b = d.b
            tr.hitAt = tNs
            tr.hits = ((tr.hits shl 1) or 1) and 0x1f
            tr.label(d.label)
        }
        for (tr in tracks) if (!tr.shown && Integer.bitCount(tr.hits) >= 3) tr.shown = true
        return tracks.filter { it.shown }.sortedBy { it.z }
    }

    private fun iou(a: T, d: Det): Double {
        val w = min(a.r, d.r) - max(a.l, d.l)
        val h = min(a.b, d.b) - max(a.t, d.t)
        if (w <= 0f || h <= 0f) return 0.0
        val i = w.toDouble() * h
        return i / ((a.r - a.l).toDouble() * (a.b - a.t) + (d.r - d.l).toDouble() * (d.b - d.t) - i)
    }

    companion object {
        const val IOU_MIN = 0.3
        const val COAST_NS = 600_000_000L
        // Process noise, (m/s²)²: how hard a car can brake or swerve between passes. Calibration knobs.
        const val Q_Z = 9.0
        const val Q_X = 2.0
        fun sigma(z: Double) = 0.3 + 0.04 * abs(z)
        private fun sq(v: Double) = v * v
    }
}

/**
 * The capture clock of a frame's sensor timestamp (VISION-LIVE-PROMPT.md › 1.7): whichever of elapsedRealtimeNanos and
 * nanoTime it trails by 0–300 ms on arrival; boot time first when both do.
 */
object SensorClock {
    const val NONE = 0
    const val BOOT = 1 // elapsedRealtimeNanos
    const val MONO = 2 // System.nanoTime
    private const val MAX_NS = 300_000_000L

    fun pick(ts: Long, bootNs: Long, monoNs: Long): Int = when {
        bootNs - ts in 0..MAX_NS -> BOOT
        monoNs - ts in 0..MAX_NS -> MONO
        else -> NONE
    }

    /** [ts] on the elapsedRealtimeNanos clock; with no clock found, the arrival time. */
    fun boot(clock: Int, ts: Long, bootNs: Long, monoNs: Long) = when (clock) {
        BOOT -> ts
        MONO -> ts + (bootNs - monoNs)
        else -> bootNs
    }
}

/**
 * The pass rate (VISION-LIVE-PROMPT.md › 2.5): 30 passes a second; 20 once the rolling mean of the last [N] inference
 * times goes over 30 ms, 30 again under 25 ms. The heat ladder (Thermal.liveGapMs) applies on top. One thread.
 */
class LiveRate {
    private val ms = IntArray(N)
    private var n = 0
    @Volatile var slow = false; private set

    /** One inference time; true when the rate changed. */
    fun feed(inferMs: Int): Boolean {
        ms[n % N] = inferMs; n++
        val m = ms.take(min(n, N)).average()
        val was = slow
        if (!slow && m > SLOW_MS) slow = true else if (slow && m < FAST_MS) slow = false
        return slow != was
    }

    fun mean() = if (n == 0) 0.0 else ms.take(min(n, N)).average()

    companion object {
        const val N = 30
        const val SLOW_MS = 30.0
        const val FAST_MS = 25.0

        /** Nearest-rank percentile [p] (0–100) of [xs]; 0 for none. */
        fun pct(xs: List<Int>, p: Int): Int {
            if (xs.isEmpty()) return 0
            val s = xs.sorted()
            return s[((p / 100.0 * s.size).let { kotlin.math.ceil(it).toInt() } - 1).coerceIn(0, s.size - 1)]
        }
    }
}

/**
 * The parked detection log (VISION-LIVE-PROMPT.md › 7.6): one line per pass, raw detections in full-frame pixels with
 * the pass's camera, so a replay rebuilds the geometry. In app storage only (no backup), never uploaded.
 * `<capture ns> <kind 0 full|1 crop> <fx> <fy> <cx> <cy> <pitch rad> <roll rad> <h m>[|label,l,t,r,b]...`
 */
object VLog {
    class Pass(val tNs: Long, val kind: Int, val geo: Geo, val boxes: List<Box>)

    fun line(tNs: Long, kind: Int, g: Geo, boxes: List<Box>): String {
        val b = StringBuilder(96 + 40 * boxes.size)
        b.append(tNs).append(' ').append(kind)
        for (v in doubleArrayOf(g.cam.fx, g.cam.fy, g.cam.cx, g.cam.cy)) b.append(' ').append(String.format(java.util.Locale.US, "%.2f", v))
        b.append(' ').append(String.format(java.util.Locale.US, "%.5f %.5f %.3f", g.pitch, g.roll, g.h))
        for (x in boxes) b.append('|').append(x.label).append(',').append(String.format(java.util.Locale.US, "%.1f,%.1f,%.1f,%.1f", x.l, x.t, x.r, x.b))
        return b.append('\n').toString()
    }

    fun parse(line: String): Pass? = try {
        val parts = line.trim().split('|')
        val h = parts[0].split(' ')
        val geo = Geo(Cam(h[2].toDouble(), h[3].toDouble(), h[4].toDouble(), h[5].toDouble()), h[6].toDouble(), h[7].toDouble(), h[8].toDouble())
        Pass(h[0].toLong(), h[1].toInt(), geo, parts.drop(1).map { p ->
            val f = p.split(',')
            Box(f[0], f[1].toFloat(), f[2].toFloat(), f[3].toFloat(), f[4].toFloat())
        })
    } catch (e: RuntimeException) { null }

    /** A pass's boxes as tracker detections, through [g]. */
    fun dets(g: Geo, boxes: List<Box>): List<LiveTracker.Det> = boxes.mapNotNull { x ->
        g.locate(x.label, x.l, x.t, x.r, x.b)?.let { LiveTracker.Det(x.label, x.l, x.t, x.r, x.b, it[0], it[1]) }
    }

    const val MAX_BYTES = 8L * 1024 * 1024 // per log: about 30 min of passes
    const val KEEP = 5 // newest logs kept
}
