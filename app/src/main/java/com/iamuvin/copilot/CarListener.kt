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
        if (sbn.packageName != MainActivity.MAPS || !sbn.isOngoing) return
        val e = sbn.notification.extras
        val t = listOfNotNull(e.getCharSequence(Notification.EXTRA_TITLE), e.getCharSequence(Notification.EXTRA_TEXT))
            .joinToString("  ").trim()
        if (t.isEmpty() || t == turn) return
        turn = t
        mapsChangedAt = SystemClock.elapsedRealtime()
        onChange?.invoke()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName != MainActivity.MAPS || !sbn.isOngoing) return
        turn = null
        onChange?.invoke()
    }

    companion object {
        @Volatile var turn: String? = null
        @Volatile var mapsChangedAt = 0L
        @Volatile var onChange: (() -> Unit)? = null
    }
}
