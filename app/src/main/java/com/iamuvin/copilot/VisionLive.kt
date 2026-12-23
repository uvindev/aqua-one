package com.iamuvin.copilot

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pixel Vision Live, car side (docs/LINK.md › Pixel Vision Live 1.0.0, UDP 7017; the Road View maths from
 * docs/design/roadview-sprites/README.md): pure, no Android. VisionLiveTest.
 */

/** One object: [x] m right of our centre line, [z] m ahead of our front bumper, [vx] [vz] m/s relative to us ([vz] < 0: closing). */
class LiveObj(val id: Int, val k: String, val x: Double, val z: Double, val vx: Double, val vz: Double)

/** One detection pass: [s] its seq, [t] the capture time (Pixel elapsedRealtimeNanos), [o] nearest first. */
class Pass(val s: Long, val t: Long, val o: List<LiveObj>)

/** The 7017 datagram: seq (8 bytes, big-endian) ‖ AES-256-GCM(K_objs, iv = 4 zero bytes ‖ seq, aad = the 8 seq bytes). */
object VliveWire {
    const val PORT = 7017
    const val LABEL = "aqua-objs-v1"
    const val MIN = 8 + 1 + 16
    const val MAX = 1200
    val KINDS = setOf("car", "bus", "truck", "moto", "bike", "person")

    fun seal(key: ByteArray, seq: Long, plain: ByteArray): ByteArray {
        val h = ByteBuffer.allocate(8).putLong(seq).array()
        return h + gcm(Cipher.ENCRYPT_MODE, key, h).doFinal(plain)
    }

    /** The header's seq: the seq rule runs on it before anything is decrypted. */
    fun seq(d: ByteArray): Long = ByteBuffer.wrap(d, 0, 8).long

    /** The plaintext of the first [n] bytes of [d], or null when the tag fails. */
    fun open(key: ByteArray, d: ByteArray, n: Int): ByteArray? =
        try { gcm(Cipher.DECRYPT_MODE, key, d.copyOf(8)).doFinal(d, 8, n - 8) } catch (e: GeneralSecurityException) { null }

    private fun gcm(mode: Int, key: ByteArray, h: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ByteArray(4) + h))
        updateAAD(h)
    }

    /**
     * Exactly `{"s":N,"t":N,"o":[[id,"k",x,Z,vx,vZ],...]}` (keys in any order, nothing else), or null. Hand-made: org.json
     * is a stub in the JVM tests, and this is the whole format. At most [VisionTrack.MAX] objects are kept; an object of a
     * kind this car doesn't know is skipped (a later Pixel may add kinds).
     */
    fun parse(text: String): Pass? = try {
        val r = Rd(text)
        var s: Long? = null; var t: Long? = null; var o: List<LiveObj>? = null
        r.need('{')
        do {
            val key = r.str(); r.need(':')
            when (key) { "s" -> s = r.num().toLong(); "t" -> t = r.num().toLong(); "o" -> o = r.objs(); else -> throw IllegalArgumentException() }
        } while (r.eat(','))
        r.need('}'); r.ws()
        if (r.i != text.length || s == null || t == null || o == null) null else Pass(s, t, o)
    } catch (e: RuntimeException) { null }

    private class Rd(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i] <= ' ') i++ }
        fun eat(c: Char): Boolean { ws(); if (i < s.length && s[i] == c) { i++; return true }; return false }
        fun need(c: Char) { if (!eat(c)) throw IllegalArgumentException() }
        fun str(): String { need('"'); val e = s.indexOf('"', i); val v = s.substring(i, e); if ('\\' in v) throw IllegalArgumentException(); i = e + 1; return v }
        fun num(): String { ws(); val b = i; while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++; return s.substring(b, i) }
        fun objs(): List<LiveObj> {
            val out = ArrayList<LiveObj>()
            need('[')
            if (eat(']')) return out
            do {
                need('['); val id = num().toInt(); need(','); val k = str()
                val v = DoubleArray(4) { need(','); num().toDouble() }
                need(']')
                if (k in KINDS && v.all { it.isFinite() } && out.size < VisionTrack.MAX) out += LiveObj(id, k, v[0], v[1], v[2], v[3])
            } while (eat(','))
            need(']')
            return out
        }
    }
}

/**
 * The one Vision Live input, both transports, one seq rule (LINK.md): [udp] checks a datagram in the contract's order
 * and counts each drop by reason ([drops], indexed by [REASONS]); [tcp] takes an `objv`'s plaintext. A datagram whose seq
 * was already taken (its TCP copy came first) is still opened, and if it is authentic and recent it counts as UDP
 * liveness ([udpAt]), so the fallback can switch back; it is never fed twice. Any thread.
 */
