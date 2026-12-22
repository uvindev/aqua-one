package com.iamuvin.copilot

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

/** 1.0.0 final Part 4, car side (docs/LINK.md › Objects, Live camera view): pure, no Android. Vision10Test. */

/** One Pixel Vision object: [k] its class, [d] metres ahead, [x] metres (+ right), [v] closing m/s (+ nearer). */
class Obj(val id: Int, val k: String, val d: Double, val x: Double, val v: Double)

/**
 * The objs stream on the car's clock. [feed] each `objs` (Pixel `ts` − the clock offset = car time); [at] gives the
 * objects seen within [STALE_MS], each moved to now along its last two frames (a straight line through them, so past
 * the newer one it runs on for at most 300 ms). Nothing is used before a pong has given an offset ([feed]'s synced).
 * Any thread.
 */
class VisionTrack {
    private class Track(var k: String, var v: Double, var t0: Long, var d0: Double, var x0: Double, var t1: Long, var d1: Double, var x1: Double)
    private val tracks = HashMap<Int, Track>()
    /** When the last objs arrived (car elapsedRealtime); 0 until one has this session. */
    @Volatile var arrivedAt = 0L
        private set

    @Synchronized fun feed(ts: Long, offsetMs: Long, synced: Boolean, o: List<Obj>, now: Long) {
        arrivedAt = now
        if (!synced) return
        val t = ts - offsetMs
        for (b in o.take(MAX)) {
            if (b.k !in KINDS || !b.d.isFinite() || !b.x.isFinite() || b.d < 0) continue
            val tr = tracks[b.id]
            if (tr == null) tracks[b.id] = Track(b.k, if (b.v.isFinite()) b.v else 0.0, t, b.d, b.x, t, b.d, b.x)
            else if (t > tr.t1) { // an older or repeated frame changes nothing
                tr.t0 = tr.t1; tr.d0 = tr.d1; tr.x0 = tr.x1
                tr.t1 = t; tr.d1 = b.d; tr.x1 = b.x; tr.k = b.k; tr.v = if (b.v.isFinite()) b.v else 0.0
            }
        }
        tracks.values.removeAll { !fresh(now - it.t1) }
    }

    /** The fresh objects at [now], nearest first. */
    @Synchronized fun at(now: Long): List<Obj> = tracks.entries.filter { fresh(now - it.value.t1) }.map { (id, tr) ->
        val f = if (tr.t1 > tr.t0) maxOf(0L, now - tr.t1).toDouble() / (tr.t1 - tr.t0) else 0.0
        Obj(id, tr.k, maxOf(0.0, tr.d1 + (tr.d1 - tr.d0) * f), tr.x1 + (tr.x1 - tr.x0) * f, tr.v)
    }.sortedBy { it.d }

    /** "Vision paused": objs came this session, then none for [PAUSED_MS]. An empty `o` is a clear road, not a pause. */
    fun paused(now: Long) = arrivedAt > 0 && now - arrivedAt > PAUSED_MS

    /** A new link session: the old tracks and the pause go (the Pixel may not run Vision this time). */
    @Synchronized fun reset() { tracks.clear(); arrivedAt = 0L }

    companion object {
        const val MAX = 12
        const val STALE_MS = 300L
        const val PAUSED_MS = 500L
        /** A frame up to this far in the car's future is now (offset jitter); further is a bad clock and never used. */
        const val FUTURE_MS = 50L
        val KINDS = setOf("car", "bus", "truck", "moto", "bike", "person", "light")
        private val VEHICLES = setOf("car", "bus", "truck", "moto")
        fun fresh(age: Long) = age in -FUTURE_MS..STALE_MS
        fun vehicle(k: String) = k in VEHICLES
    }
}

/**
 * Captain Live (Part 4): lines from the fresh objects and the car's own speed, [feed] on each objs. Each rule fires once
 * per event (re-armed when its condition clears), never again within 30 s, and the chat one never during a call.
 * (a) the nearest non-light object in our lane (|x| < 1.75 m) under 1.0 s away (d / own m/s) for 5 s while moving:
 * "Keep your distance." (safety); (b) stopped (under 1 km/h) for 3 s and that lane object, a vehicle, 3 m or more
 * further than its nearest in the last 2 s: "The car ahead is moving." (chat); (c) moving, a bicycle (`bike`, not
 * `moto`) or a person under 15 m in or next to our lane (|x| < 5.25 m): "Bike close by." / "Person close by." (safety).
 * A gap of over 300 ms between objs restarts the 5 s and the 2 s. One reader thread.
 */
class CaptainLive {
    class Line(val text: String, val safety: Boolean)
    private class Rule(val text: String, val safety: Boolean) {
        var armed = true
        var saidAt = -REPEAT_MS
        fun check(cond: Boolean, now: Long, inCall: Boolean): Line? {
            if (!cond) { armed = true; return null }
            if (!armed || (inCall && !safety) || now - saidAt < REPEAT_MS) return null // waits, still armed
            armed = false; saidAt = now
            return Line(text, safety)
        }
    }
    private val gap = Rule(GAP, true)
    private val pull = Rule(PULL, false)
    private val bike = Rule(BIKE, true)
    private val person = Rule(PERSON, true)
    private var lastAt = -1L
    private var gapSince = -1L
    private var stoppedSince = -1L
    private var leadId = -1
    private val leadD = ArrayDeque<Pair<Long, Double>>() // the lane object's d over the last 2 s

