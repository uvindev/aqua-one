package com.iamuvin.copilot

/** 1.0.0 final, car side (docs/LINK.md › 1.0.0 final): pure rules for the link, the outbox and the self-test. Link10Test. */

/** Reconnect backoff: 0.5, 1, 2 s, then 2 s until a connection or a wake resets [step]. Fast link off: up to 4 s, as before. */
object Backoff {
    fun ms(step: Int, fast: Boolean = true): Long = 500L shl minOf(step, if (fast) 2 else 3)
}

/**
 * Round trip and clock offset from `pong {ts, px}`: rtt = now − ts, offset (Pixel − car) = px − (ts + now) / 2, taken
 * from the pong with the smallest round trip in the last [windowMs] (Vision Live, LINK.md › Clock: the least-delayed
 * sample has the least asymmetry, where a median keeps a slow direction's bias). Keeps the last 10 round trips for the
 * self-test. A pong from the future or over a minute old is ignored. Any thread.
 */
class ClockSync(private val windowMs: Long = 20_000L) {
    private val samples = ArrayDeque<LongArray>() // [at, rtt, offset]
    private val rtts = ArrayDeque<Long>()
    @Volatile var rttMs = -1L
        private set
    @Volatile var offsetMs = 0L
        private set
    /** Pongs taken so far: the self-test reads the round trips that came after its own pings. */
    @Volatile var count = 0
        private set

    /** A new session: its Pixel may have rebooted (a new clock), so nothing from the old one is used. */
    @Synchronized fun reset() { samples.clear(); rtts.clear(); rttMs = -1L; offsetMs = 0L; count = 0 }

    @Synchronized fun pong(ts: Long, px: Long, now: Long) {
        val rtt = now - ts
        if (rtt < 0 || rtt > 60_000) return
        rttMs = rtt
        samples.addLast(longArrayOf(now, rtt, px - (ts + now) / 2))
        while (samples.isNotEmpty() && now - samples.first()[0] > windowMs) samples.removeFirst()
        offsetMs = samples.minByOrNull { it[1] }!![2]
        rtts.addLast(rtt); if (rtts.size > 10) rtts.removeFirst()
        count++
    }

    /** The last [k] round trips (at most 10), oldest first. */
    @Synchronized fun recent(k: Int): List<Long> = rtts.toList().takeLast(minOf(k, rtts.size))

    companion object {
        fun median(v: Collection<Long>): Long {
            val s = v.sorted()
            return when { s.isEmpty() -> 0L; s.size % 2 == 1 -> s[s.size / 2]; else -> (s[s.size / 2 - 1] + s[s.size / 2]) / 2 }
        }
    }
}

/** The last [max] Pixel act cids the car has run: a repeat is acked again, never run again. Kept across reconnects. Any thread. */
class CidSet(private val max: Int = 64) {
    private val ids = LinkedHashSet<String>()

    /** True when [cid] was already run; false the first time, which records it. */
    @Synchronized fun seen(cid: String): Boolean {
        if (!ids.add(cid)) return true
        if (ids.size > max) ids.remove(ids.first())
        return false
    }

    companion object {
        val CID = Regex("^[0-9a-f]{16}$")
    }
}

/**
 * Car → Pixel command resends, as the Pixel's own: the first send, then up to [MAX] resends of the same line (same
 * cid), [GAP_MS] apart, none once [WINDOW_MS] have passed since the first send. A tick with no session doesn't count,
 * so a resend can go on the next socket.
 */
object Resend {
    const val MAX = 3
    const val GAP_MS = 1250L
    const val WINDOW_MS = 5000L

    fun due(first: Long, last: Long, n: Int, now: Long) = !over(first, n, now) && now - last >= GAP_MS
    fun over(first: Long, n: Int, now: Long) = n >= MAX || now - first >= WINDOW_MS

    /** Whether a tick may resend: Fast link on, a session, and a Pixel that has shown it acks (an older one would run each resend). */
    fun may(fast: Boolean, session: Boolean, acks: Boolean) = fast && session && acks

    /** A command waiting for its ack (PixelLink's pending, by cid); [expired] runs if its window closes unacked. */
    class Pend(val body: String, val first: Long, val expired: (() -> Unit)? = null) { var last = first; var n = 0 }

