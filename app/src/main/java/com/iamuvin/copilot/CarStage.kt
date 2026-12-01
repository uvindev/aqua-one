package com.iamuvin.copilot

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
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
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/**
 * The car on its stage: 8 studio angles at 45° steps (assets/car/car_000 … car_315, .webp or .png),
 * with optional car_XXX_lights frames for the night/lights state.
 *
 * The next angle follows the finger: it fades in and slides a few percent while the current one
 * slides away, which reads as the car turning. Release settles it with an ease-out. While the car
 * is moving, frames swap instantly (CLAUDE.md rule 5). Without assets it shows the line-art placeholder.
 */
class CarStage(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    var moving = false
    /** Press and hold the car (no drag): marks a hazard (SPEC M2 #10). */
    var onHold: (() -> Unit)? = null
    private val hold = Runnable { held = true; performLongClick(); onHold?.invoke() }
    private var held = false
    var lights = false
        set(v) { if (field != v) { field = v; invalidate() } }

    private val day = arrayOfNulls<Bitmap>(ANGLES)
    private val night = arrayOfNulls<Bitmap>(ANGLES)
    private var placeholder: Bitmap? = null
    private var available = listOf(0)
    private var loaded = false
    private var spinPending = false

    // Transition state: showing `index`, blending towards `next` by `t` (0..1), sliding in `dir`.
    private var index = 0
    private var next = -1
    private var t = 0f
    private var dir = 1
    private var anim: ValueAnimator? = null
    private var downX = 0f
    private var dragging = false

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
        // One scale for every angle, set by the widest view (the profile), so the car keeps its size as it turns.
        val widest = found.mapNotNull { day[it]?.let(::carWidth) }.maxOrNull() ?: 0.8f
        post {
            zoom = (0.88f / widest).coerceIn(1f, 1.4f) // clear of the 4% edge feather, so nose and tail stay solid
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

    /** The car's share of the frame width: columns with bright pixels (white paint, glass, lights) on the studio dark. */
    private fun carWidth(b: Bitmap): Float {
        var lo = b.width
        var hi = -1
        for (y in (b.height * 30 / 100) until (b.height * 80 / 100) step 6) for (x in 0 until b.width step 3) {
            val c = b.getPixel(x, y)
            if (Color.red(c) + Color.green(c) + Color.blue(c) > 300) { if (x < lo) lo = x; if (x > hi) hi = x }
        }
        return if (hi > lo) (hi - lo).toFloat() / b.width else 0.8f
    }

    private var zoom = 1f

    private fun frame(i: Int): Bitmap? = (if (lights) night[i] else null) ?: day[i] ?: placeholder

    private fun neighbour(d: Int): Int {
        val at = available.indexOf(index).coerceAtLeast(0)
        return available[(at + d + available.size) % available.size]
    }

    /** One continuous turn around the car, easing out on the hero (front three-quarter). */
    fun spin() {
        if (!loaded) { spinPending = true; return }
        spinPending = false
        if (moving || available.size < 2 || dragging) return
        val steps = available.size // a full turn lands back on the hero
        fun step(n: Int) {
            if (n >= steps || moving) return
            val last = n == steps - 1
            go(neighbour(1), 1, if (last) 620L else 230L, if (last) DecelerateInterpolator(2f) else LinearInterpolator()) { step(n + 1) }
        }
        step(0)
    }

    /** Animate from the current blend to target, committing at 1. */
    private fun go(target: Int, d: Int, ms: Long, ease: android.animation.TimeInterpolator, then: (() -> Unit)? = null) {
        anim?.cancel()
        if (target == index) { reset(); then?.invoke(); return }
        if (next != target) { next = target; dir = d; t = 0f }
        if (moving) { commit(); then?.invoke(); return }
        anim = ValueAnimator.ofFloat(t, 1f).apply {
            duration = ms
            interpolator = ease
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: Animator) { cancelled = true }
                override fun onAnimationEnd(a: Animator) { if (!cancelled) { commit(); then?.invoke() } }
            })
            start()
        }
    }

    private fun settleBack() {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(t, 0f).apply {
            duration = (260 * t).toLong() + 80
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) { if (t <= 0f) reset() }
            })
            start()
        }
    }

    private fun commit() { index = next; reset() }
    private fun reset() { next = -1; t = 0f; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val cur = frame(index) ?: return
        fit(cur)
        val layer = canvas.saveLayer(shown, null)
        val incoming = if (next >= 0 && t > 0f) frame(next) else null
        if (incoming == null) draw(canvas, cur, 0f, 255)
        else {
            val shift = dst.width() * 0.05f
            draw(canvas, cur, -dir * shift * t, 255)
            draw(canvas, incoming, dir * shift * (1f - t), (dissolve(t) * 255).toInt())
        }
        canvas.drawRect(shown, mask) // feather the edges so the studio backdrop melts into the cockpit
        canvas.restoreToCount(layer)
        drawDial(canvas)
    }

    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotOn = context.getColor(R.color.champagne)
    private val dotOff = context.getColor(R.color.hairline)

    /** One dot per angle under the car; the lit one is where you are in the turn. */
    private fun drawDial(c: Canvas) {
        if (available.size < 2) return
        val d = resources.displayMetrics.density
        val gap = 14 * d
        val y = height - 6 * d
        var x = width / 2f - gap * (available.size - 1) / 2f
        val showing = if (next >= 0 && t > 0.5f) next else index
        for (i in available) {
            dot.color = if (i == showing) dotOn else dotOff
            c.drawCircle(x, y, if (i == showing) 3.5f * d else 2.5f * d, dot)
            x += gap
        }
    }

    // Smoothstep over the middle half: each angle stays solid at the ends, so the swap reads as a turn, not a double image.
    private fun dissolve(x: Float): Float {
        val k = ((x - 0.25f) / 0.5f).coerceIn(0f, 1f)
        return k * k * (3 - 2 * k)
    }

    private fun draw(c: Canvas, b: Bitmap, dx: Float, alpha: Int) {
        paint.alpha = alpha
        c.save()
        c.translate(dx, 0f)
        c.drawBitmap(b, null, dst, paint)
        c.restore()
    }

    private val shown = RectF()

    /**
     * Scaled so the car in its widest view spans 95% of the stage ([zoom], measured in [load]), never taller than
     * the stage allows; the empty studio margins fall outside the view. The feather follows the visible part, so the edges still melt into the cockpit.
     */
    private fun fit(b: Bitmap) {
        val s = min(width * zoom / b.width, height * 1.12f / b.height)
        val w = b.width * s
        val h = b.height * s
        val l = (width - w) / 2
        val top = (height - h) / 2
        if (dst.left == l && dst.top == top && dst.width() == w && dst.height() == h) return
        dst.set(l, top, l + w, top + h)
        shown.set(maxOf(dst.left, 0f), maxOf(dst.top, 0f), minOf(dst.right, width.toFloat()), minOf(dst.bottom, height.toFloat()))
        val stops = intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.BLACK, Color.TRANSPARENT)
        val hz = LinearGradient(shown.left, 0f, shown.right, 0f, stops, floatArrayOf(0f, 0.04f, 0.96f, 1f), Shader.TileMode.CLAMP)
        val vt = LinearGradient(0f, shown.top, 0f, shown.bottom, stops, floatArrayOf(0f, 0.18f, 0.82f, 1f), Shader.TileMode.CLAMP)
        mask.shader = ComposeShader(hz, vt, PorterDuff.Mode.DST_IN)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (available.size < 2) { if (e.actionMasked == MotionEvent.ACTION_UP) performClick(); return true }
        val slop = 12 * resources.displayMetrics.density
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                dragging = false
                held = false
                postDelayed(hold, 650)
                if (anim?.isRunning == true && next >= 0) { anim?.cancel(); if (t >= 0.5f) commit() else reset() } // grab mid-turn
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - downX
                if (!dragging && abs(dx) > slop) { dragging = true; removeCallbacks(hold) }
                if (dragging && !moving) {
                    val d = if (dx < 0) 1 else -1
                    val target = neighbour(d)
                    if (next != target) { next = target; dir = d }
                    t = (abs(dx) / (width * 0.4f)).coerceIn(0f, 1f) // finger leads the blend
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                if (held) { held = false; return true }
                val dx = e.x - downX
                when {
                    !dragging -> performClick()
                    moving -> { next = neighbour(if (dx < 0) 1 else -1); commit() }
                    t > 0.22f -> go(next, dir, (300 * (1f - t)).toLong() + 120, DecelerateInterpolator(1.8f))
                    else -> settleBack()
                }
                dragging = false
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    companion object { const val ANGLES = 8 }
}
