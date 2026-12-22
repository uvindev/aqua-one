package com.iamuvin.copilot.link

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log

/**
 * adb's door for secrets (docs/LINK.md › Secrets on the Pixel). Only DUMP holders can start it, so another app
 * can't plant a key. Wraps the extras into private prefs (Vault), never shows or logs them, then opens the setup screen.
 */
class SetupActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val gemini = intent.getStringExtra(LinkService.K_GEMINI)?.trim()?.takeIf { it.isNotEmpty() }
        val bot = intent.getStringExtra(LinkService.K_BOT)?.trim()?.takeIf { it.isNotEmpty() }
        val maps = intent.getStringExtra(LinkService.K_MAPS)?.trim()?.takeIf { it.isNotEmpty() }
        // 0.10 test mode by adb: --ez test_mode true|false (same rules as the Settings row: parked, car on, 15 min).
        if (intent.hasExtra("test_mode")) {
            val ok = if (intent.getBooleanExtra("test_mode", false))
                LinkService.test.start(android.os.SystemClock.elapsedRealtime(), LinkService.kmhNow() >= 5f, LinkService.carOn())
            else { LinkService.test.stop(); true }
            Log.i(LinkService.TAG, "test mode ${if (intent.getBooleanExtra("test_mode", false)) if (ok) "on" else "refused (moving or car off)" else "off"}")
        }
        val app = applicationContext
        // A Keystore failure must not crash the process (and LinkService with it), and one failed key must not drop the other.
        fun store(what: String, block: () -> Unit) =
            try { block(); Log.i(LinkService.TAG, "setup: $what stored") } // never the value
            catch (e: Exception) { Log.w(LinkService.TAG, "setup: $what not stored (${e.javaClass.simpleName})") }
        Thread({ // Keystore is slow: off the main thread
            gemini?.let { store("Gemini key") { Vault.put(app, LinkService.K_GEMINI, it.toByteArray()) } }
            maps?.let { store("maps key") { Vault.put(app, LinkService.K_MAPS, it.toByteArray()) } }
            bot?.let {
                store("bot token") {
                    Vault.put(app, LinkService.K_BOT, it.toByteArray())
                    LinkService.prefs(app).edit().putBoolean(LinkService.K_BOT_SENT, false).apply() // a new token goes to the player once
                }
            }
        }, "link-setup").start()
        // Its own empty task affinity (manifest) means its task ends with it, so the next adb am start always makes a
        // fresh SetupActivity that reads its extras; otherwise Android only brings the old task to the front.
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}
