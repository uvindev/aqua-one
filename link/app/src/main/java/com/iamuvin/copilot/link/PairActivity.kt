package com.iamuvin.copilot.link

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.iamuvin.copilot.link.Ui.dp
import com.iamuvin.copilot.link.Ui.lp
import com.iamuvin.copilot.link.Ui.text

/**
 * Opened by the car's pairing QR (aquaone-link://pair?k=...), in the day look (docs/design/LinkPair.dc.html). Any web
 * page or app can fire that link, so the secret is stored only when Uvin taps Pair, after he checks the car code against
 * the one on the car's pairing screen. Storing it replaces the old secret, and LinkService drops the connected player.
 * Never shows or logs the secret (the code is a hash prefix). It runs before any link, so no name or plate: "Aqua One".
 */
class PairActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setHideOverlayWindows(true) // no overlay can cover or change the car code
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) // no screenshot, recording or recents picture of the code
        val secret = intent.dataString?.let(Wire::pairSecret)
        if (secret == null) { toast(R.string.bad_link); finish(); return }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = Ui.ground(); clipToPadding = false }

        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(Ui.round(this, R.drawable.ic_back, 48, 20, desc = getString(R.string.cancel)).apply { setOnClickListener { finish() } })
        head.addView(text(this, 24f, 700, s = "Pair with this car?"), lp(this, 0, -2, 1f).apply { marginStart = dp(this@PairActivity, 12) })
        col.addView(head)

        val car = Ui.card(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
        car.addView(ImageView(this).apply { setImageResource(R.drawable.car); scaleType = ImageView.ScaleType.FIT_CENTER; contentDescription = "The car" }, lp(this, -1, 160))
        car.addView(text(this, 19f, 600, s = "Aqua One"), lp(this, -2, -2, top = 6))
        car.addView(text(this, 13f, color = Ui.INK2, s = "Nakamichi player in the Toyota Aqua"), lp(this, -2, -2, top = 4))
        col.addView(car, lp(this, -1, -2, top = 16))

        val code = Ui.card(this)
        code.addView(text(this, 12f, 600, Ui.INK3, s = "CHECK THE CAR CODE").apply { letterSpacing = 0.14f })
        // As the car shows it ("Car code FC8B64"), so the two compare at a glance.
        code.addView(text(this, 44f, 700, tnum = true, s = Wire.fingerprint(secret)).apply { letterSpacing = 0.08f }, lp(this, -2, -2, top = 6))
        code.addView(text(this, 14f, color = Ui.INK2, s = getString(R.string.pair_check)).apply { setLineSpacing(0f, 1.3f) }, lp(this, -2, -2, top = 6))
        col.addView(code, lp(this, -1, -2, top = 16))

        val warn = LinearLayout(this).apply { setPadding(dp(this@PairActivity, 4), 0, dp(this@PairActivity, 4), 0) }
        warn.addView(Ui.icon(this, R.drawable.ic_shield, 0xFFB26A00.toInt(), 20))
        warn.addView(text(this, 13f, color = Ui.INK2, s = getString(R.string.pair_warn)).apply { setLineSpacing(0f, 1.3f) },
            lp(this, 0, -2, 1f).apply { marginStart = dp(this@PairActivity, 10) })
        col.addView(warn, lp(this, -1, -2, top = 16))
        col.addView(View(this), lp(this, -1, 0, 1f))

        col.addView(Ui.pill(this, getString(R.string.pair), 56, 17f).apply {
            filterTouchesWhenObscured = true // an overlay can't tap Pair for him
            setOnClickListener {
                isEnabled = false
                Thread({
                    val done = try {
                        Vault.put(this@PairActivity, LinkService.K_PAIR, secret) // Keystore: off the main thread
                        Log.i(LinkService.TAG, "pair: secret stored") // never the secret
                        R.string.paired
                    } catch (e: Exception) { // a Keystore failure must not take LinkService down with this process
                        Log.w(LinkService.TAG, "pair: not stored (${e.javaClass.simpleName})")
                        R.string.pair_failed
                    }
                    runOnUiThread { toast(done); finish() }
                }, "link-pair").start()
            }
        }, lp(this, -1, 56, top = 16))
        col.addView(text(this, 15f, 600, s = getString(R.string.cancel)).apply {
            gravity = Gravity.CENTER
            background = Ui.shape(this@PairActivity, 0xFFFFFFFF.toInt(), 26, Ui.LINE)
            Ui.press(this, 26)
            setOnClickListener { finish() }
        }, lp(this, -1, 52, top = 10))

        val scroll = ScrollView(this).apply { isFillViewport = true; background = Ui.ground(); addView(col) }
        // Edge to edge is forced at target 35+: keep the buttons clear of the bars.
        val pad = dp(this, 20)
        scroll.setOnApplyWindowInsetsListener { _, i ->
            val b = i.getInsets(WindowInsets.Type.systemBars())
            col.setPadding(pad + b.left, dp(this, 12) + b.top, pad + b.right, dp(this, 32) + b.bottom)
            i
        }
        setContentView(scroll)
        window.insetsController?.setSystemBarsAppearance(
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
    }

    private fun toast(s: Int) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
