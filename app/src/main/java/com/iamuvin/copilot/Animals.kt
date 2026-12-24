package com.iamuvin.copilot

import kotlin.math.abs

/**
 * 1.1 B3, the animal Captain lines (docs/ROAD-INTELLIGENCE-1.1-PROMPT.md › B): pure, no Android. AnimalsTest.
 * [feed] on each Vision Live pass with its objects ([LiveObj]: x m right of our centre line, z m ahead of our bumper).
 * - An elephant ahead (0 ≤ z ≤ 80 m, any x, any speed): "Elephant ahead. Slow down." At most once a minute, calls included.
 * - A dog or cow in our lane or the next one (|x| < [CaptainLive.NEXT_M]), 0 ≤ z ≤ 30 m, over 20 km/h: "Animal on the
 *   road ahead." Never during a call.
 * Once per event: when a line fires, every track that met its rule then is spent, and a spent id is forgotten after
 * [FORGET_MS] unseen. A line held back by a call or the minute stays armed and fires when that clears, if its animal is
 * still there. One reader thread.
 */
class CaptainAnimals {
    private val spent = HashMap<Int, Long>() // track id → last seen (ms)
    private var elephantAt = -MINUTE_MS

    fun feed(now: Long, o: List<LiveObj>, kmh: Double, inCall: Boolean): List<CaptainLive.Line> {
        for (b in o) if (b.id in spent) spent[b.id] = now
        spent.values.removeAll { now - it > FORGET_MS }
        val out = ArrayList<CaptainLive.Line>(2)
        val elephants = o.filter { it.k == "elephant" && it.z >= 0 && it.z <= ELEPHANT_M }
        if (elephants.any { it.id !in spent } && now - elephantAt >= MINUTE_MS) {
            elephantAt = now
            for (b in elephants) spent[b.id] = now
            out += CaptainLive.Line(ELEPHANT, true)
        }
        val animals = o.filter { (it.k == "dog" || it.k == "cow") && it.z >= 0 && it.z <= ANIMAL_M && abs(it.x) < CaptainLive.NEXT_M }
        if (!inCall && kmh > ANIMAL_KMH && animals.any { it.id !in spent }) {
            for (b in animals) spent[b.id] = now
            out += CaptainLive.Line(ANIMAL, true)
        }
        return out
    }

    companion object {
        const val ELEPHANT = "Elephant ahead. Slow down."
        const val ANIMAL = "Animal on the road ahead."
        const val ELEPHANT_M = 80.0
        const val ANIMAL_M = 30.0
        const val ANIMAL_KMH = 20.0
        const val MINUTE_MS = 60_000L
        const val FORGET_MS = 10_000L
    }
}
