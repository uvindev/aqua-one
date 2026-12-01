package com.iamuvin.copilot

import android.app.Notification
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Reads the ongoing Google Maps notification for the next turn. Its binding also unlocks media sessions. */
class CarListener : NotificationListenerService() {

    override fun onListenerConnected() {
        activeNotifications?.forEach { onNotificationPosted(it) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        diag?.invoke(sbn.packageName, sbn.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(), sbn.isOngoing)
        if (!fromMaps(sbn)) return
        val e = sbn.notification.extras
        val t = listOfNotNull(e.getCharSequence(Notification.EXTRA_TITLE), e.getCharSequence(Notification.EXTRA_TEXT))
            .joinToString("  ").trim()
        if (t.isEmpty() || t == turn) return
        // Distance ticks every few seconds; only a new manoeuvre counts as Maps "changing".
        if (split(t).second != turn?.let { split(it).second }) mapsChangedAt = SystemClock.elapsedRealtime()
        turn = t
        onChange?.invoke()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (!fromMaps(sbn)) return
        turn = null
        onChange?.invoke()
    }

    // Debug builds also accept `adb shell cmd notification post` so guidance can be tested without driving.
    private fun fromMaps(sbn: StatusBarNotification) =
        (sbn.packageName == MainActivity.MAPS && sbn.isOngoing) || (BuildConfig.DEBUG && sbn.packageName == "com.android.shell")

    companion object {
        private val DIST = Regex("""^(\d+(?:[.,]\d+)?)\s*(m|km|ft|mi)\b\s*""", RegexOption.IGNORE_CASE)

        /** "200 m  Turn right onto Galle Rd" → (200, "Turn right onto Galle Rd"). Distance in metres. */
        fun split(raw: String): Pair<Int?, String> {
            val m = DIST.find(raw) ?: return null to raw.trim()
            val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null to raw.trim()
            val metres = when (m.groupValues[2].lowercase()) { "km" -> n * 1000; "mi" -> n * 1609; "ft" -> n * 0.3048; else -> n }
            return metres.toInt() to raw.substring(m.range.last + 1).trim()
        }

        /** Set by System › Diagnostics during the in-car test: (package, title, ongoing). */
        @Volatile var diag: ((String, String?, Boolean) -> Unit)? = null

        @Volatile var turn: String? = null
        @Volatile var mapsChangedAt = 0L
        @Volatile var onChange: (() -> Unit)? = null
    }
}
