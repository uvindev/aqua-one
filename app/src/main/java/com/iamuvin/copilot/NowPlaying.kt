package com.iamuvin.copilot

/** Pixel music in the car (1.1 H, LINK.md › 1.1 additions): np, the npa cover pieces, the Pixel-or-Bluetooth route. No Android. */
object NowPlaying {
    /** One np. [at]: car elapsedRealtime when it arrived; [pos] was the position then. */
    class Np(val app: String, val ti: String, val ar: String, val dur: Long, val pos: Long, val st: String, val tid: String, val at: Long) {
        val playing get() = st == "play"

        /** The position now: moves on from [pos] only while playing, never past [dur] when it is known. */
        fun posAt(now: Long): Long {
            val p = if (playing) pos + (now - at) else pos
            return if (dur > 0) p.coerceIn(0, dur) else p.coerceAtLeast(0)
        }
    }

    fun np(app: String, ti: String, ar: String, dur: Long, pos: Long, st: String, tid: String, now: Long) =
        Np(app.take(40), ti.take(120), ar.take(80), dur.coerceAtLeast(0), pos.coerceAtLeast(0), st, tid, now)

    /** The car's music goes to the Pixel only while linked and the Pixel's last np on this link had a session. */
    fun viaPixel(linked: Boolean, last: Np?) = linked && last != null && last.st != "none"

    /** The npa pieces of one cover: each carries its track id, index and total. Another track id drops an unfinished set. */
    class Cover {
        private var tid = ""
        private var parts: Array<String?> = emptyArray()

        /** The whole base64 cover once every piece of [t] is in, else null. */
        fun add(t: String, i: Int, n: Int, d: String): String? {
            if (n !in 1..16 || i !in 0 until n) return null
            if (t != tid || parts.size != n) { tid = t; parts = arrayOfNulls(n) }
            parts[i] = d
            return if (parts.all { it != null }) parts.joinToString("").also { parts = emptyArray(); tid = "" } else null
        }
    }

    /** The music commands Link runs: play, pause, next, previous, seek (with ms). */
    val MC = setOf("play", "pause", "next", "previous", "seek")
}
