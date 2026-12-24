package com.iamuvin.copilot.link

import java.util.Locale

/**
 * 1.1 Dashcam (docs/ROAD-INTELLIGENCE-1.1-PROMPT.md › A2, A4, A5), the pure parts: pure, no Android. DashcamTest.
 * One clock throughout: µs on elapsedRealtime, the camera's REALTIME timestamps that reach the encoder's pts. Trigger
 * times are `SystemClock.elapsedRealtimeNanos() / 1000`, never wall-clock. [UNVERIFIED] that the surface encoder's
 * pts keeps the camera timestamp unchanged on the 8a: log both once at start-up before trusting a clip's cut.
 */

/** One encoded H.264 access unit as MediaCodec gave it (codec config excluded: the muxer gets that from the format). */
class Sample(val data: ByteArray, val ptsUs: Long, val key: Boolean)

/**
 * The last [keepUs] of encoded samples in RAM, always starting on a keyframe. The front GOP goes when the rest still
 * covers [keepUs], or when the bytes pass [capBytes] (a safety bound above 45 s at 4 Mbps, 22.5 MB); the newest GOP is
 * never dropped. One thread.
 */
class DashRing(private val keepUs: Long = KEEP_US, private val capBytes: Long = CAP_BYTES) {
    private val q = ArrayDeque<Sample>()
    var bytes = 0L
        private set
    val size get() = q.size
    val firstUs get() = q.firstOrNull()?.ptsUs

    fun add(s: Sample) {
        if (q.isEmpty() && !s.key) return // a clip can only start on a keyframe
        q.addLast(s); bytes += s.data.size
        while (true) {
            val next = nextKey()
            if (next < 0 || (s.ptsUs - q[next].ptsUs < keepUs && bytes <= capBytes)) return
            repeat(next) { bytes -= q.removeFirst().data.size }
        }
    }

    /** The index of the second keyframe, or −1 when only one GOP is held. */
    private fun nextKey(): Int {
        for (i in 1 until q.size) if (q[i].key) return i
        return -1
    }

    /** The pts of the newest keyframe at or before [us]; the oldest keyframe when none is that old; null when empty. */
    fun keyAtOrBefore(us: Long): Long? = q.lastOrNull { it.key && it.ptsUs <= us }?.ptsUs ?: q.firstOrNull()?.ptsUs

    /** The held samples from [us] on, oldest first: a new clip's backlog. */
    fun since(us: Long): List<Sample> = q.filter { it.ptsUs >= us }

    fun clear() { q.clear(); bytes = 0L }

    companion object {
        const val KEEP_US = 45_000_000L
        const val CAP_BYTES = 23L shl 20 // 23 MiB, about 24.1 MB
    }
}

/**
 * One clip being written: from the newest keyframe at least [PRE_US] before the trigger, through [POST_US] after it.
 * A trigger while it is open ([extend]) moves the end, never past [MAX_US] from the start. The clip can outlast the
 * ring (90 s against 45 s), so it is written as it goes: [open] with the ring's backlog, then [takes] each new sample
 * until [done].
 */
class ClipWindow(val startUs: Long, endUs: Long) {
    var endUs = endUs
        private set

    /** True when [tUs] fell inside this clip and moved its end; false means it is a new clip's trigger. */
    fun extend(tUs: Long): Boolean {
        if (tUs < startUs || tUs > endUs) return false
        endUs = minOf(maxOf(endUs, tUs + POST_US), startUs + MAX_US)
        return true
    }

    fun takes(s: Sample) = s.ptsUs in startUs..endUs
    fun done(ptsUs: Long) = ptsUs > endUs

    companion object {
        const val PRE_US = 30_000_000L
        const val POST_US = 15_000_000L
        const val MAX_US = 90_000_000L

        /** A new clip for a trigger at [tUs], or null when the ring holds nothing yet. */
        fun open(ring: DashRing, tUs: Long): ClipWindow? {
            val start = ring.keyAtOrBefore(tUs - PRE_US) ?: return null
            return ClipWindow(start, minOf(tUs + POST_US, start + MAX_US))
        }
    }
}

/** One saved clip as its file says: [bytes] on disk, [created] ms, [starred] by Uvin. */
class ClipFile(val name: String, val bytes: Long, val created: Long, val starred: Boolean)

object ClipStore {
    const val CAP_BYTES = 4_000_000_000L // 4 GB as Android's storage settings count it
    const val CAP_CLIPS = 200

    /** The clips to delete so the rest fit [capBytes] and [capClips]: oldest unstarred first, a starred one never. */
    fun evict(clips: List<ClipFile>, capBytes: Long = CAP_BYTES, capClips: Int = CAP_CLIPS): List<ClipFile> {
        var bytes = clips.sumOf { it.bytes }
        var n = clips.size
        val out = ArrayList<ClipFile>()
        for (c in clips.filter { !it.starred }.sortedBy { it.created }) {
            if (bytes <= capBytes && n <= capClips) break
            out += c; bytes -= c.bytes; n--
        }
        return out
    }
}

/**
 * A clip's JSON sidecar (A4): the first trigger and its time, the later ones that extended it, GPS at 1 Hz with speed.
 * Its times are wall-clock ms (`System.currentTimeMillis`, as [Warning.t]), unlike the ring's elapsedRealtime pts.
 */
object Sidecar {
    class Fix(val t: Long, val lat: Double, val lon: Double, val kmh: Double)

    /** [triggers] are (kind, ms) in order, the first opened the clip; [fixes] any rate, kept to the first in each second. */
    fun json(triggers: List<Pair<String, Long>>, fixes: List<Fix>): String {
        require(triggers.isNotEmpty())
        val (k, t) = triggers.first()
        val more = triggers.drop(1).joinToString(",", "[", "]") { "{\"trigger\":${Wire.quote(it.first)},\"time\":${it.second}}" }
        val gps = oneHz(fixes).joinToString(",", "[", "]") {
            String.format(Locale.US, "{\"t\":%d,\"lat\":%.6f,\"lon\":%.6f,\"kmh\":%.1f}", it.t, it.lat, it.lon, it.kmh)
        }
        return "{\"trigger\":${Wire.quote(k)},\"time\":$t,\"extended\":$more,\"gps\":$gps}"
    }

    /** The first finite fix in each whole second, in time order. */
    fun oneHz(fixes: List<Fix>): List<Fix> = fixes
        .filter { it.lat.isFinite() && it.lon.isFinite() && it.kmh.isFinite() }
        .sortedBy { it.t }.distinctBy { Math.floorDiv(it.t, 1000L) }
}