    fun feed(now: Long, o: List<Obj>, kmh: Double, inCall: Boolean): List<Line> {
        if (lastAt < 0 || now - lastAt > VisionTrack.STALE_MS) { gapSince = -1; leadD.clear() }
        lastAt = now
        val moving = kmh >= MOVING_KMH
        val lane = o.filter { it.k != "light" && abs(it.x) < LANE_M }.minByOrNull { it.d }
        val close = lane != null && moving && lane.d / (kmh / 3.6) < GAP_S
        if (!close) gapSince = -1 else if (gapSince < 0) gapSince = now
        stoppedSince = if (kmh >= STOPPED_KMH) -1 else if (stoppedSince < 0) now else stoppedSince
        if (lane == null || lane.id != leadId) { leadD.clear(); leadId = lane?.id ?: -1 }
        if (lane != null) leadD.addLast(now to lane.d)
        while (leadD.isNotEmpty() && now - leadD.first().first > PULL_MS) leadD.removeFirst()
        val pulling = lane != null && vehicle(lane) && stoppedSince >= 0 && now - stoppedSince >= STOPPED_MS &&
            lane.d - leadD.minOf { it.second } >= PULL_M
        fun near(k: String) = moving && o.any { it.k == k && it.d < NEAR_M && abs(it.x) < NEXT_M }
        return listOfNotNull(
            gap.check(close && now - gapSince >= GAP_MS, now, inCall),
            pull.check(pulling, now, inCall),
            bike.check(near("bike"), now, inCall),
            person.check(near("person"), now, inCall),
        )
    }

    private fun vehicle(o: Obj) = VisionTrack.vehicle(o.k)

    companion object {
        const val GAP = "Keep your distance."
        const val PULL = "The car ahead is moving."
        const val BIKE = "Bike close by."
        const val PERSON = "Person close by."
        const val REPEAT_MS = 30_000L
        const val MOVING_KMH = 5.0 // MainActivity.MOVING_KMH
        const val STOPPED_KMH = 1.0 // "speed 0": GPS at rest reads a few tenths, never a clean 0
        const val LANE_M = 1.75
        const val NEXT_M = 1.75 + 3.5
        const val GAP_S = 1.0
        const val GAP_MS = 5_000L
        const val STOPPED_MS = 3_000L
        const val PULL_MS = 2_000L
        const val PULL_M = 3.0
        const val NEAR_M = 15.0
    }
}

/**
 * Live camera view (port 7016) frames, as the Link's `Wire.sealFrame`/`readFrame`: a 4-byte big-endian length, then
 * iv (12) ‖ AES-256-GCM(type ‖ 8-byte big-endian pts µs ‖ payload), AAD = direction ‖ 8-byte big-endian counter.
 */
object VideoWire {
    const val CONFIG = 1
    const val UNIT = 2
    const val KEY_REQUEST = 3
    const val MAX = 512 * 1024
    const val MIN = 12 + 9 + 16
    const val LABEL = "aqua-video-v1"

    class Frame(val type: Int, val ptsUs: Long, val payload: ByteArray)

    fun seal(key: ByteArray, dir: Byte, ctr: Long, type: Int, ptsUs: Long, payload: ByteArray, iv: ByteArray): ByteArray {
        val plain = ByteBuffer.allocate(9 + payload.size).put(type.toByte()).putLong(ptsUs).put(payload).array()
        val body = gcm(Cipher.ENCRYPT_MODE, key, iv, dir, ctr).doFinal(plain)
        return ByteBuffer.allocate(4 + 12 + body.size).putInt(12 + body.size).put(iv).put(body).array()
    }

    /** The next frame. Throws (the caller closes) at the end of the stream, on a length outside [MIN]..[MAX] (before its body is read) or a failed tag. */
    fun read(inp: InputStream, key: ByteArray, dir: Byte, ctr: Long): Frame {
        val n = ByteBuffer.wrap(readFully(inp, 4)).int
        if (n > MAX || n < MIN) throw IOException("frame length $n")
        val b = readFully(inp, n)
        val plain = try { gcm(Cipher.DECRYPT_MODE, key, b.copyOf(12), dir, ctr).doFinal(b, 12, n - 12) }
            catch (e: java.security.GeneralSecurityException) { throw IOException("bad seal") }
        val bb = ByteBuffer.wrap(plain)
        return Frame(bb.get().toInt() and 0xff, bb.long, plain.copyOfRange(9, plain.size))
    }

    private fun readFully(inp: InputStream, n: Int): ByteArray {
        val b = ByteArray(n)
        var at = 0
        while (at < n) { val r = inp.read(b, at, n - at); if (r < 0) throw EOFException(); at += r }
        return b
    }

    private fun gcm(mode: Int, key: ByteArray, iv: ByteArray, dir: Byte, ctr: Long) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        updateAAD(ByteBuffer.allocate(9).put(dir).putLong(ctr).array())
    }
}

/** H.264 decoder choice from the capabilities the device reports: hardware first, low latency first; software when there's no hardware one. */
object Decoders {
    class Dec(val name: String, val hw: Boolean, val lowLatency: Boolean)

    /** The order to try them in; `KEY_LOW_LATENCY` is set only on one whose [Dec.lowLatency] is true. */
    fun order(all: List<Dec>): List<Dec> = all.sortedWith(compareByDescending<Dec> { it.hw }.thenByDescending { it.lowLatency })
}
