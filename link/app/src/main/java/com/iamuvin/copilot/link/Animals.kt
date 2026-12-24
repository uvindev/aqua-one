package com.iamuvin.copilot.link

/**
 * 1.1 B1: the animals added to the detector allowlist. The labels are EfficientDet-Lite0's own (its labels.txt, read
 * 2026-12-23: lines 18, 21, 22). Distance comes from the ground method only (B2: often side-on, so no width blend),
 * which is why there is no class width here. RoadDataTest.
 */
object Animals {
    /** Model label → wire k. */
    val CLASSES = mapOf("dog" to "dog", "cow" to "cow", "elephant" to "elephant")
    val LABELS = CLASSES.keys.toList()
    fun k(label: String) = CLASSES[label]
}