    /**
     * One 250 ms tick over [pending] (an ack removes its entry first): what is [due] goes again through [send] when [again]
     * ([may]); what is [over] leaves and is returned, unacked, for its [Pend.expired]. The caller holds the map's lock.
     */
    fun tick(pending: MutableMap<String, Pend>, again: Boolean, now: Long, send: (String) -> Unit): List<Pend> {
        val gone = mutableListOf<Pend>()
        val it = pending.values.iterator()
        while (it.hasNext()) {
            val p = it.next()
            if (over(p.first, p.n, now)) { it.remove(); gone += p }
            else if (again && due(p.first, p.last, p.n, now)) { p.n++; p.last = now; send(p.body) }
        }
        return gone
    }
}

/** The same act (a + q) from any source (Pixel, Telegram, Mini App) runs once within [windowMs]. Main thread. */
class ActDedupe(private val windowMs: Long = 3000L) {
    private val last = HashMap<String, Long>()

    /** True the first time within the window (and records it); false for a repeat, which must not run. */
    fun first(a: String, q: String, now: Long): Boolean {
        last.entries.removeAll { now - it.value >= windowMs }
        val k = a + "\u0000" + q
        if (k in last) return false
        last[k] = now
        return true
    }
}

/**
 * Telegram outbox ageing (Part 5): over an hour old is dropped, except crash and safety lines (marked when queued) and
 * trips (reports and GPX files, the Trips topic), which wait until they are sent, the newest [TRIPS] (Uvin, 2026-12-23).
 */
object Outbox {
    const val MAX_AGE_MS = 3_600_000L
    const val MAX = 20
    const val TRIPS = 10

    /** Whether a queued line still goes at wall time [now]. Unstamped ([at] 0: queued before 1.0.0 final, or with no trusted clock) always goes. */
    fun goes(at: Long, keep: Boolean, now: Long) = keep || at <= 0L || now - at <= MAX_AGE_MS

    /** The entry to drop from a queue (oldest first, [trip] per entry): the oldest trip past the newest [TRIPS], else the oldest other past [MAX]; null when it fits. */
    fun overflow(trip: List<Boolean>): Int? = when {
        trip.count { it } > TRIPS -> trip.indexOf(true)
        trip.size > MAX -> trip.indexOfFirst { !it }.takeIf { it >= 0 } ?: 0
        else -> null
    }
}

/** Connections (Part 1.5): the Wi-Fi band, and the cockpit's one dot. */
object Connections {
    fun band(mhz: Int): String? = when (mhz) { in 2400..2500 -> "2.4 GHz"; in 4900..5900 -> "5 GHz"; in 5925..7125 -> "6 GHz"; else -> null }

    /** -1 grey (no Pixel paired), 2 red (the paired Pixel is down), 0 green (everything else up too), 1 amber (some down). */
    fun level(paired: Boolean, pixelUp: Boolean, others: List<Boolean>): Int = when {
        !paired -> -1
        !pixelUp -> 2
        others.all { it } -> 0
        else -> 1
    }
}

/** Self-test (Part 6) thresholds and lines. */
object SelfTest {
    const val RTT_MS = 50L
    const val RECONNECT_MS = 3000L
    const val PINGS = 10

    /** Round trip passes with at least 8 of the 10 pings answered and a median under 50 ms. */
    fun rttOk(rtts: List<Long>) = rtts.size >= PINGS - 2 && ClockSync.median(rtts) < RTT_MS
    fun reconnectOk(ms: Long) = ms in 0 until RECONNECT_MS
    /** Thermal below SEVERE (3) and the detector running. */
    fun pixelOk(thermal: Int, fps: Double) = thermal in 0..2 && fps > 0.0

    /** One line: "pass", "FAIL" or "info" (not measured, nothing to test), then plain words with numbers. */
    fun line(ok: Boolean?, what: String) = (when (ok) { true -> "pass  "; false -> "FAIL  "; null -> "info  " }) + what

    /** HQ › System's one line: "Self-test: 7 passed, 1 failed (Reconnect)." */
    fun summary(results: List<Pair<Boolean?, String>>): String {
        val failed = results.filter { it.first == false }.map { it.second }
        return "Self-test: ${results.count { it.first == true }} passed, ${failed.size} failed" +
            (if (failed.isEmpty()) "." else " (${failed.joinToString()}).")
    }
}
