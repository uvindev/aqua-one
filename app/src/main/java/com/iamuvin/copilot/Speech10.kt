package com.iamuvin.copilot

/**
 * 1.0.0 final Part 2 and 3, car side: speech levels, the duck-or-pause watch and the jank meter. Pure, no Android
 * (Speech10Test). The line priorities are MainActivity's: [INFO] updates and replies, [GREET] the greeting and
 * "Where to?", [SAFETY] safety callouts, [TURN] Google Maps turns.
 */
object SpeechRules {
    const val INFO = 1
    const val GREET = 2
    const val SAFETY = 3
    const val TURN = 4
    const val CHAT_WAIT_MS = 8_000L

    /**
     * Which waiting line speaks first, higher first (ties: the oldest). [on] (System › Features › Speech levels): safety >
     * navigation > chat, and inside chat the greeting before updates. Off: the 0.7.9 order, turn > safety > greeting > updates.
     */
    fun rank(prio: Int, on: Boolean): Int = if (!on) prio else when (prio) { SAFETY -> 30; TURN -> 20; else -> 10 + prio }

    /**
     * Whether [next] cuts the line playing. On: safety cuts any other level; a safety line waits for another safety line
     * (fatigue, then the nearest stop; "Test." then the alert); navigation cuts chat (a long answer must not hold a turn
     * past the junction) and waits for safety or another turn; chat never cuts.
     */
    fun interrupts(next: Int, cur: Int, on: Boolean) =
        if (on) (next == SAFETY && cur != SAFETY) || (next == TURN && cur < SAFETY) else next > cur

    /** Whether a waiting line goes because a newer turn instruction ([newestTurn], its queue time) waits: the older one is out of date. */
    fun superseded(prio: Int, at: Long, newestTurn: Long?) = prio == TURN && newestTurn != null && at < newestTurn

    /**
     * Whether a cut line is said again from the start: the greeting once ([again]: it was already put back after a cut, so
     * a second cut drops it; Uvin, 2026-12-23), and (on) a turn instruction, which is never dropped.
     */
    fun requeue(cut: Int, on: Boolean, again: Boolean = false) = (cut == GREET && !again) || (on && cut == TURN)

    /**
     * Whether a line that has waited [waited] ms is dropped. Safety after 10 s, turns never by age (a newer one
     * supersedes it, [superseded]). On: chat after 8 s, except
     * while the start-up greeting is owed ([greeting]): then chat waits behind the briefing as before (updates 45 s, the
     * greeting itself never). The caller counts the wait from the end of the start-up greeting at the earliest.
     */
    fun stale(prio: Int, waited: Long, greeting: Boolean, on: Boolean) = when (prio) {
        SAFETY -> waited > 10_000
        TURN -> false
        GREET -> on && !greeting && waited > CHAT_WAIT_MS
        else -> waited > if (on && !greeting) CHAT_WAIT_MS else 45_000
    }

    /** Whether a line may start now: only turns while the mic is open or in the 3 s after Maps changes; on, chat never in a call. */
    fun may(prio: Int, listening: Boolean, mapsWait: Boolean, inCall: Boolean, on: Boolean) =
        prio == TURN || (!listening && !mapsWait && !(on && inCall && prio < SAFETY))

    /** A phone call is up: the HFP client lists a call, or the audio mode is MODE_IN_CALL (2) or MODE_IN_COMMUNICATION (3). */
    fun inCall(hfpCalls: Int, audioMode: Int) = hfpCalls > 0 || audioMode == 2 || audioMode == 3

    /**
     * The 60 s no-repeat rule: true when a non-safety line said [lastSaid] (elapsedRealtime, null: not in the last 60 s) is
     * dropped now. Never what the driver just asked for: a command's reply ([replying]) or, with [touchOn], a line that
     * comes within 2 s of a touch on the cockpit ([touchAt]).
     */
    fun repeatDrops(lastSaid: Long?, now: Long, replying: Boolean, touchAt: Long, touchOn: Boolean) =
        lastSaid != null && now - lastSaid < 60_000 && !replying && !(touchOn && touchAt > 0 && now - touchAt in 0..2000)
}

/**
 * Duck or pause (Part 2): what the music session does while Captain speaks. [start] when a speech burst takes focus (with
 * whether music was playing), [state] on each playback change, [end] when focus goes, [verdict] a few seconds later
 * (a Bluetooth resume lands after the abandon). A burst that starts before the verdict carries on the same watch. Main thread.
 */
class DuckWatch {
    private var armed = false
    private var ended = false
    private var paused = false
    private var resumed = false

    fun start(playing: Boolean) {
        if (armed && ended) { ended = false; return }
        armed = playing; ended = false; paused = false; resumed = false
    }

    fun state(playing: Boolean, isPaused: Boolean) {
        if (!armed) return
        if (!ended && isPaused) paused = true
        if (paused && playing) resumed = true
    }

    fun end() { ended = true }

    /** "music ducks", "music pauses during speech" or "music paused for speech and stayed paused"; null with no music at the start. */
    fun verdict(): String? {
        if (!armed || !ended) return null
        armed = false
        return when { !paused -> "music ducks"; resumed -> "music pauses during speech"; else -> "music paused for speech and stayed paused" }
    }
}

/**
 * Part 3 jank meter: frames over 34 ms out of all frame callbacks (a self-reposting FrameCallback counts idle vsyncs
 * too), per whole minute, all of them and those while moving. -1 until a minute with frames has passed. Main thread.
 */
class Jank {
    private var start = -1L
    private var n = 0
    private var slow = 0
    private var mn = 0
    private var mSlow = 0
    var pct = -1.0
        private set
    var movingPct = -1.0
        private set

    fun frame(dtMs: Long, moving: Boolean, nowMs: Long) {
        if (start < 0) start = nowMs
        if (nowMs - start >= 60_000) {
            pct = share(slow, n); movingPct = share(mSlow, mn)
            n = 0; slow = 0; mn = 0; mSlow = 0; start = nowMs
        }
        val s = dtMs > 34
        n++; if (s) slow++
        if (moving) { mn++; if (s) mSlow++ }
    }

    private fun share(a: Int, b: Int) = if (b == 0) -1.0 else 100.0 * a / b
}
