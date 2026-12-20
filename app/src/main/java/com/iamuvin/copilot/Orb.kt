package com.iamuvin.copilot

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/** Captain Aqua's ETA ring (docs/design, Main): 40 white ticks around a cyan orb. Static: drawn once per size. */
class Orb(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val ticks = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xBFFFFFFF.toInt(); strokeCap = Paint.Cap.ROUND }
    private val orb = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xD9FFFFFF.toInt() }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val s = w / 96f
        orb.shader = RadialGradient(w * 0.4f, h * 0.35f, 0.7f * 66f * s, intArrayOf(0xFF9BE7FF.toInt(), 0xFF38B9F0.toInt(), 0xFF1680C7.toInt()),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        ticks.strokeWidth = 2f * s
        rim.strokeWidth = 2f * s
    }

    override fun onDraw(c: Canvas) {
        val s = width / 96f
        val cx = width / 2f; val cy = height / 2f
        for (i in 0 until 40) {
            val a = Math.toRadians(i * 9.0)
            val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
            c.drawLine(cx + 40f * s * ca, cy + 40f * s * sa, cx + 47f * s * ca, cy + 47f * s * sa, ticks)
        }
        c.drawCircle(cx, cy, 33f * s, orb)
        c.drawCircle(cx, cy, 33f * s, rim)
    }
}
