package com.iamuvin.copilot.link

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Opened by the car's pairing QR (aquaone-link://pair?k=...). Any web page or app can fire that link, so the secret
 * is stored only when Uvin taps Pair, after he checks the car code against the one on the car's pairing screen. Storing it replaces
 * the old secret, and LinkService drops the connected player. Never shows or logs the secret (the code is a hash prefix).
 */
class PairActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setHideOverlayWindows(true) // no overlay can cover or change the car code
        val secret = intent.dataString?.let(Wire::pairSecret)
        if (secret == null) { toast(R.string.bad_link); finish(); return }
        val dp = resources.displayMetrics.density
        val pad = (24 * dp).toInt()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad); setBackgroundColor(0xFF0B1530.toInt()) }
        col.addView(TextView(this).apply { text = getString(R.string.pair_ask, Wire.fingerprint(secret)); setTextColor(Color.WHITE); textSize = 20f; setPadding(0, 0, 0, pad) })
        col.addView(Button(this).apply {
            setText(R.string.pair)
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
        })
        col.addView(Button(this).apply { setText(R.string.cancel); setOnClickListener { finish() } })
        // Edge to edge is forced at target 35+: keep the buttons clear of the bars.
        col.setOnApplyWindowInsetsListener { v, i ->
            val b = i.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(pad + b.left, pad + b.top, pad + b.right, pad + b.bottom)
            i
        }
        setContentView(col)
    }

    private fun toast(s: Int) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
