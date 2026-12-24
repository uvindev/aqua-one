package com.iamuvin.copilot.link

/**
 * Command ids (LINK.md › 1.0.0 final): the last [max] cids a receiver has run. Kept across reconnects, as the car
 * resends across one. Any thread.
 */
class CidSet(private val max: Int = 64) {
    private val ids = LinkedHashSet<String>()

    /** True when [cid] was already run (ack again, never run again); false the first time, which records it. */
    @Synchronized fun seen(cid: String): Boolean {
        if (!ids.add(cid)) return true
        if (ids.size > max) ids.remove(ids.first())
        return false
    }

    companion object {
        val CID = Regex("^[0-9A-Fa-f]{16}$") // any case: an unacked cid would run again on every resend (review)
        /** The car's lines that are commands: acked, run once per cid (LinkService). mc: 1.1 music commands. */
        val COMMANDS = setOf("listen", "ask", "look", "msg_read", "msg_reply", "crash_cancel", "media", "mc")
    }
}

/**
 * Pixel → car act resends: the first send, then up to [MAX] resends of the same line, [GAP_MS] apart, none once
 * [WINDOW_MS] have passed since the first send. A tick with no linked car doesn't count, so a resend can cross a reconnect.
 */
object Resend {
    const val MAX = 3
    const val GAP_MS = 1250L
    const val WINDOW_MS = 5000L

    /** Whether a line first sent at [first], last sent at [last] and resent [n] times goes again at [now]. */
    fun due(first: Long, last: Long, n: Int, now: Long) = !over(first, n, now) && now - last >= GAP_MS

    /** No more resends: drop it from the pending list. */
    fun over(first: Long, n: Int, now: Long) = n >= MAX || now - first >= WINDOW_MS
}

/** stat (LINK.md › Pixel status): [n] detections over [ms] as a rate a second, one decimal; 0 with no time passed. */
object Stat {
    fun fps(n: Int, ms: Long): Double = if (ms <= 0) 0.0 else Math.round(n * 10_000.0 / ms) / 10.0
}

/** Music on the Pixel's own media session (LINK.md › Music). Playback states as android.media.session.PlaybackState. */
object Music {
    private const val PLAYING = 3 // PlaybackState.STATE_PLAYING
    val CAR = setOf("play", "pause", "next", "previous") // what the car's media may ask

    /** The session to drive: the first playing one, else the first (the system's own order); -1 with none. */
    fun pick(states: List<Int>): Int = states.indexOfFirst { it == PLAYING }.takeIf { it >= 0 } ?: if (states.isEmpty()) -1 else 0

    fun playing(state: Int) = state == PLAYING

    /** [a] as a transport call; "toggle" (the Drive tab's play-pause) by the session's state. Null: not an action. */
    fun action(a: String, playing: Boolean): String? = when (a) {
        "toggle" -> if (playing) "pause" else "play"
        in CAR -> a
        else -> null
    }
}
