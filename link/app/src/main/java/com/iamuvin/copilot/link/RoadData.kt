package com.iamuvin.copilot.link

import java.time.Instant
import java.util.Locale

/**
 * 1.1 Road data export (docs/ROAD-INTELLIGENCE-1.1-PROMPT.md › D) and training frames (E1): pure, no Android.
 * RoadDataTest. Hand-made JSON (org.json is a stub in the JVM tests).
 */
object RoadData {
    /** The only point types that leave the phone. */
    val TYPES = setOf("pothole", "bump", "flood", "clip")

    /** One point, already merged (a pothole's hits clustered car-side). Times are wall-clock ms; null when not known (flood spots keep none). */
    class Point(val type: String, val lat: Double, val lon: Double, val firstSeen: Long?, val lastSeen: Long?, val hits: Int?)

    /**
     * A GeoJSON FeatureCollection of Points, `[lon, lat]` at 5 decimals, properties exactly `type`, `first_seen`,
     * `last_seen` (ISO-8601 UTC to the second), `hits`. A point of another type or without a finite place is left out.
     */
    fun geojson(points: List<Point>): String = points
        .filter { it.type in TYPES && it.lat.isFinite() && it.lon.isFinite() }
        .joinToString(",", "{\"type\":\"FeatureCollection\",\"features\":[", "]}") {
            String.format(Locale.US, "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[%.5f,%.5f]},", it.lon, it.lat) +
                "\"properties\":{\"type\":\"${it.type}\",\"first_seen\":${iso(it.firstSeen)},\"last_seen\":${iso(it.lastSeen)},\"hits\":${it.hits}}}"
        }

    private fun iso(ms: Long?) = if (ms == null) "null" else "\"" + Instant.ofEpochSecond(Math.floorDiv(ms, 1000L)) + "\""
}

/** E1: one JPEG per second of a starred clip, and the COCO file that lists them for labelling later. */
object Frames {
    const val STEP_US = 1_000_000L

    /** The frame times, µs from the clip's start: 0, 1 s, 2 s … while under [durationUs]. */
    fun times(durationUs: Long): List<Long> = if (durationUs <= 0) emptyList() else (0 until durationUs step STEP_US).toList()

    fun name(i: Int) = String.format(Locale.US, "%05d.jpg", i + 1)

    /** COCO with [count] images (ids from 1, [name]), no annotations, the one category to label. */
    fun coco(count: Int, width: Int, height: Int): String =
        (0 until count).joinToString(",", "{\"images\":[", "],") {
            "{\"id\":${it + 1},\"file_name\":\"${name(it)}\",\"width\":$width,\"height\":$height}"
        } + "\"annotations\":[],\"categories\":[{\"id\":1,\"name\":\"three-wheeler\",\"supercategory\":\"vehicle\"}]}"
}
