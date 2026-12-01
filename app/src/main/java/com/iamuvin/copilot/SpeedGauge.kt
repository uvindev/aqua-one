package com.iamuvin.copilot

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Motorsport-style analog speedometer (Toyota TRD feel, no trademark): a black dial, 0 to 180 km/h over 240°,
 * white numerals every 20, minor ticks every 10, the amber and red zones above the limit, and a red needle with a
 * soft glow on a black hub. The needle is part of the speed readout, the one thing allowed to move while driving
 * (CLAUDE.md rule 5); it glides to each 1 Hz reading over 0.9 s. The digital speed sits under the hub (layout).
 */
class SpeedGauge(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private val d = resources.displayMetrics.density
    private val face = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bezel = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d; color = 0x33FFFFFF }
    private val minor = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.5f * d; color = 0x99FFFFFF.toInt() }
    private val major = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 3 * d; color = Color.WHITE; strokeCap = Paint.Cap.ROUND }
    private val zone = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 6 * d; strokeCap = Paint.Cap.BUTT }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4 * d; color = 0x26FFFFFF; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(track).apply { color = context.getColor(R.color.champagne) }
    private val numerals = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = resources.getFont(R.font.schibsted_600)
        fontFeatureSettings = "tnum"
    }
    private val needle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = RED; strokeCap = Paint.Cap.ROUND }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55EB0A1E; strokeCap = Paint.Cap.ROUND }
    private val hub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0A0A0B.toInt() }
    private val hubRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = RED }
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

    /** The speed colour (champagne, amber, red) for the progress ring. */
    fun setColour(c: Int) {
        if (fill.color == c) return
        fill.color = c
        invalidate()
    }

    /** The limit in use: the amber zone starts at limit+1, the red zone at limit+10. */
    fun setLimit(kmh: Int) {
        if (limit == kmh) return
        limit = kmh
        invalidate()
    }

    private fun angle(v: Float) = START + SWEEP * (v.coerceIn(0f, MAX) / MAX)

    override fun onDraw(c: Canvas) {
        val pad = 10 * d
        val r = min(width, height) / 2f - pad // a full dial; the digital speed sits in the gap at its bottom
        val cx = width / 2f
        val cy = height / 2f
        // Dial face: near-black with a soft lift in the middle.
        face.shader = RadialGradient(cx, cy, r, intArrayOf(0xFF1A1C20.toInt(), 0xFF0B0C0E.toInt()), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, face)
        c.drawCircle(cx, cy, r, bezel)

        // Zones above the limit, just inside the rim: amber from limit+1, red from limit+10 to the end.
        val zr = r - 7 * d
        arc.set(cx - zr, cy - zr, cx + zr, cy + zr)
        zone.color = context.getColor(R.color.amber)
        c.drawArc(arc, angle(limit + 1f), angle(limit + 10f) - angle(limit + 1f), false, zone)
        zone.color = RED
        c.drawArc(arc, angle(limit + 10f), angle(MAX) - angle(limit + 10f), false, zone)

        // Ticks every 10, numerals every 20.
        numerals.textSize = r * 0.13f
        for (v in 0..MAX.toInt() step 10) {
            val a = Math.toRadians(angle(v.toFloat()).toDouble())
            val big = v % 20 == 0
            val r1 = r - 14 * d
            val r2 = r1 - (if (big) 14 else 8) * d
            c.drawLine(cx + r1 * cos(a).toFloat(), cy + r1 * sin(a).toFloat(), cx + r2 * cos(a).toFloat(), cy + r2 * sin(a).toFloat(), if (big) major else minor)
            if (big) {
                val rn = r2 - numerals.textSize * 0.95f
                c.drawText(v.toString(), cx + rn * cos(a).toFloat(), cy + rn * sin(a).toFloat() + numerals.textSize * 0.36f, numerals)
            }
        }

        // Progress ring in the speed colour, inside the numerals.
        val pr = r * 0.52f
        arc.set(cx - pr, cy - pr, cx + pr, cy + pr)
        c.drawArc(arc, START, SWEEP, false, track)
        if (shown > 0.5f) c.drawArc(arc, START, SWEEP * shown / MAX, false, fill)

        // Needle: a soft glow under a tapered red line, from just behind the hub to the ticks.
        val a = Math.toRadians(angle(shown).toDouble())
        val tip = r - 20 * d
        val tail = 14 * d
        val x1 = cx - tail * cos(a).toFloat(); val y1 = cy - tail * sin(a).toFloat()
        val x2 = cx + tip * cos(a).toFloat(); val y2 = cy + tip * sin(a).toFloat()
        glow.strokeWidth = 10 * d
        c.drawLine(x1, y1, x2, y2, glow)
        needle.strokeWidth = 4 * d
        c.drawLine(x1, y1, x2, y2, needle)

        // Hub: black with a red ring.
        c.drawCircle(cx, cy, 13 * d, hub)
        hubRing.strokeWidth = 3 * d
        c.drawCircle(cx, cy, 13 * d, hubRing)
    }

    companion object {
        private const val MAX = 180f
        private const val START = 150f
        private const val SWEEP = 240f
        private const val RED = 0xFFEB0A1E.toInt() // Toyota racing red
    }
}