class VliveIn {
    private var last = 0L
    val drops = LongArray(REASONS.size)
    /** When a datagram last opened authentically (its own seq in its plaintext), car elapsedRealtime; 0 = none this session. */
    @Volatile var udpAt = 0L
        private set

    @Synchronized fun reset() { last = 0L; udpAt = 0L; drops.fill(0) }

    @Synchronized fun udp(key: ByteArray, d: ByteArray, n: Int, fromPeer: Boolean, now: Long): Pass? {
        if (!fromPeer) return drop(SRC)
        if (n > VliveWire.MAX || n < VliveWire.MIN) return drop(SIZE)
        val seq = VliveWire.seq(d)
        val old = seq <= last
        if (old && last - seq > RECENT) return drop(SEQ) // a replay or a long-gone one: not even opened
        val plain = VliveWire.open(key, d, n) ?: return drop(OPEN)
        val p = VliveWire.parse(String(plain, Charsets.UTF_8))
        if (p != null && p.s != seq) return drop(S)
        if (p == null) return drop(JSON)
        udpAt = now
        if (old) return drop(SEQ)
        last = seq
        return p
    }

    @Synchronized fun tcp(plain: String): Pass? {
        val p = VliveWire.parse(plain) ?: return drop(JSON)
        if (p.s <= last) return drop(SEQ)
        last = p.s
        return p
    }

    /** "src 0, size 0, ..." for Diagnostics. */
    @Synchronized fun dropLine() = REASONS.indices.joinToString { "${REASONS[it]} ${drops[it]}" }

    private fun drop(r: Int): Pass? { drops[r]++; return null }

    companion object {
        val REASONS = arrayOf("source", "size", "seq", "open", "s", "json")
        const val SRC = 0; const val SIZE = 1; const val SEQ = 2; const val OPEN = 3; const val S = 4; const val JSON = 5
        /** An already-taken seq this close to the last one (2 s at 30 a second) still proves UDP is alive. */
        const val RECENT = 60L
    }
}

/**
 * UDP or the TCP fallback (LINK.md): no datagram for [GAP_MS] while the link is alive and the Pixel says Vision runs
 * asks for `objv` on 7014; the next authentic datagram switches back. Each call returns the `vlive` tcp value to send on
 * a change, else null. One thread (the 7017 receiver).
 */
class Transport {
    @Volatile var tcp = false
        private set
    private var since = 0L

    fun start(now: Long) { tcp = false; since = now }

    fun tick(now: Long, udpAt: Long, pixelRuns: Boolean): Boolean? =
        if (!tcp && pixelRuns && now - maxOf(udpAt, since) >= GAP_MS) { tcp = true; true } else null

    fun datagram(): Boolean? = if (tcp) { tcp = false; false } else null

    companion object { const val GAP_MS = 2_000L }
}

/** The last [cap] (time, value) samples, for the Diagnostics rates and percentiles. Any thread. */
class Window(private val cap: Int = 1024) {
    private val ts = LongArray(cap)
    private val vs = DoubleArray(cap)
    private var n = 0L

    @Synchronized fun add(now: Long, v: Double = 0.0) { val i = (n % cap).toInt(); ts[i] = now; vs[i] = v; n++ }

    /** The values since [from], oldest first. */
    @Synchronized fun since(from: Long): DoubleArray {
        val out = ArrayList<Double>()
        for (j in maxOf(0L, n - cap) until n) { val i = (j % cap).toInt(); if (ts[i] >= from) out += vs[i] }
        return out.toDoubleArray()
    }

    @Synchronized fun clear() { n = 0L }

    companion object {
        /** The [q] quantile (0..1) by nearest rank, or -1 with no values. */
        fun pct(v: DoubleArray, q: Double): Double {
            if (v.isEmpty()) return -1.0
            val s = v.sortedArray()
            return s[((q * s.size).toInt()).coerceIn(0, s.size - 1)]
        }
    }
}

/**
 * The Road View camera, exactly as the README: ego centre at the origin, x right, Z ahead, y up (metres); the camera at
 * (0, 6, −10) pitched 16.7° down, focal 640 px, the view 1156×684. Sprites are 64 px a metre, so their scale is 10/d.
 */
object RoadCam {
    const val W = 1156
    const val H = 684
    const val F = 640.0
    /** Our front bumper ahead of the ego centre: Z_view = Z + [BUMPER] (LINK.md). */
    const val BUMPER = 2.03
    /** Between our edge line (5.25) and the oncoming one (7.75): right of it is oncoming traffic (road-bg.webp, Sri Lanka drives on the left). */
    const val MEDIAN_X = 6.5
    private val P = Math.toRadians(16.7)
    private val SP = sin(P)
    private val CP = cos(P)
    private val YAWS = intArrayOf(-24, -12, 0, 12, 24)
    private val PITCHES = intArrayOf(12, 24)

