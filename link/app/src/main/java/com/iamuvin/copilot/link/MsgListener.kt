package com.iamuvin.copilot.link

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Messages read aloud (1.0 Part I, Pixel side): a new WhatsApp, Messages or Telegram notification while linked becomes
 * msg {id, from, app} for the car. The text and the reply action stay in memory here for 30 min, for the car's msg_read
 * and msg_reply; nothing is logged, stored or sent anywhere else (LINK.md › Message privacy).
 */
class MsgListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!LinkService.connected || sbn.packageName !in Msg.APPS) return // not linked: nothing kept
        val n = sbn.notification
        val x = n.extras
        @Suppress("DEPRECATION") // older apps set only the self name; MessagingStyle sets the person
        val selfOld = x.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME)?.toString()
        val self = x.getParcelable(Notification.EXTRA_MESSAGING_PERSON, Person::class.java)?.name?.toString() ?: selfOld
        val m = Msg.parse(sbn.packageName, x.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            x.getCharSequence(Notification.EXTRA_TEXT)?.toString(), x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString(),
            (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0, x.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION), self) ?: return
        val id = Msg.id(sbn.packageName, sbn.key)
        val reply = n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
        val now = SystemClock.elapsedRealtime()
        synchronized(held) {
            prune(now)
            val old = held[id]
            // Apps repost a chat's notification on any change, and many with our own reply as the latest text: not new.
            if (old != null && (old.text == m.text || old.sent == m.text)) { if (reply != null) old.reply = reply; return }
            held[id] = Held(m.text, reply, now)
        }
        main.removeCallbacks(sweep)
        main.postDelayed(sweep, HOLD_MS + 1000) // the text goes from memory on time even if no other message comes
        LinkService.toCar(Wire.line("t" to "msg", "id" to id, "from" to Msg.speakable(m.from), "app" to m.app))
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName in Msg.APPS) synchronized(held) { held.remove(Msg.id(sbn.packageName, sbn.key)) } // read or dismissed on the phone
    }

    companion object {
        private const val HOLD_MS = 30 * 60_000L
        private class Held(val text: String, var reply: Notification.Action?, val at: Long) { var sent: String? = null }
        private val held = HashMap<String, Held>() // by Msg.id; under its own lock (listener main thread, link reader thread)
        private val main = Handler(Looper.getMainLooper())
        private val sweep = Runnable { synchronized(held) { prune(SystemClock.elapsedRealtime()) } }

        private fun prune(now: Long) { held.values.removeAll { now - it.at >= HOLD_MS } }

        /** The text for the car's msg_read, or null when unknown or over 30 min old. */
        fun read(id: String): String? = synchronized(held) { prune(SystemClock.elapsedRealtime()); held[id]?.text }

        /** Fills the notification's own reply RemoteInput with [text] and fires it. False with no reply action or a cancelled one. */
        fun reply(c: Context, id: String, text: String): Boolean {
            val a = synchronized(held) { prune(SystemClock.elapsedRealtime()); held[id]?.reply } ?: return false
            val inputs = a.remoteInputs ?: return false
            // An immutable PendingIntent drops the fill-in silently: the car would say it went when it didn't.
            if (a.actionIntent?.isImmutable != false) return false
            val fill = Intent()
            RemoteInput.addResultsToIntent(inputs, fill, Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, text) } })
            return try {
                a.actionIntent.send(c, 0, fill)
                synchronized(held) { held[id]?.sent = text }
                true
            } catch (e: PendingIntent.CanceledException) { false }
        }
    }
}
