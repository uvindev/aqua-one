package com.iamuvin.copilot

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log

/**
 * Keeps Aqua One's process in the foreground while CarPlay (ZLink, CarbitLink) owns the screen, so GPS,
 * the voice, guidance, trip stats and Telegram keep running underneath. It only holds priority; the work
 * stays in MainActivity. Android 11 rule: started while Aqua One is visible, typed location + microphone.
 */
class CopilotService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Co-pilot", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("${MainActivity.callSign(this)} is riding along")
            .setContentText("GPS, voice and guidance keep working under CarPlay.")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                    type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                startForeground(ID, n, type)
            } else startForeground(ID, n)
        } catch (e: Exception) {
            Log.w(MainActivity.TAG, "co-pilot service not started: $e") // e.g. location not granted yet
            stopSelf()
        }
        return START_STICKY
    }

    companion object {
        private const val CHANNEL = "copilot"
        private const val ID = 7014
    }
}