    fun depth(y: Double, z: Double) = (z + 10) * CP - (y - 6) * SP

    /** Screen x and y of the world point into [out]; false when it isn't in front of the camera. */
    fun project(x: Double, y: Double, z: Double, out: FloatArray): Boolean {
        val d = depth(y, z)
        if (d < 0.5) return false
        val yc = (z + 10) * SP + (y - 6) * CP
        out[0] = (578 + F * x / d).toFloat()
        out[1] = (342 - F * yc / d).toFloat()
        return true
    }

    /** Sprite scale for a ground point [z] ahead: (640/d)/64. */
    fun scale(z: Double) = 10.0 / depth(0.0, z)

    fun yaw(x: Double, z: Double) = nearest(Math.toDegrees(atan2(x, z + 10)), YAWS)
    fun pitch(z: Double) = nearest(Math.toDegrees(atan2(6.0, z + 10)), PITCHES)

    private fun nearest(deg: Double, of: IntArray) = of.minByOrNull { abs(it - deg) }!!

    /** Half a vehicle's length: the Pixel measures the rear (Z), the sprite's anchor is the centre on the ground (manifest.json). */
    fun half(k: String) = when (k) { "bus" -> 6.0; "truck" -> 3.5; "moto", "bike" -> 1.0; "person" -> 0.25; else -> 2.1 }

    /**
     * The sprite for an object (README › Mapping): car, hatch or suv by track id; moto and bike are motorcycle; `front`
     * only when clearly oncoming (right of the median and closing faster than our own speed plus 3 m/s); a person `any`.
     * [x] and [zc] are its centre in the view frame; [ownMs] our speed in m/s.
     */
    fun sprite(id: Int, k: String, x: Double, zc: Double, vz: Double, ownMs: Double): String {
        val type = when (k) {
            "car" -> CARS[Math.floorMod(id, 3)]
            "moto", "bike" -> "motorcycle"
            else -> k // bus, truck, person
        }
        val facing = when { type == "person" -> "any"; x > MEDIAN_X && -vz > ownMs + 3 -> "front"; else -> "rear" }
        return "${type}_${facing}_y${yaw(x, zc)}_p${pitch(zc)}"
    }

    private val CARS = arrayOf("car", "hatch", "suv")
}

/**
 * What Road View draws (brief § 5): [feed] each pass (any thread); [step] once per frame on the render thread moves each
 * shown position toward its prediction at draw time, `shown += (predicted − shown)·min(1, frameDt/0.08)` with
 * `predicted = (x + vx·dt, Z + vZ·dt)`, dt = Pixel now − t clamped to 0–0.3 s; never a snap: a new track starts at its
 * prediction and fades in over 150 ms, one missing from a pass fades out over 200 ms (on its prediction), one back
 * fades in again from where it was. Lead: the nearest track with |x| < 1.6 m; the current one stays until |x| > 1.9 m.
 */
class RoadScene {
    /** One drawn object, in the README's frame: [x] and [z] the shown ground point of its rear ([z] already + [RoadCam.BUMPER]). */
    class Drawn { var id = 0; var k = ""; var x = 0.0; var z = 0.0; var vz = 0.0; var a = 0f; var live = true }

    private class Item(val id: Int) {
        var k = ""; var x = 0.0; var z = 0.0; var vx = 0.0; var vz = 0.0; var t = 0L
        var sx = 0.0; var sz = 0.0; var shown = false
        var born = 0L; var goneAt = -1L
    }

    private val items = HashMap<Int, Item>()
    /** What [step] filled, far to near; render thread only. */
    val drawn = Array(MAX) { Drawn() }
    private var passT = Long.MIN_VALUE
    /** The lead's id, or -1. Render thread. */
    var lead = -1
        private set
    /** The newest pass's capture time (Pixel ns), for the age at draw; 0 = none. */
    @Volatile var lastT = 0L
        private set

    @Synchronized fun feed(p: Pass, nowMs: Long) {
        if (p.t <= passT) return // an older pass than the one drawn changes nothing
        passT = p.t; lastT = p.t
        for (o in p.o) {
            val it = items.getOrPut(o.id) { Item(o.id).also { n -> n.born = nowMs } }
            if (it.goneAt >= 0) { it.born = nowMs - (alpha(it, nowMs) * FADE_IN_MS).toLong(); it.goneAt = -1 } // back: fades in from where it was
            it.k = o.k; it.x = o.x; it.z = o.z + RoadCam.BUMPER; it.vx = o.vx; it.vz = o.vz; it.t = p.t
        }
        for (it in items.values) if (it.goneAt < 0 && it.t != p.t) it.goneAt = nowMs
    }

