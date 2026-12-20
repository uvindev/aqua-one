package com.iamuvin.copilot.link

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** The setup screen: status and the permission buttons (pairing comes from the car's QR, PairActivity). Ignores intent extras (SetupActivity takes them). */
class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private val tick = object : Runnable {
        override fun run() { refresh(); main.postDelayed(this, 1000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((24 * dp).toInt(), 0, (24 * dp).toInt(), 0) }
        fun text(size: Float) = TextView(this).apply { setTextColor(Color.WHITE); textSize = size; setPadding(0, (12 * dp).toInt(), 0, (12 * dp).toInt()) }
        fun button(label: Int, onClick: () -> Unit) = col.addView(Button(this).apply { setText(label); setOnClickListener { onClick() } })

        col.addView(text(24f).apply { setText(R.string.app_name) })
        status = text(16f).apply { fontFeatureSettings = "tnum" }
        col.addView(status)
        button(R.string.grant_location) { ask(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION) }
        // Android shows "Allow all the time" only in Settings, after foreground location is granted; this request opens it.
        button(R.string.grant_background) { ask(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
        button(R.string.grant_mic) { ask(Manifest.permission.RECORD_AUDIO) }
        button(R.string.grant_calendar) { ask(Manifest.permission.READ_CALENDAR) }
        button(R.string.grant_notifications) { ask(Manifest.permission.POST_NOTIFICATIONS) }
        if (Build.VERSION.SDK_INT >= 37) button(R.string.grant_local) { ask(Manifest.permission.ACCESS_LOCAL_NETWORK) }
        button(R.string.battery) { unrestricted() }

        val scroll = ScrollView(this).apply { setBackgroundColor(0xFF0B1530.toInt()); addView(col) }
        // Edge to edge is forced at target 35+: keep the content clear of the bars and the keyboard.
        scroll.setOnApplyWindowInsetsListener { v, i ->
            val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            i
        }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        startLink()
        main.post(tick)
    }

    override fun onPause() {
        main.removeCallbacks(tick)
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        startLink()
        refresh()
    }

    /** The service needs foreground location to start; without it the status line says so. In the foreground, so it may add the microphone. */
    private fun startLink() {
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) LinkService.start(this, mic = true)
    }

    private fun refresh() {
        fun yn(b: Boolean) = getString(if (b) R.string.yes else R.string.no)
        fun set(k: String) = getString(if (Vault.has(this, k)) R.string.set else R.string.not_set) // never unwrapped here: refresh runs every second
        status.text = getString(
            R.string.status,
            yn(LinkService.running), yn(LinkService.connected),
            yn(granted(Manifest.permission.ACCESS_FINE_LOCATION)), yn(granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)),
            yn(granted(Manifest.permission.RECORD_AUDIO)), yn(granted(Manifest.permission.POST_NOTIFICATIONS)),
            yn(Build.VERSION.SDK_INT < 37 || granted(Manifest.permission.ACCESS_LOCAL_NETWORK)), // only Android 17 asks
            yn(getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)),
            yn(Vault.has(this, LinkService.K_PAIR)), set(LinkService.K_GEMINI), set(LinkService.K_BOT),
        )
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun ask(vararg p: String) = requestPermissions(p, 1)

    // A sideloaded, single-purpose hub: Doze must not cut the hotspot socket. Not for Play, so the direct request is fine.
    @SuppressLint("BatteryLife")
    private fun unrestricted() =
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
}
