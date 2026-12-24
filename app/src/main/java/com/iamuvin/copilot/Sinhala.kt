package com.iamuvin.copilot

/**
 * Captain in Sinhala (0.11): only the fixed safety lines, so a Sinhala-speaking driver hears the warnings that matter
 * in their own language; everything else stays English. docs/SINHALA.md lists each line with its English for Uvin to
 * check. No Android, so the JVM tests cover it.
 */
object Sinhala {
    const val SEAT_BELT = "Please fasten your seat belt."
    const val CRASH = "Possible crash. If you're all right, say cancel or tap Cancel. If not, the Pixel messages your Telegram in 60 seconds."

    // "cancel" is written as said (කැන්සල්): the offline recogniser listens for the English word, and a Sinhala voice skips Latin letters.
    private val LINES = mapOf(
        "Wake up! Pull over when it's safe." to "අවදි වෙන්න! ආරක්ෂිත තැනක වාහනය නවත්වන්න.",
        "You look tired. Time for a break." to "ඔබට මහන්සි වගේ. විවේකයක් ගන්න වෙලාව හරි.",
        "Eyes on the road." to "ඇස් පාරට යොමු කරන්න.",
        "Emergency vehicle nearby. Please make way." to "හදිසි වාහනයක් ළඟින් එනවා. කරුණාකර ඉඩ දෙන්න.",
        "Watch out! Vehicle ahead." to "පරිස්සමින්! ඉදිරියෙන් වාහනයක්.",
        "Pothole ahead." to "ඉදිරියෙන් වළක් තියෙනවා.",
        "Flooding reported ahead." to "ඉදිරියෙන් ගංවතුර වාර්තා වෙලා තියෙනවා.",
        CRASH to "අනතුරක් වෙන්න ඇති. ඔබ හොඳින් නම්, කැන්සල් කියන්න, නැත්නම් කැන්සල් ඔබන්න. එහෙම නැත්නම්, තත්පර 60කින් පික්සල් එකෙන් ඔබේ ටෙලිග්‍රෑම් එකට පණිවිඩයක් යනවා.",
        SEAT_BELT to "කරුණාකර ඔබේ ආසන පටිය පළඳින්න.",
        CaptainLive.GAP to "ඉදිරි වාහනයට පරතරයක් තබන්න.",
        CaptainLive.BIKE to "බයිසිකලයක් ළඟින් යනවා.",
        CaptainLive.PERSON to "කෙනෙක් ළඟින් ඉන්නවා.",
    )
    private val SIGN = Regex("Speed limit (\\d{2,3})\\.")

    /** The Sinhala for an English fixed line, else null (the line stays English). */
    /** What the voice says: the Sinhala line and true when there is one and Sinhala is on, else the English line (never silence). */
    fun pick(english: String, sinhala: Boolean): Pair<String, Boolean> = (if (sinhala) of(english) else null)?.let { it to true } ?: (english to false)

    fun of(english: String): String? =
        LINES[english] ?: SIGN.matchEntire(english)?.let { "වේග සීමාව පැයට කිලෝමීටර් ${it.groupValues[1]}යි." }
}