    /** A new link session or Vision off: everything goes at once (nothing is drawn then). */
    @Synchronized fun clear() { items.clear(); passT = Long.MIN_VALUE; lastT = 0L; lead = -1 }

    /**
     * One frame: [drawn] gets the objects to draw, far to near, their count in [n]'s first slot. Returns whether anything
     * still moves (a fade, a shown point not at its prediction, or a prediction still changing), so a parked, still scene
     * draws no more frames.
     */
    @Synchronized fun step(pixelNs: Long, frameDt: Double, nowMs: Long, n: IntArray): Boolean {
        val k = minOf(1.0, frameDt / SMOOTH_S)
        var busy = false
        var count = 0
        val all = items.values.iterator()
        while (all.hasNext()) {
            val it = all.next()
            val dt = ((pixelNs - it.t) / 1e9).coerceIn(0.0, MAX_DT_S)
            val px = it.x + it.vx * dt
            val pz = it.z + it.vz * dt
            if (!it.shown) { it.sx = px; it.sz = pz; it.shown = true }
            else { it.sx += (px - it.sx) * k; it.sz += (pz - it.sz) * k }
            val a = alpha(it, nowMs)
            if (it.goneAt >= 0 && a <= 0f) { all.remove(); continue }
            if (a < 1f || abs(px - it.sx) > 0.005 || abs(pz - it.sz) > 0.005 || (dt < MAX_DT_S && (abs(it.vx) > 0.05 || abs(it.vz) > 0.05))) busy = true
            if (count < MAX) drawn[count++].apply { id = it.id; this.k = it.k; x = it.sx; z = it.sz; vz = it.vz; this.a = a; live = it.goneAt < 0 }
        }
        drawn.sortWith(FAR_FIRST, 0, count)
        // Lead: the nearest live track in our lane (|x| < 1.6 m); the current one keeps it out to 1.9 m.
        var best: Drawn? = null
        for (i in 0 until count) {
            val d = drawn[i]
            if (!d.live) continue
            val w = if (d.id == lead) LEAD_KEEP_M else LEAD_M
            if (abs(d.x) < w && (best == null || d.z < best.z)) best = d
        }
        lead = best?.id ?: -1
        n[0] = count
        return busy
    }

    private fun alpha(it: Item, now: Long): Float {
        val fin = ((now - it.born).toFloat() / FADE_IN_MS).coerceIn(0f, 1f)
        val fout = if (it.goneAt < 0) 1f else (1f - (now - it.goneAt).toFloat() / FADE_OUT_MS).coerceIn(0f, 1f)
        return minOf(fin, fout)
    }

    companion object {
        const val MAX = 24
        const val SMOOTH_S = 0.08
        const val MAX_DT_S = 0.3
        const val FADE_IN_MS = 150f
        const val FADE_OUT_MS = 200f
        const val LEAD_M = 1.6
        const val LEAD_KEEP_M = 1.9
        private val FAR_FIRST = compareByDescending<Drawn> { it.z }
    }
}

/**
 * Road View's own gates: the self-test (offscreen frames, p95 under [P95_MS]) and the jank guard: per minute of drawing
 * (the frames' own time added up, so hidden or idle stretches never shrink the sample), frames slower than [slowMs];
 * over 1% of them switches road_view off. [frame] is fed only between frames of one run (never the gap after an idle
 * stop). One thread per guard.
 */
class JankGuard(private val slowMs: Double) {
    private var drawn = 0.0
    private var n = 0
    private var slow = 0
    /** The last whole minute's share of slow frames (%), -1 until one has passed. */
    @Volatile var pct = -1.0
        private set

    /** True when the minute of drawing just completed had over 1% slow frames. */
    fun frame(dtMs: Double): Boolean {
        n++; drawn += dtMs; if (dtMs > slowMs) slow++
        if (drawn < 60_000) return false
        pct = 100.0 * slow / n
        val bad = slow * 100 > n
        drawn = 0.0; n = 0; slow = 0
        return bad
    }

    companion object {
        const val P95_MS = 8.0
        fun selfTestOk(ms: DoubleArray) = ms.size >= 30 && Window.pct(ms, 0.95) < P95_MS
    }
}

/** The self-test's Vision Live line (LINK.md): over 10 s, 20+ objs a second, age p50 under 150 ms, UDP or a logged TCP fallback. */
object VisionSelfTest {
    const val RATE = 20.0
    const val AGE_MS = 150.0
    fun ok(perS: Double, ageP50: Double, udp: Boolean, tcpLogged: Boolean) = perS >= RATE && ageP50 >= 0 && ageP50 < AGE_MS && (udp || tcpLogged)
}
