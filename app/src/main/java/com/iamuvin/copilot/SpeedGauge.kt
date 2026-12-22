package com.iamuvin.copilot

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.sin

/**
 * The IAMUVIN Airlines speed gauge (docs/design): a gradient arc, green #2FE6A0 → cyan #45C8F5 → violet #9180FF,
 * over a faint track and a dim copy of the whole gradient, filled up to the speed, with a white knob at the speed,
 * ticks every 20 km/h and an amber marker at the limit. [big] = the 240° in-flight gauge (520×390, max 160);
 * otherwise the 200° boarding gauge (260×156, max 140). Geometry is the design's, scaled to the view's width.
 * The fill glides to each reading: it is the speed readout, the one thing allowed to move while driving (rule 5).
 */
class SpeedGauge(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    var big = false
        set(v) { field = v; spectrum = null; invalidate() }

    private val d = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = 0x1FFFFFFF }
    private val dim = Paint(track).apply { alpha = 72 } // the whole gradient at .28
    private val fill = Paint(track)
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt(); strokeCap = Paint.Cap.ROUND }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.text2)
        textAlign = Paint.Align.CENTER
        typeface = resources.getFont(R.font.exo2_500)
        fontFeatureSettings = "tnum"
    }
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val knobRim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.amber); strokeCap = Paint.Cap.ROUND }
    private val arc = RectF()
    private var spectrum: SweepGradient? = null
    private var shown = 0f
    private var limit = 70
    private var glide: ValueAnimator? = null

    // Design geometry, in its own viewBox units: centre, radius, stroke, start angle (clockwise from 3 o'clock), sweep.
    private val vbW get() = if (big) 480f else 260f
    private val cx0 get() = if (big) 240f else 130f
    private val cy0 get() = if (big) 240f else 132f
    private val r0 get() = if (big) 200f else 104f
    private val stroke0 get() = if (big) 18f else 12f
    private val start get() = if (big) 150f else 170f
    private val sweep get() = if (big) 240f else 200f
    private val max get() = if (big) 160f else 140f

    fun setSpeed(kmh: Float) {
        glide?.cancel()
        if (!isShown) { shown = kmh.coerceIn(0f, max); invalidate(); return } // hidden gauge: no animator ticking off screen
        glide = ValueAnimator.ofFloat(shown, kmh.coerceIn(0f, max)).apply {
            duration = 900
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    /** The speed number carries the warning colour; the arc keeps its gradient. Kept for the old call sites. */
    @Suppress("UNUSED_PARAMETER") fun setColour(c: Int) {}

    fun setLimit(kmh: Int) { if (limit != kmh) { limit = kmh; invalidate() } }

    private fun angle(v: Float) = start + sweep * (v.coerceIn(0f, max) / max)

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { spectrum = null }

    override fun onDraw(c: Canvas) {
        val s = width / vbW
        val cx = cx0 * s
        val cy = cy0 * s
        val r = r0 * s
        val sw = stroke0 * s
        arc.set(cx - r, cy - r, cx + r, cy + r)
        track.strokeWidth = sw; dim.strokeWidth = sw; fill.strokeWidth = sw // no per-frame list: onDraw runs every frame of a glide
        if (spectrum == null) {
            // The gradient's seam sits mid-gap, where nothing is drawn, so the round caps never show the wrong colour.
            val f = sweep / 360f
            val g = (1 - f) / 2
            spectrum = SweepGradient(cx, cy, intArrayOf(GREEN, GREEN, CYAN, VIOLET, VIOLET), floatArrayOf(0f, g, g + f / 2, g + f, 1f))
                .apply { setLocalMatrix(Matrix().apply { setRotate(start - g * 360f, cx, cy) }) }
        }
        dim.shader = spectrum
        dim.alpha = if (big) 72 else 255 // boarding: the design's full gradient, lit; in flight: dim, filled to the speed
        fill.shader = spectrum
        c.drawArc(arc, start, sweep, false, track)
        c.drawArc(arc, start, sweep, false, dim)
        if (shown > 0.5f) c.drawArc(arc, start, sweep * shown / max, false, fill)

        // Ticks every 20 inside the arc; labels inside the ticks (the boarding gauge leaves out its two ends).
        tick.strokeWidth = (if (big) 2.5f else 2f) * s
        label.textSize = (if (big) 14f else 11f) * s
        val t1 = r - (if (big) 27f else 15f) * s
        val t2 = r - (if (big) 37f else 22f) * s
        val lr = r - (if (big) 60f else 38f) * s
        var v = 0
        while (v <= max.toInt()) {
            val a = Math.toRadians(angle(v.toFloat()).toDouble())
            val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
            c.drawLine(cx + t1 * ca, cy + t1 * sa, cx + t2 * ca, cy + t2 * sa, tick)
            if (big || (v != 0 && v != max.toInt())) c.drawText(LABELS[v / 20], cx + lr * ca, cy + lr * sa + label.textSize * 0.36f, label)
            v += 20
        }

        // The limit: a short amber line across the arc.
        val la = Math.toRadians(angle(limit.toFloat()).toDouble())
        val m1 = r - sw * 0.9f; val m2 = r + sw * 0.9f
        marker.strokeWidth = (if (big) 3.5f else 2.5f) * s
        c.drawLine(cx + m1 * cos(la).toFloat(), cy + m1 * sin(la).toFloat(), cx + m2 * cos(la).toFloat(), cy + m2 * sin(la).toFloat(), marker)

        // The knob at the speed, rimmed in the gradient's colour at that point.
        val ka = Math.toRadians(angle(shown).toDouble())
        val kx = cx + r * cos(ka).toFloat(); val ky = cy + r * sin(ka).toFloat()
        val frac = shown / max
        knobRim.color = if (frac < 0.5f) blend(GREEN, CYAN, frac * 2) else blend(CYAN, VIOLET, (frac - 0.5f) * 2)
        knobRim.strokeWidth = (if (big) 4f else 3f) * s
        val kr = (if (big) 13f else 8f) * s
        c.drawCircle(kx, ky, kr, knob)
        c.drawCircle(kx, ky, kr, knobRim)
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(sh: Int) = (((a shr sh) and 0xFF) * (1 - t) + ((b shr sh) and 0xFF) * t).toInt() shl sh
        return (0xFF shl 24) or ch(16) or ch(8) or ch(0)
    }

    companion object {
        private const val GREEN = 0xFF2FE6A0.toInt()
        private const val CYAN = 0xFF45C8F5.toInt()
        private const val VIOLET = 0xFF9180FF.toInt()
        private val LABELS = Array(9) { (it * 20).toString() } // 0…160, made once
    }
}
