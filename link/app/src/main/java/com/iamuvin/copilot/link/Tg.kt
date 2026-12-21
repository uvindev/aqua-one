package com.iamuvin.copilot.link

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Telegram sendMessage from the Pixel's own SIM (LINK.md › Telegram on the Pixel). Never logs the URL: it holds the token. */
object Tg {
    /** True when Telegram took it. False with no token or chat, offline, or any refusal; the caller decides on a retry. */
    fun send(token: String?, chat: Long, text: String): Boolean {
        if (token.isNullOrEmpty() || chat == 0L) return false
        return try {
            val c = URL("https://api.telegram.org/bot$token/sendMessage").openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 3000; c.readTimeout = 10_000
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                c.outputStream.use { it.write("chat_id=$chat&text=${URLEncoder.encode(text, "UTF-8")}".toByteArray()) }
                c.responseCode == 200
            } finally { c.disconnect() }
        } catch (e: Exception) { false }
    }
}
