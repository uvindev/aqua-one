package com.iamuvin.copilot

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Modern luxury speedometer: one thin 270° arc that fills and softly glows in the speed colour (champagne, amber,
 * red), quiet dots every 20 km/h with only 0, 60, 120 and 180 labelled, and a small white marker at the limit.
 * The large digital speed sits in the centre (layout). The fill glides to each 1 Hz reading; it is part of the speed
 * readout, the one thing allowed to move while driving (CLAUDE.md rule 5).
 */
class SpeedGauge(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private val d = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 8 * d; strokeCap = Paint.Cap.ROUND; color = 0x1FFFFFFF }
    private val fill = Paint(track).apply { color = context.getColor(R.color.champagne) }
    private val glow = Paint(track).apply { strokeWidth = 20 * d }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x59FFFFFF }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.text3)
        textAlign = Paint.Align.CENTER
        typeface = resources.getFont(R.font.schibsted_500)
        fontFeatureSettings = "tnum"
        textSize = 13 * d
    }
    private val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); strokeWidth = 3 * d; strokeCap = Paint.Cap.ROUND }
    private val arc = RectF()
    private var shown = 0f
    private var limit = 70
    private var glide: ValueAnimator? = null

    fun setSpeed(kmh: Float) {
        glide?.cancel()
        glide = ValueAnimator.ofFloat(shown, kmh.coerceIn(0f, MAX)).apply {
            duration = 900
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    /** The speed colour (champagne, amber, red) for the fill and its glow. */
    fun setColour(c: Int) {
        if (fill.color == c) return
        fill.color = c
        glow.color = (c and 0x00FFFFFF) or 0x33000000
        invalidate()
    }

    /** The limit in use, marked on the arc. */
    fun setLimit(kmh: Int) {
        if (limit == kmh) return
        limit = kmh
        invalidate()
    }

    private fun angle(v: Float) = START + SWEEP * (v.coerceIn(0f, MAX) / MAX)

    override fun onDraw(c: Canvas) {
        val pad = 16 * d
        val r = min(width / 2f, height / 2f + 12 * d) - pad
        val cx = width / 2f
        val cy = height / 2f + 10 * d
        arc.set(cx - r, cy - r, cx + r, cy + r)
        if (glow.color == 0) glow.color = 0x33CBB089
        c.drawArc(arc, START, SWEEP, false, track)
        if (shown > 0.5f) {
            c.drawArc(arc, START, SWEEP * shown / MAX, false, glow)
            c.drawArc(arc, START, SWEEP * shown / MAX, false, fill)
        }
        // Quiet dots every 20, labels only at 0, 60, 120, 180.
        val rd = r - 18 * d
        for (v in 0..MAX.toInt() step 20) {
            val a = Math.toRadians(angle(v.toFloat()).toDouble())
            c.drawCircle(cx + rd * cos(a).toFloat(), cy + rd * sin(a).toFloat(), 1.8f * d, dot)
            if (v % 60 == 0) {
                val rl = r - 36 * d
                c.drawText(v.toString(), cx + rl * cos(a).toFloat(), cy + rl * sin(a).toFloat() + label.textSize * 0.36f, label)
            }
        }
        // The limit: a short white marker across the arc.
        val la = Math.toRadians(angle(limit.toFloat()).toDouble())
        val r1 = r - 9 * d
        val r2 = r + 9 * d
        c.drawLine(cx + r1 * cos(la).toFloat(), cy + r1 * sin(la).toFloat(), cx + r2 * cos(la).toFloat(), cy + r2 * sin(la).toFloat(), marker)
    }

    companion object {
        private const val MAX = 180f
        private const val START = 135f
        private const val SWEEP = 270f
    }
}
