package com.iamuvin.copilot.link

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowInsets
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.iamuvin.copilot.link.Ui.dp
import com.iamuvin.copilot.link.Ui.text

/**
 * The parked Camera check (0.10): the back camera's preview and a "Road visible" tick. Pixel Vision stays off until it
 * is ticked (prefs road_ok; LinkService hears the change). Parked only, since the preview moves (rule 5): it closes as
 * soon as the car's snap says driving. Nothing is recorded. A platform Activity is no LifecycleOwner, so it drives its own.
 */
class CameraCheckActivity : Activity(), LifecycleOwner {
    private val reg = LifecycleRegistry(this)
    override fun getLifecycle(): Lifecycle = reg // lifecycle 2.5.1 (what CameraX resolves to here): a Java getter
    private val main = Handler(Looper.getMainLooper())
    private lateinit var preview: PreviewView
    private val moving = object : Runnable {
        override fun run() {
            if (LinkService.snap?.optString("s") == "driving") { finish(); return }
            main.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        reg.currentState = Lifecycle.State.CREATED
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        preview = PreviewView(this)
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))
        val card = Ui.card(this)
        card.addView(text(this, 15f, 600, s = "Camera check"))
        card.addView(text(this, 13f, color = Ui.INK2, s = "Mount the Pixel and aim the back camera through the windscreen. " +
            "Tick when the road ahead fills the middle of the picture."), Ui.lp(this, -1, -2, top = 6))
        val p = LinkService.prefs(this)
        val tick = CheckBox(this).apply {
            setText(R.string.road_visible)
            typeface = Ui.font(this@CameraCheckActivity, 600)
            textSize = 15f
            minHeight = dp(this@CameraCheckActivity, 48)
            isChecked = p.getBoolean(Ai.K_ROAD, false)
            setOnCheckedChangeListener { _, on -> p.edit().putBoolean(Ai.K_ROAD, on).apply() }
        }
        card.addView(tick, Ui.lp(this, -1, -2, top = 8))
        val done = Ui.pill(this, "Done", 48, 15f).apply { setOnClickListener { finish() } }
        card.addView(done, Ui.lp(this, -1, 48, top = 8))
        root.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            val m = dp(this@CameraCheckActivity, 16); setMargins(m, m, m, m)
        })
        root.setOnApplyWindowInsetsListener { _, i ->
            val b = i.getInsets(WindowInsets.Type.systemBars())
            card.translationY = -b.bottom.toFloat()
            i
        }
        setContentView(root)
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) bind()
        else { Toast.makeText(this, "The camera check needs the camera", Toast.LENGTH_SHORT).show(); finish() }
    }

    override fun onStart() { super.onStart(); reg.currentState = Lifecycle.State.STARTED }

    override fun onResume() {
        super.onResume()
        open = true // Full Power leaves the cameras alone meanwhile (Ai.update)
        reg.currentState = Lifecycle.State.RESUMED
        main.post(moving)
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) bind()
    }

    override fun onPause() {
        open = false // MainActivity's onResume restarts the service, and Ai.update takes the cameras back
        main.removeCallbacks(moving)
        reg.currentState = Lifecycle.State.STARTED
        super.onPause()
    }

    override fun onStop() { reg.currentState = Lifecycle.State.CREATED; super.onStop() }
    override fun onDestroy() { reg.currentState = Lifecycle.State.DESTROYED; super.onDestroy() }

    /** The back camera's preview only. unbindAll: the check takes the cameras from Full Power while it is open. */
    private fun bind() {
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({
            if (reg.currentState != Lifecycle.State.RESUMED) return@addListener
            try {
                val pr = f.get()
                pr.unbindAll()
                pr.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) })
            } catch (e: Exception) {
                android.util.Log.w(LinkService.TAG, "camera check: ${e.javaClass.simpleName}")
                Toast.makeText(this, "The camera is busy", Toast.LENGTH_SHORT).show()
            }
        }, mainExecutor)
    }

    companion object {
        @Volatile var open = false
    }
}
