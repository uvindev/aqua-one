package com.iamuvin.copilot.link

import java.util.zip.CRC32
import kotlin.math.abs

/**
 * 1.1 H, the Pixel side's pure parts (docs/LINK.md › 1.1 additions): the np and npa lines and the mc commands. No
 * Android: LinkService reads the media session and hands the values in. NowPlayingTest. Nothing here is ever logged.
 */
object NowPlaying {
    const val GAP_MS = 500L // np at most 2 a second
    const val JUMP_MS = 2000L // a position this far from where it should be is a seek: send np
    const val CHUNK = 2400 // base64 characters per npa
    const val MAX_CHUNKS = 16
    const val ART_PX = 256
    val QUALITIES = listOf(80, 65, 50, 35, 20) // JPEG quality, lowered until the cover fits MAX_CHUNKS
    val MC = setOf("play", "pause", "next", "previous", "seek")

    /** One np's content. [st]: play, pause, buf or none. */
    data class Np(val app: String, val ti: String, val ar: String, val dur: Long, val pos: Long, val st: String, val tid: String)

    val NONE = Np("", "", "", 0, 0, "none", "")

    /** The values cut to the wire's lengths (40/120/80 code points) and the track id from them. [st] none gives [NONE]. */
    fun of(app: String?, title: String?, artist: String?, dur: Long, pos: Long, st: String): Np {
        if (st == "none") return NONE
        val a = cut(app, 40); val t = cut(title, 120); val r = cut(artist, 80); val d = dur.coerceAtLeast(0)
        return Np(a, t, r, d, pos.coerceIn(0, if (d > 0) d else Long.MAX_VALUE), st, tid(a, t, r, d))
    }

    /** 8 hex from app, title, artist and duration: the same track gives the same id. */
    fun tid(app: String, title: String, artist: String, dur: Long): String {
        val c = CRC32()
        c.update("$app\u0000$title\u0000$artist\u0000$dur".toByteArray(Charsets.UTF_8))
        return String.format(java.util.Locale.ROOT, "%08x", c.value)
    }

    /** At most [n] code points, controls as spaces, trimmed; brackets become ( ) as Wire.line does to every string. */
    fun cut(s: String?, n: Int): String {
        val t = s.orEmpty().map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()
            .replace('[', '(').replace('{', '(').replace(']', ')').replace('}', ')')
        return if (t.codePointCount(0, t.length) <= n) t else t.substring(0, t.offsetByCodePoints(0, n)).trim()
    }

    /** PlaybackState's state as the wire's st. */
    fun st(state: Int): String = when (state) {
        3, 4, 5 -> "play" // playing, fast forwarding, rewinding
        2 -> "pause"
        6, 8, 9, 10, 11 -> "buf" // buffering, connecting, skipping
        else -> "none" // none, stopped, error
    }

    /** The position now, ms: PlaybackState's position moved on by its speed since its update (elapsedRealtime) while playing. */
    fun pos(position: Long, updatedAt: Long, speed: Float, playing: Boolean, now: Long): Long =
        if (!playing || updatedAt <= 0) position.coerceAtLeast(0) else (position + ((now - updatedAt) * speed).toLong()).coerceAtLeast(0)

    /** Send [cur]? Always the first; then on a new session or track, a new state, or a position jump (a seek). */
    fun changed(prev: Np?, prevAt: Long, cur: Np, now: Long): Boolean {
        if (prev == null) return true
        if (prev.st != cur.st || prev.tid != cur.tid || prev.app != cur.app) return true
        if (cur.st == "none") return false
        val expect = prev.pos + if (prev.st == "play") now - prevAt else 0
        return abs(cur.pos - expect) > JUMP_MS
    }

    /** The cover goes (as npa after this np) only when the track changed: a new tid, not none. After a link up [prev] is null. */
    fun withArt(prev: Np?, cur: Np) = cur.st != "none" && cur.tid != prev?.tid

    /** How long to wait before the next np may go: at most 2 a second. */
    fun wait(lastSentAt: Long, now: Long): Long = if (lastSentAt == 0L) 0 else (lastSentAt + GAP_MS - now).coerceAtLeast(0)

    /** The np line; [art] the npa chunks that follow (only right after a tid change, else 0). */
    fun line(n: Np, art: Int) = Wire.line("t" to "np", "app" to n.app, "ti" to n.ti, "ar" to n.ar, "dur" to n.dur, "pos" to n.pos,
        "st" to n.st, "tid" to n.tid, "art" to art)

    /** The cover's base64 in ≤ 2400-character chunks, or null when it needs more than 16 (try a lower quality). */
    fun chunks(b64: String): List<String>? = if (b64.isEmpty() || b64.length > CHUNK * MAX_CHUNKS) null else b64.chunked(CHUNK)

    fun npa(tid: String, i: Int, n: Int, d: String) = Wire.line("t" to "npa", "tid" to tid, "i" to i, "n" to n, "d" to d)

    /** The cover's size: [w] x [h] scaled to [ART_PX] on the long side (never up). */
    fun scaled(w: Int, h: Int): Pair<Int, Int> {
        val long = maxOf(w, h)
        if (long <= ART_PX || w <= 0 || h <= 0) return w to h
        return (w * ART_PX / long).coerceAtLeast(1) to (h * ART_PX / long).coerceAtLeast(1)
    }

    /** An mc's action, or null: not one of [MC], or a seek without a position. */
    fun mc(a: String, ms: Long): String? = when {
        a !in MC -> null
        a == "seek" && ms < 0 -> null
        else -> a
    }
}

/** 1.1.5 blend: the Pixel's media volume while the car speaks, and the steps to get there. Pure. */
object Blend {
    const val DOWN_MS = 300L
    const val UP_MS = 800L
    const val SAFETY_MS = 30_000L // no duck off by then (a dropped link): the volume comes back anyway

    /** About 35% of [v], never 0 (0 would mute the music, not lower it). */
    fun low(v: Int): Int = if (v <= 1) v else maxOf(1, Math.round(v * 0.35f))

    /** Every volume step after [from] up to [to], one setStreamVolume each: a fade, not a jump. */
    fun steps(from: Int, to: Int): List<Int> = when {
        to < from -> (from - 1 downTo to).toList()
        to > from -> (from + 1..to).toList()
        else -> emptyList()
    }
}
