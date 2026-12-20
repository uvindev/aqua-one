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
        val app = applicationContext
        // A Keystore failure must not crash the process (and LinkService with it), and one failed key must not drop the other.
        fun store(what: String, block: () -> Unit) =
            try { block(); Log.i(LinkService.TAG, "setup: $what stored") } // never the value
            catch (e: Exception) { Log.w(LinkService.TAG, "setup: $what not stored (${e.javaClass.simpleName})") }
        Thread({ // Keystore is slow: off the main thread
            gemini?.let { store("Gemini key") { Vault.put(app, LinkService.K_GEMINI, it.toByteArray()) } }
            bot?.let {
                store("bot token") {
                    Vault.put(app, LinkService.K_BOT, it.toByteArray())
                    LinkService.prefs(app).edit().putBoolean(LinkService.K_BOT_SENT, false).apply() // a new token goes to the player once
                }
            }
        }, "link-setup").start()
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
