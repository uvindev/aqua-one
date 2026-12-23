package com.iamuvin.copilot

import android.app.Notification
import android.app.PendingIntent
import android.os.SystemClock
import android.util.Log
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
        keepExit(sbn)
        // Once the navigation notification is known (the one with Exit), another ongoing Maps one (location sharing) isn't a turn.
        if (exitKey != null && sbn.key != exitKey) return
        val e = sbn.notification.extras
        val t = listOfNotNull(e.getCharSequence(Notification.EXTRA_TITLE), e.getCharSequence(Notification.EXTRA_TEXT))
            .joinToString("  ").trim()
        if (t.isEmpty()) return
        turnKey = sbn.key
        if (t == turn) return
        // Distance ticks every few seconds; only a new manoeuvre counts as Maps "changing".
        if (split(t).second != turn?.let { split(it).second }) mapsChangedAt = SystemClock.elapsedRealtime()
        turn = t
        onChange?.invoke()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (!fromMaps(sbn)) return
        // Only the notification that carried them: another ongoing Maps notification going leaves the route alone.
        if (sbn.key == exitKey) { exit = null; exitKey = null }
        if (sbn.key != turnKey) return
        turn = null; turnKey = null
        onChange?.invoke()
    }

    /**
     * End trip (1.0.4): the notification's Exit action, kept with its key to end Google Maps' navigation; its titles logged
     * when they change. Set only by a notification that has Exit, cleared only when that one drops it or goes.
     */
    private fun keepExit(sbn: StatusBarNotification) {
        val n = sbn.notification
        val titles = n.actions.orEmpty().map { it.title?.toString() }
        if (titles != seen) { seen = titles; Log.i(MainActivity.TAG, "maps actions: $titles") } // titles only: "Exit", never the route
        val p = exitIndex(titles).takeIf { it >= 0 }?.let { n.actions[it].actionIntent }
        if (p != null) { exit = p; exitKey = sbn.key } else if (sbn.key == exitKey) { exit = null; exitKey = null }
    }
    private var seen: List<String?>? = null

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

        /** The index of the Exit action ("Exit" or "Exit navigation", any case), or -1. */
        fun exitIndex(titles: List<String?>): Int =
            titles.indexOfFirst { t -> t?.trim()?.let { it.equals("exit", true) || it.equals("exit navigation", true) } == true }

        /** Ends Google Maps' navigation through its own Exit action; false when there is none (Maps is left alone). */
        fun exitMaps(): Boolean {
            val p = exit ?: return false
            return try { p.send(); exit = null; exitKey = null; Log.i(MainActivity.TAG, "maps: exit sent"); true }
            catch (e: PendingIntent.CanceledException) { exit = null; exitKey = null; false }
        }
        @Volatile private var exit: PendingIntent? = null
        @Volatile private var exitKey: String? = null
        @Volatile private var turnKey: String? = null

        @Volatile var turn: String? = null
        @Volatile var mapsChangedAt = 0L
        @Volatile var onChange: (() -> Unit)? = null
    }
}
