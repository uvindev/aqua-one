package com.iamuvin.copilot

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The co-pilot pill that floats over CarPlay (or any app) while Aqua One is in the background:
 * voice dot, speed, and the last spoken line for 6 s. Tap to talk, long-press to return to Aqua One,
 * drag to move (position remembered). Needs "display over other apps". Nothing in it animates.
 */
class Bubble(private val c: Context, private val onTap: () -> Unit, private val onOpen: () -> Unit) {

    private val wm = c.getSystemService(WindowManager::class.java)
    private val d = c.resources.displayMetrics.density
    private val ui = Handler(Looper.getMainLooper())
    private val prefs = MainActivity.prefs(c)
    private var shown = false

    private val dot = View(c).apply { background = c.getDrawable(R.drawable.bg_dot)?.mutate() }
    private val speed = TextView(c).apply {
        typeface = c.resources.getFont(R.font.schibsted_500)
        fontFeatureSettings = "tnum"
        textSize = 26f
        letterSpacing = -0.02f
        setTextColor(c.getColor(R.color.text))
        text = "0"
    }
    private val unit = TextView(c).apply {
        typeface = c.resources.getFont(R.font.schibsted_500)
        textSize = 11f
        letterSpacing = 0.18f
        setTextColor(c.getColor(R.color.text3))
        text = "KM/H"
    }
    private val caption = TextView(c).apply {
        textSize = 15f
        maxLines = 2
        maxWidth = (420 * d).toInt()
        setTextColor(c.getColor(R.color.text))
        visibility = View.GONE
    }
    private val root = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = c.getDrawable(R.drawable.bg_island) // Dynamic Island-style capsule
        minimumHeight = (60 * d).toInt() // a touch target, not just a label
        val p = (22 * d).toInt()
        setPadding(p, 0, p, 0)
        addView(dot, LinearLayout.LayoutParams((12 * d).toInt(), (12 * d).toInt()))
        addView(speed, LinearLayout.LayoutParams(-2, -2).apply { marginStart = (12 * d).toInt() })
        addView(unit, LinearLayout.LayoutParams(-2, -2).apply { marginStart = (6 * d).toInt() })
        addView(caption, LinearLayout.LayoutParams(-2, -2).apply { marginStart = (16 * d).toInt() })
    }

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = prefs.getInt("bubble_x", (24 * d).toInt())
        y = prefs.getInt("bubble_y", (24 * d).toInt())
    }

    init {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var downAt = 0L
        var dragged = false
        root.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y
                    downAt = e.eventTime; dragged = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragged && (abs(dx) > 12 * d || abs(dy) > 12 * d)) dragged = true
                    if (dragged) {
                        params.x = startX + dx.roundToInt()
                        params.y = startY + dy.roundToInt()
                        if (shown) wm.updateViewLayout(root, params)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (dragged) prefs.edit().putInt("bubble_x", params.x).putInt("bubble_y", params.y).apply()
                    else if (e.eventTime - downAt > 500) onOpen()
                    else { v.performClick(); onTap() }
                }
            }
            true
        }
    }

    fun show() {
        if (shown || !Settings.canDrawOverlays(c)) return
        try { wm.addView(root, params); shown = true } catch (e: Exception) { /* overlay refused: stay hidden */ }
    }

    fun hide() {
        if (!shown) return
        wm.removeView(root)
        shown = false
    }

    /** null while the speed isn't known: "—", never a made-up 0. */
    fun setSpeed(kmh: Float?) { speed.text = kmh?.roundToInt()?.toString() ?: "—" }

    fun setDot(colorRes: Int) { (dot.background as GradientDrawable).setColor(c.getColor(colorRes)) }

    private val clear = Runnable { caption.visibility = View.GONE }

    fun say(text: String) {
        caption.text = text
        caption.visibility = View.VISIBLE
        ui.removeCallbacks(clear)
        ui.postDelayed(clear, 6000)
    }
}
