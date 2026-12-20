package com.iamuvin.copilot.link

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log

/** Boot is one of the few background starts Android still allows for a location service (with "all the time"). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Intent.ACTION_BOOT_COMPLETED) return
        // Without both, startForeground would throw after a startForegroundService, and Android punishes that.
        if (c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED ||
            c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        try { LinkService.start(c) } catch (e: Exception) { Log.w(LinkService.TAG, "link not started at boot: ${e.javaClass.simpleName}") }
    }
}
