package com.iamuvin.copilot.link

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.PowerManager
import android.provider.CalendarContract
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/**
 * Leave-by (0.11, LINK.md › Leave-by): runs with the car off, so its own alarm, not the link's calendarTick. Each run
 * re-arms the next alarm (LeaveBy.wake), then for every event in the next 3 h with a place whose 60 or 20 min check is
 * due (LeaveBy.due): one location, Routes TRAFFIC_AWARE to the event's address, then the line to the owner's Telegram and
 * a notification. The title goes only there; the log never has the title, the address or a coordinate.
 */
class LeaveByReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val app = c.applicationContext
        val result = goAsync() // network work: the broadcast (and the alarm's wake lock) lasts until finish
        // A kick from the app has no alarm wake lock: hold our own, past the worst case below (30 s + 13 + 13 s).
        val wake = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aqua:leaveby")
            .apply { setReferenceCounted(false); acquire(55_000L) }
        Thread({
            try { scan(app) } catch (e: Exception) { Log.w(LinkService.TAG, "leaveby: ${e.javaClass.simpleName}") }
            finally { wake.release(); result.finish() }
        }, "link-leaveby").start()
    }

    private class Event(val key: String, val begin: Long, val title: String, val where: String)

    private fun scan(c: Context): Unit = synchronized(LeaveByReceiver) { // a kick and an alarm at once must not send a check twice
        val p = LinkService.prefs(c)
        val am = c.getSystemService(AlarmManager::class.java)
        if (!p.getBoolean(K_ON, true) || c.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            am.cancel(alarm(c)); return
        }
        val now = System.currentTimeMillis()
        val events = events(c, now)
        if (events == null) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, now + LeaveBy.TICK_MS, alarm(c)); return }
        // Done checks per event instance ("id@begin": recurring instances share an id), kept only until the start.
        val done = JSONObject(p.getString(K_DONE, null) ?: "{}")
        done.keys().asSequence().toList().forEach { k -> if ((k.substringAfter('@').toLongOrNull() ?: 0L) < now) done.remove(k) }
        fun doneOf(e: Event) = done.optString(e.key).split(',').mapNotNull { it.toIntOrNull() }.toSet()
        // The next alarm first, so a failure below can't break the chain.
        val minutes = events.flatMap { e -> LeaveBy.CHECKS_MIN.filter { it !in doneOf(e) }.map { e.begin - it * 60_000L } }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, LeaveBy.wake(minutes, now), alarm(c))
        val due = events.mapNotNull { e -> LeaveBy.due(e.begin, now, doneOf(e))?.let { e to it } }
        // Marked before the network: one attempt per check, so a crash or a slow Routes never sends it twice.
        due.forEach { (e, n) -> done.put(e.key, (doneOf(e) + n).joinToString(",")) }
        p.edit().putString(K_DONE, done.toString()).apply()
        if (due.isEmpty()) return
        val here = locate(c)
        for ((e, n) in due) {
            // A broadcast has about 60 s, and an overrun kills the process that also holds the car link.
            if (System.currentTimeMillis() - now > 30_000L) { Log.i(LinkService.TAG, "leaveby: check $n skipped (time)"); continue }
            val s = here?.let { driveS(c, it, e.where) }
            if (s == null) { Log.i(LinkService.TAG, "leaveby: check $n no ${if (here == null) "location" else "route"}"); continue }
            val line = LeaveBy.line(e.title, LeaveBy.leaveBy(e.begin, s), e.begin, ((s + 59) / 60).toInt(), ZoneId.systemDefault())
            val tg = Tg.send(Vault.get(c, LinkService.K_BOT)?.let { String(it) }, p.getLong(LinkService.K_CHAT, 0L), line)
            notify(c, e.key, line)
            Log.i(LinkService.TAG, "leaveby: check $n sent, telegram=$tg") // never the line: it holds the title
        }
    }

    /** Instances starting in the next 3 h with a typed location, all-day events left out; null when the provider refuses. */
    private fun events(c: Context, now: Long): List<Event>? {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .also { ContentUris.appendId(it, now); ContentUris.appendId(it, now + 3 * 3600_000L) }.build()
        val begin = CalendarContract.Instances.BEGIN
        val loc = CalendarContract.Instances.EVENT_LOCATION
        return try {
            c.contentResolver.query(uri, arrayOf(CalendarContract.Instances.EVENT_ID, begin, CalendarContract.Instances.TITLE, loc),
                "$begin >= ? AND $loc IS NOT NULL AND $loc != '' AND ${CalendarContract.Instances.ALL_DAY} = 0", arrayOf(now.toString()), "$begin ASC")
                ?.use { q ->
                    val out = ArrayList<Event>()
                    while (q.moveToNext()) {
                        val title = q.getString(2)?.trim()?.take(80)?.takeIf { it.isNotEmpty() } ?: "your event"
                        out += Event("${q.getLong(0)}@${q.getLong(1)}", q.getLong(1), title, q.getString(3).trim().take(200))
                    }
                    out
                }
        } catch (e: Exception) { null }
    }

    /** One fix, at most 20 s; else the last known one if under 10 min old. Background: needs location "all the time". */
    private fun locate(c: Context): Location? {
        if (c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val lm = c.getSystemService(LocationManager::class.java)
        val provider = if (lm.hasProvider(LocationManager.FUSED_PROVIDER)) LocationManager.FUSED_PROVIDER else LocationManager.GPS_PROVIDER
        val got = arrayOfNulls<Location>(1)
        val latch = CountDownLatch(1)
        val cancel = CancellationSignal()
        lm.getCurrentLocation(provider, cancel, { it.run() }) { got[0] = it; latch.countDown() }
        if (!latch.await(20, TimeUnit.SECONDS)) cancel.cancel()
        return got[0] ?: lm.getLastKnownLocation(provider)?.takeIf { System.currentTimeMillis() - it.time < 10 * 60_000L }
    }

    /**
     * The drive in seconds from Routes (TRAFFIC_AWARE, field mask routes.duration), or null. The key is the Vault's maps_key
     * (adb only), restricted to this package and the release SHA-1: never the manifest's SDK-only key, which Routes refuses.
     */
    private fun driveS(c: Context, from: Location, to: String): Long? {
        val key = Vault.get(c, LinkService.K_MAPS)?.let { String(it) }?.takeIf { it.isNotBlank() } ?: return null
        val origin = JSONObject().put("location", JSONObject().put("latLng", JSONObject().put("latitude", from.latitude).put("longitude", from.longitude)))
        val body = JSONObject().put("origin", origin).put("destination", JSONObject().put("address", to))
            .put("travelMode", "DRIVE").put("routingPreference", "TRAFFIC_AWARE").toString()
        return try {
            val conn = URL("https://routes.googleapis.com/directions/v2:computeRoutes").openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 3000; conn.readTimeout = 10_000
                conn.requestMethod = "POST"; conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("X-Goog-Api-Key", key)
                conn.setRequestProperty("X-Goog-FieldMask", "routes.duration")
                // Google checks the key's Android restriction against these two.
                conn.setRequestProperty("X-Android-Package", c.packageName)
                conn.setRequestProperty("X-Android-Cert", certSha1(c))
                conn.outputStream.use { it.write(body.toByteArray()) }
                val code = conn.responseCode
                if (code !in 200..299) { Log.i(LinkService.TAG, "leaveby: Routes HTTP $code"); return null }
                val r = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optJSONArray("routes")?.optJSONObject(0)
                r?.optString("duration")?.removeSuffix("s")?.toDoubleOrNull()?.roundToLong()
            } finally { conn.disconnect() }
        } catch (e: Exception) { null } // offline or a timeout: the 20 min check is the second chance
    }

    /** SHA-1 of the signing certificate, upper-case hex without colons, as Google's Android key restriction expects. */
    private fun certSha1(c: Context): String = try {
        c.packageManager.getPackageInfo(c.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
            .signingInfo?.apkContentsSigners?.firstOrNull()
            ?.let { java.security.MessageDigest.getInstance("SHA-1").digest(it.toByteArray()).joinToString("") { b -> "%02X".format(b) } }.orEmpty()
    } catch (e: Exception) { "" }

    /** One notification per event: the 20 min line replaces the 60 min one. */
    private fun notify(c: Context, key: String, line: String) {
        if (c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Leave-by", NotificationManager.IMPORTANCE_DEFAULT))
        nm.notify(key.hashCode(), Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_car)
            .setContentTitle("Leave-by").setContentText(line).setStyle(Notification.BigTextStyle().bigText(line))
            .setAutoCancel(true).build())
    }

    companion object {
        const val K_ON = "leave_by" // Settings › Leave-by, on by default (it also needs the calendar permission)
        private const val K_DONE = "leave_done"
        private const val CHANNEL = "leaveby"

        /** Runs a scan now (and so arms or cancels the alarm): at service start (boot, app open) and from the switch. */
        fun kick(c: Context) = c.sendBroadcast(Intent(c, LeaveByReceiver::class.java))

        private fun alarm(c: Context) = PendingIntent.getBroadcast(c, 0, Intent(c, LeaveByReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
