package com.iamuvin.copilot

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * A 270° arc behind the speed number: hairline track, ticks every 20 km/h, champagne fill.
 * The fill glides to each 1 Hz GPS reading over the next second; it is part of the speed readout,
 * the one thing allowed to move while driving.
 */
class SpeedGauge(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private val d = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 6 * d; strokeCap = Paint.Cap.ROUND; color = context.getColor(R.color.hairline)
    }
    private val fill = Paint(track).apply { color = context.getColor(R.color.champagne) }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.5f * d; color = context.getColor(R.color.text3) }
    private val arc = RectF()
    private var shown = 0f
    private var glide: ValueAnimator? = null

    fun setSpeed(kmh: Float) {
        glide?.cancel()
        glide = ValueAnimator.ofFloat(shown, kmh.coerceIn(0f, MAX)).apply {
            duration = 900
            interpolator = LinearInterpolator()
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    /** The limit colour: champagne under the limit, amber, then red (MainActivity.colourSpeed). */
    fun setColour(c: Int) {
        if (fill.color == c) return
        fill.color = c
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val pad = 14 * d
        val r = min(width, height) / 2f - pad
        val cx = width / 2f
        val cy = height / 2f + r * 0.08f
        arc.set(cx - r, cy - r, cx + r, cy + r)
        c.drawArc(arc, START, SWEEP, false, track)
        if (shown > 0.5f) c.drawArc(arc, START, SWEEP * shown / MAX, false, fill)
        for (k in 0..(MAX / 20).toInt()) { // tick marks just inside the arc
            val a = Math.toRadians((START + SWEEP * k * 20 / MAX).toDouble())
            val r1 = r - 12 * d
            val r2 = r - 20 * d
            c.drawLine(cx + r1 * cos(a).toFloat(), cy + r1 * sin(a).toFloat(), cx + r2 * cos(a).toFloat(), cy + r2 * sin(a).toFloat(), tick)
        }
    }

    companion object {
        private const val MAX = 140f
        private const val START = 135f
        private const val SWEEP = 270f
    }
}
