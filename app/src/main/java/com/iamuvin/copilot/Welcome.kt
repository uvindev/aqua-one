package com.iamuvin.copilot

import java.util.Locale

/** The guest welcome script (1.0 Part H): the cabin announcement for a first-class guest, and who has flown before. No Android. */
object Welcome {
    const val NAME_MAX = 30
    const val REMEMBER = 10

    /**
     * Letters of any script and single spaces, at most [NAME_MAX] chars; blank is null. Combining marks and the zero-width
     * joiner are kept too: Sinhala vowel signs and conjuncts are not Character.isLetter, and without them කසුන් becomes කසන.
     */
    fun cleanName(s: String): String? {
        val kept = s.map { c ->
            val t = Character.getType(c)
            when {
                Character.isLetter(c) || t == Character.NON_SPACING_MARK.toInt() || t == Character.COMBINING_SPACING_MARK.toInt() || c == '‍' -> c
                c.isWhitespace() -> ' '
                else -> null
            }
        }.filterNotNull().joinToString("")
        return kept.trim().replace(Regex(" +"), " ").take(NAME_MAX).trim().ifEmpty { null }
    }

    /** The announcement. Each missing piece drops its words; the flight time is said only with both [dest] and [mins]. */
    fun script(hour: Int, owner: String?, guest: String, flightNo: String?, place: String?, tempC: Int?, sky: String?, dest: String?, mins: Int?, back: Boolean): String {
        val name = guest.trim().split(Regex("\\s+")).joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.ROOT) } }
        val part = when (hour) { in 5..11 -> "morning"; in 12..17 -> "afternoon"; else -> "evening" }
        val crew = if (owner.isNullOrBlank()) "the IAMUVIN Airlines crew" else "Captain $owner and the IAMUVIN Airlines crew"
        val sb = StringBuilder("Ladies and gentlemen, good $part. On behalf of $crew, a very warm welcome ${if (back) "back aboard" else "aboard"} to our first-class guest, $name.")
        sb.append(" You're seated in first class on the fastest Aqua in Sri Lanka")
        sb.append(if (flightNo.isNullOrBlank()) "." else ", flight $flightNo.")
        val sk = sky?.takeIf { it.isNotBlank() }
        val wx = when {
            tempC != null && sk != null -> "$tempC degrees and $sk"
            tempC != null -> "$tempC degrees"
            else -> sk
        }
        val pl = place?.takeIf { it.isNotBlank() }
        when {
            pl != null && wx != null -> sb.append(" We're in $pl, where it's $wx.")
            pl != null -> sb.append(" We're in $pl.")
            wx != null -> sb.append(" It's $wx.")
        }
        if (!dest.isNullOrBlank() && mins != null) sb.append(" Our flight time to $dest is $mins minutes.")
        sb.append(" Sit back, relax and enjoy the flight, $name.")
        return sb.toString()
    }

    /** [name] first (case-insensitive, no duplicate), at most [REMEMBER] names. */
    fun remember(list: List<String>, name: String): List<String> =
        (listOf(name) + list.filterNot { it.equals(name, ignoreCase = true) }).take(REMEMBER)

    fun isBack(list: List<String>, name: String): Boolean = list.any { it.equals(name, ignoreCase = true) }
}
