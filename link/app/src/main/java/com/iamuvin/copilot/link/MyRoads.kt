package com.iamuvin.copilot.link

import java.util.Locale

/**
 * 1.1 I.5, Link › My Roads (docs/LINK.md › 1.1 additions): the car's roads and spots lines, checked. Pure, no Android:
 * LinkService pulls the fields out of the JSON (org.json is a stub in the JVM tests). MyRoadsTest.
 */
object MyRoads {
    const val MAX_ROADS = 18
    const val PAGE = 30
    private const val MAX_PAGES = 64
    val KINDS = setOf("pothole", "bump", "flood", "rough", "dog", "bend")

    class Road(val n: String, val ph: Int, val bu: Int, val fl: Int, val be: Int)
    class Spot(val id: String, val k: String, val la: Double, val lo: Double, val f: Long, val l: Long, val h: Int)

    /** A road from the car's fields, or null without a name. Counts below 0 read as 0; the name is cut to 40. */
    fun road(n: String?, ph: Int, bu: Int, fl: Int, be: Int): Road? {
        val name = n?.trim()?.take(40)?.takeIf { it.isNotEmpty() } ?: return null
        return Road(name, ph.coerceAtLeast(0), bu.coerceAtLeast(0), fl.coerceAtLeast(0), be.coerceAtLeast(0))
    }

    /** A spot, or null: no id, a kind not in [KINDS], or no place on Earth. */
    fun spot(id: String?, k: String?, la: Double, lo: Double, f: Long, l: Long, h: Int): Spot? {
        val i = id?.trim()?.takeIf { it.isNotEmpty() && it.length <= 40 } ?: return null
        val kind = k?.takeIf { it in KINDS } ?: return null
        if (la !in -90.0..90.0 || lo !in -180.0..180.0) return null // NaN too
        return Spot(i, kind, la, lo, f.coerceAtLeast(0), l.coerceAtLeast(0), h.coerceAtLeast(0))
    }

    /** "3 potholes · 1 bump · 0 flood spots · 2 bends". */
    fun counts(r: Road) = listOf(plural(r.ph, "pothole"), plural(r.bu, "bump"), plural(r.fl, "flood spot"), plural(r.be, "bend")).joinToString(" · ")

    private fun plural(n: Int, w: String) = "$n $w${if (n == 1) "" else "s"}"

    /** The kind as Uvin says it: "Pothole", "Rough road", "Dogs". */
    fun kind(k: String) = when (k) { "rough" -> "Rough road"; "dog" -> "Dogs"; "bend" -> "Sharp bend"; "flood" -> "Flood spot"; else -> k.replaceFirstChar { it.uppercase(Locale.UK) } }

    /** A spot row: "Pothole · 4 hits". */
    fun label(s: Spot) = if (s.h > 0) "${kind(s.k)} · ${plural(s.h, "hit")}" else kind(s.k)

    /**
     * The `spots` pages of one answer. [start] when Link asks (act spots q=[name]); [add] each page; the whole list,
     * in page order, once every page `i` of `of` is in. Pages for another name, or out of range, are dropped.
     */
    class Pages {
        private var name: String? = null
        private var of = 0
        private val got = HashMap<Int, List<Spot>>()

        @Synchronized fun start(n: String) { name = n; of = 0; got.clear() }

        @Synchronized fun add(n: String, i: Int, of: Int, spots: List<Spot>): List<Spot>? {
            if (n != name || of !in 1..MAX_PAGES || i !in 0 until of) return null
            if (this.of != of) { this.of = of; got.clear() } // the car started over with a new count
            got[i] = spots.take(PAGE)
            if (got.size < of) return null
            val all = (0 until of).flatMap { got[it].orEmpty() }
            name = null; got.clear() // one answer per ask
            return all
        }
    }
}
