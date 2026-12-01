package com.iamuvin.copilot

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.util.Log
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/**
 * The car on its stage: 8 studio angles at 45° steps (assets/car/car_000 … car_315, .webp or .png),
 * with optional car_XXX_lights frames for the night/lights state. Swipe snaps between angles with a
 * short crossfade; while moving, frames swap instantly. Without assets it shows the line-art placeholder.
 */
class CarStage(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    var moving = false
    var lights = false
        set(v) { if (field != v) { field = v; invalidate() } }

    private val day = arrayOfNulls<Bitmap>(ANGLES)
    private val night = arrayOfNulls<Bitmap>(ANGLES)
    private var placeholder: Bitmap? = null
    private var available = listOf(0)
    private var index = 0
    private var from = 0
    private var fade = 1f
    private var fader: ValueAnimator? = null
    private var loaded = false
    private var spinPending = false
    private var downX = 0f

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val mask = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private val dst = RectF()

    init { Thread(::load).start() }

    private fun load() {
        val names = context.assets.list("car")?.toSet().orEmpty()
        fun read(base: String) = listOf("$base.webp", "$base.png").firstOrNull { it in names }?.let { decode("car/$it") }
        for (i in 0 until ANGLES) {
            val base = String.format(Locale.US, "car_%03d", i * 45)
            day[i] = read(base)
            night[i] = read("${base}_lights")
        }
        val found = (0 until ANGLES).filter { day[it] != null }
        if (found.isEmpty()) placeholder = BitmapFactory.decodeResource(resources, R.drawable.car_placeholder)
        post {
            available = found.ifEmpty { listOf(0) }
            index = available.first()
            loaded = true
            invalidate()
            if (spinPending) spin()
        }
    }

    // Decode at most ~960 px wide: 12 frames stay near 25 MB on the 2 GB player.
    private fun decode(path: String): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
        context.assets.open(path).use { BitmapFactory.decodeStream(it, null, o) }
        while (o.outWidth / (o.inSampleSize * 2) >= 960) o.inSampleSize *= 2
        o.inJustDecodeBounds = false
        context.assets.open(path).use { BitmapFactory.decodeStream(it, null, o) }
    } catch (e: Exception) {
        Log.w(MainActivity.TAG, "car frame $path: $e")
        null
    }

    private fun frame(i: Int): Bitmap? = (if (lights) night[i] else null) ?: day[i] ?: placeholder

    /** One turn around the car through every angle, ending on the hero (front three-quarter). */
    fun spin() {
        if (!loaded) { spinPending = true; return }
        spinPending = false
        if (moving || available.size < 2) return
        val order = available.filter { it > index } + available.filter { it <= index }
        order.forEachIndexed { n, i -> postDelayed({ show(i) }, n * 300L) }
        postDelayed({ show(available.first()) }, order.size * 300L)
    }

    private fun step(dir: Int) {
        val at = available.indexOf(index).coerceAtLeast(0)
        show(available[(at + dir + available.size) % available.size])
    }

    private fun show(i: Int) {
        if (i == index) return
        from = index
        index = i
        fader?.cancel()
        if (moving) { fade = 1f; invalidate(); return }
        fader = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240
            addUpdateListener { fade = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val cur = frame(index) ?: return
        fit(cur)
        val layer = canvas.saveLayer(dst, null)
        if (fade < 1f) frame(from)?.let { paint.alpha = 255; canvas.drawBitmap(it, null, dst, paint) }
        paint.alpha = (fade * 255).toInt()
        canvas.drawBitmap(cur, null, dst, paint)
        canvas.drawRect(dst, mask) // feather the edges so the studio backdrop melts into the cockpit
        canvas.restoreToCount(layer)
    }

    private fun fit(b: Bitmap) {
        val s = min(width / b.width.toFloat(), height / b.height.toFloat())
        val w = b.width * s
        val h = b.height * s
        val l = (width - w) / 2
        val t = (height - h) / 2
        if (dst.left == l && dst.top == t && dst.width() == w && dst.height() == h) return
        dst.set(l, t, l + w, t + h)
        val stops = intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.BLACK, Color.TRANSPARENT)
        val hz = LinearGradient(dst.left, 0f, dst.right, 0f, stops, floatArrayOf(0f, 0.09f, 0.91f, 1f), Shader.TileMode.CLAMP)
        val vt = LinearGradient(0f, dst.top, 0f, dst.bottom, stops, floatArrayOf(0f, 0.22f, 0.78f, 1f), Shader.TileMode.CLAMP)
        mask.shader = ComposeShader(hz, vt, PorterDuff.Mode.DST_IN)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> downX = e.x
            MotionEvent.ACTION_UP -> {
                val dx = e.x - downX
                if (abs(dx) > 48 * resources.displayMetrics.density) step(if (dx < 0) 1 else -1) else performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    companion object { const val ANGLES = 8 }
}
