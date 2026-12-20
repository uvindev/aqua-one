package com.iamuvin.copilot.link

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** The phone's day look (docs/DESIGN.md › Phone look (day)) as plain Views: colours, Exo 2, cards, round buttons. */
object Ui {
    const val INK = 0xFF111418.toInt()
    const val INK2 = 0xFF5B6472.toInt()
    const val INK3 = 0xFF6B7480.toInt()
    const val ICON = 0xFF8A93A1.toInt()
    const val LINE = 0xFFE2E5EA.toInt()
    const val DIVIDER = 0xFFEEF0F3.toInt()
    const val BUTTON = 0xFFF7F8FA.toInt()
    const val GREEN = 0xFF34C46A.toInt()
    const val ALERT = 0xFFF2542D.toInt()
    const val AMBER = 0xFFE0A33A.toInt()
    const val OK_BG = 0xFFD5F5E2.toInt()
    const val OK_FG = 0xFF1C7A45.toInt()
    const val OFF_BG = 0xFFE6E8EC.toInt()
    private const val SHADOW = 0xFF181E2C.toInt()

    fun dp(c: Context, v: Number) = (v.toFloat() * c.resources.displayMetrics.density).roundToInt()

    private var exo: Typeface? = null // main thread only
    fun font(c: Context, weight: Int): Typeface =
        Typeface.create(exo ?: c.resources.getFont(R.font.exo2).also { exo = it }, weight, false)

    /** Ground: #F6F7F9 to #E9ECF0, top to bottom. */
    fun ground() = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFFF6F7F9.toInt(), 0xFFE9ECF0.toInt()))

    fun shape(c: Context, color: Int, radius: Number, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(c, radius).toFloat()
        if (stroke != 0) setStroke(dp(c, 1), stroke)
    }

    fun text(c: Context, sp: Float, weight: Int = 400, color: Int = INK, tnum: Boolean = false, s: CharSequence = "") = TextView(c).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        typeface = font(c, weight)
        setTextColor(color)
        includeFontPadding = false
        text = s
        if (tnum) fontFeatureSettings = "tnum" // rule 7: changing numbers keep their width
    }

    fun icon(c: Context, res: Int, color: Int, size: Int = 24) = ImageView(c).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(color)
        layoutParams = LinearLayout.LayoutParams(dp(c, size), dp(c, size))
    }

    /** White card, radius 22, soft shadow. */
    fun card(c: Context, vertical: Boolean = true, pad: Int = 16) = LinearLayout(c).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        background = shape(c, 0xFFFFFFFF.toInt(), 22)
        setPadding(dp(c, pad), dp(c, pad), dp(c, pad), dp(c, pad))
        soft(this, 6)
    }

    fun soft(v: View, elevation: Int) {
        v.elevation = dp(v.context, elevation).toFloat()
        v.outlineAmbientShadowColor = SHADOW
        v.outlineSpotShadowColor = SHADOW
    }

    /** A press ripple over [v], clipped to its corners. */
    fun press(v: View, radius: Number) {
        v.foreground = RippleDrawable(ColorStateList.valueOf(0x1F111418), null, shape(v.context, 0xFFFFFFFF.toInt(), radius))
        v.isClickable = true
    }

    /** A round neutral button (#F7F8FA, border #E2E5EA, raised) with a centred icon: [size] dp, at least 48 (the brief). */
    fun round(c: Context, res: Int, size: Int = 48, iconSize: Int = 22, radius: Int = size / 2, desc: String) =
        android.widget.FrameLayout(c).apply {
            background = shape(c, BUTTON, radius, LINE)
            soft(this, 3)
            press(this, radius)
            contentDescription = desc
            addView(icon(c, res, INK, iconSize), android.widget.FrameLayout.LayoutParams(dp(c, iconSize), dp(c, iconSize), Gravity.CENTER))
            layoutParams = LinearLayout.LayoutParams(dp(c, size), dp(c, size))
        }

    /** A black pill button (#111418, white text). */
    fun pill(c: Context, label: String, height: Int, sp: Float) = text(c, sp, 700, 0xFFFFFFFF.toInt(), s = label).apply {
        gravity = Gravity.CENTER
        background = shape(c, INK, height / 2)
        press(this, height / 2)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, height))
    }

    /** A 24 dp green check badge. */
    fun check(c: Context) = android.widget.FrameLayout(c).apply {
        background = shape(c, GREEN, 12)
        contentDescription = "Done"
        addView(icon(c, R.drawable.ic_check, 0xFFFFFFFF.toInt(), 14), android.widget.FrameLayout.LayoutParams(dp(c, 14), dp(c, 14), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(dp(c, 24), dp(c, 24))
    }

    fun lp(c: Context, w: Int, h: Int, weight: Float = 0f, top: Int = 0) =
        LinearLayout.LayoutParams(if (w > 0) dp(c, w) else w, if (h > 0) dp(c, h) else h, weight).apply { topMargin = dp(c, top) }

    /** Sets text only when it changed, so a 1 s refresh doesn't relayout the screen. */
    fun set(t: TextView, s: CharSequence) { if (t.text.toString() != s.toString()) t.text = s }
}
