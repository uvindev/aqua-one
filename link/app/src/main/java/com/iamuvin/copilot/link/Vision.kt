package com.iamuvin.copilot.link

import kotlin.math.atan
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.tan

/** One detector box in the upright frame, in pixels, with the model's own label. */
class Box(val label: String, val l: Float, val t: Float, val r: Float, val b: Float)

/**
 * Pixel Vision objects (LINK.md › 1.0.0 final › Objects). The model's labels (EfficientDet-Lite0's COCO labelmap,
 * checked against the file in the .tflite) map to the wire's `k`; anything else is never sent.
 */
object Vision {
    /** Model label → (wire k, real width in metres). The width is the class's typical width: a calibration knob. */
    private val CLASSES = mapOf(
        "car" to ("car" to 1.8), "bus" to ("bus" to 2.5), "truck" to ("truck" to 2.5), "motorcycle" to ("moto" to 0.8),
        "bicycle" to ("bike" to 0.6), "person" to ("person" to 0.5), "traffic light" to ("light" to 0.4))
    val LABELS = CLASSES.keys.toList() // the detector's category allowlist, in the model's own spelling
    const val LANE_M = 3.5
    const val MAX = 12

    fun k(label: String) = CLASSES[label]?.first
    fun widthM(label: String) = CLASSES[label]?.second

    /**
     * The focal length in pixels of the analysis frame: [lensMm] over the sensor's physical width [sensorMm], times the
     * frame's long side (the sensor's width axis in either orientation; pixels are square). Assumes the stream spans the
     * sensor's full width (16:9 from 4:3 crops the height) [UNVERIFIED on the 8a]. NaN when a value is missing.
     */
    fun focalPx(lensMm: Float?, sensorMm: Float?, w: Int, h: Int): Double =
        if (lensMm == null || sensorMm == null || !(sensorMm > 0f)) Double.NaN else lensMm.toDouble() / sensorMm * max(w, h)

    private fun r1(v: Double) = Math.round(v * 10) / 10.0

    /** The objs line: at most [MAX], nearest first (the tracker's order), objects without a finite distance left out. */
    fun objsLine(ts: Long, objs: List<Tracker.Track>): String {
        val b = StringBuilder(64 + 64 * min(objs.size, MAX)).append("{\"t\":\"objs\",\"ts\":").append(ts).append(",\"o\":[")
        var n = 0
        for (o in objs) {
            if (n == MAX) break
            if (!o.d.isFinite() || !o.x.isFinite() || !o.v.isFinite()) continue
            if (n++ > 0) b.append(',')
            b.append("{\"id\":").append(o.id).append(",\"k\":\"").append(o.k).append("\",\"d\":").append(r1(o.d))
                .append(",\"x\":").append(r1(o.x)).append(",\"v\":").append(r1(o.v)).append('}')
        }
        return b.append("]}\n").toString()
    }
}

/**
 * Stable ids for detector boxes: greedy IoU matching (best pair first, [IOU_MIN] or more), class-blind so a car the model
 * flips to a truck keeps its id (and its approach in Ttc). A track unseen for [DROP_MS] is dropped. Per seen track:
 * d = focalPx × class width / box width, bearing from the box centre, x = d × tan(bearing) (+ right), lane = round(x / 3.5)
 * (for the rules, not sent), closing v = (d at about 0.5 s ago − d now) / the real time between them (+ nearer), 0 for
 * 0.5 s after the class changes.
 * One thread (the back camera's).
 */
class Tracker {
    class Track(val id: Int) {
        var k = ""; var l = 0f; var t = 0f; var r = 0f; var b = 0f
        var d = Double.NaN; var x = Double.NaN; var v = 0.0; var lane = 0
        var seen = 0L
        internal val hist = ArrayDeque<Pair<Long, Double>>() // (t, d) over the last second
        val h get() = b - t
        val cx get() = (l + r) / 2
    }

    private val tracks = ArrayList<Track>()
    private var next = 1

    /** One frame's boxes at [tMs] in a frame [frameW] wide; the tracks seen in it, nearest first. */
    fun feed(tMs: Long, boxes: List<Box>, focalPx: Double, frameW: Float): List<Track> {
        tracks.removeAll { tMs - it.seen >= DROP_MS }
        val bs = boxes.filter { Vision.k(it.label) != null && it.r > it.l && it.b > it.t }
        val pairs = ArrayList<Triple<Float, Track, Box>>()
        for (tr in tracks) for (bx in bs) iou(tr, bx).let { if (it >= IOU_MIN) pairs += Triple(it, tr, bx) }
        pairs.sortByDescending { it.first }
        val got = HashMap<Box, Track>()
        val used = HashSet<Track>()
        for ((_, tr, bx) in pairs) if (bx !in got && tr !in used) { got[bx] = tr; used += tr }
        val out = ArrayList<Track>(bs.size)
        for (bx in bs) {
            val tr = got[bx] ?: Track(next++).also { tracks += it }
            val k = Vision.k(bx.label)!!
            if (k != tr.k) tr.hist.clear() // a new class is a new width, so a jump in d: never a closing speed
            tr.k = k; tr.l = bx.l; tr.t = bx.t; tr.r = bx.r; tr.b = bx.b; tr.seen = tMs
            val bearing = atan((tr.cx - frameW / 2) / focalPx)
            tr.d = focalPx * Vision.widthM(bx.label)!! / (bx.r - bx.l)
            tr.x = tr.d * tan(bearing)
            tr.lane = if (tr.x.isFinite()) (tr.x / Vision.LANE_M).roundToInt() else 0
            tr.hist.addLast(tMs to tr.d)
            while (tr.hist.first().first < tMs - HIST_MS) tr.hist.removeFirst()
            val old = tr.hist.lastOrNull { it.first <= tMs - V_MS }
            tr.v = if (old == null) 0.0 else (old.second - tr.d) / ((tMs - old.first) / 1000.0)
            out += tr
        }
        out.sortBy { it.d }
        return out
    }

    private fun iou(a: Track, b: Box): Float {
        val w = min(a.r, b.r) - max(a.l, b.l)
        val h = min(a.b, b.b) - max(a.t, b.t)
        if (w <= 0f || h <= 0f) return 0f
        val i = w * h
        return i / ((a.r - a.l) * (a.b - a.t) + (b.r - b.l) * (b.b - b.t) - i)
    }

    companion object {
        const val IOU_MIN = 0.3f
        const val DROP_MS = 1000L
        const val V_MS = 500L
        const val HIST_MS = 1000L
    }
}

/**
 * Frame pacing for detection: at most one frame per [gapMs] on average, whatever the camera's rate (a 15 fps camera
 * paced at 100 ms gives 10 Hz, not every other frame's 7.5). A late frame keeps the schedule; a gap restarts it.
 */
class Pace {
    private var next = Long.MIN_VALUE

    fun due(t: Long, gapMs: Long): Boolean {
        if (t < next) return false
        next = if (next == Long.MIN_VALUE || t - next >= gapMs) t + gapMs else next + gapMs
        return true
    }
}
