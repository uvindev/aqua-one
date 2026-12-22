package com.iamuvin.copilot.link

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import java.time.ZoneId

/**
 * Crash and ANR capture without third parties (LINK.md › diag). Every way the process starts (app, boot, share, the
 * message listener, Leave-by) passes here, so the hook is always in. It stores one line, [Diag.crash], and chains on.
 */
class LinkApp : Application() {
    @SuppressLint("ApplySharedPref") // commit, not apply: the process dies right after the handler
    override fun onCreate() {
        super.onCreate()
        val store = LinkService.prefs(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e ->
            try { store.edit().putString(K_CRASH, Diag.crash(e)).commit() } catch (t: Throwable) { } // so the previous handler always runs
            previous?.uncaughtException(th, e)
        }
    }

    companion object {
        private const val K_CRASH = "last_crash" // Diag.crash of the last uncaught exception, until it is reported
        private const val K_SEEN = "diag_seen"   // timestamp of the newest exit already looked at
        private const val K_QUEUE = "diag_q"     // lines for the car, one per line, until a link takes them

        /**
         * The process exits since the last look that we report (Diag.reason), oldest first, each as one Diag.exit line;
         * the stored crash line rides on the newest Java crash (alone if none). Queued for the car and returned. Off main.
         * First run (no [K_SEEN]): the last 10 exits Android kept are reported, as they are real.
         */
        @Synchronized fun collect(c: Context): List<String> {
            val p = LinkService.prefs(c)
            val seen = p.getLong(K_SEEN, 0L)
            val exits = c.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(c.packageName, 0, 10).filter { it.timestamp > seen } // newest first
            var crash = p.getString(K_CRASH, null)
            val zone = ZoneId.systemDefault()
            val lines = exits.mapNotNull { x ->
                val label = Diag.reason(x.reason) ?: return@mapNotNull null
                val with = if (x.reason == ApplicationExitInfo.REASON_CRASH) crash.also { crash = null } else null
                Diag.exit(label, x.timestamp, zone, x.importance, x.pss, x.rss, with)
            }.reversed().toMutableList()
            crash?.let { lines += "Link crash · $it".take(Diag.MAX) }
            val queue = (p.getString(K_QUEUE, null)?.split('\n').orEmpty() + lines).takeLast(10)
            p.edit().putLong(K_SEEN, maxOf(seen, exits.maxOfOrNull { it.timestamp } ?: 0L)).remove(K_CRASH)
                .apply { if (queue.isEmpty()) remove(K_QUEUE) else putString(K_QUEUE, queue.joinToString("\n")) }.apply()
            return lines
        }

        /** Each queued line to [send] (the sealed link), then the queue goes. A throw (socket gone) keeps it for the next link. */
        @Synchronized fun drain(c: Context, send: (String) -> Unit) {
            val p = LinkService.prefs(c)
            p.getString(K_QUEUE, null)?.split('\n')?.forEach(send) ?: return
            p.edit().remove(K_QUEUE).apply()
        }
    }
}
