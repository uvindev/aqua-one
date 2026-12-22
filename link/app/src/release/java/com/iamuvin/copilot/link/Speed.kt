package com.iamuvin.copilot.link

/** The speed the 0.10 AI rules see: the real one. The debug build's twin (src/debug) can override it for a bench test. */
object Speed {
    fun kmh(real: Float) = real
    fun bench() = false // Full Power waits for the car
}
