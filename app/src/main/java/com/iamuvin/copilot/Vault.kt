package com.iamuvin.copilot

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The car's secrets (bot token, API keys, link secret), wrapped with an Android Keystore AES-256-GCM key (TEE).
 * Prefs "<name>_w" holds base64(12-byte IV + ciphertext + tag); the name is the AAD, so values can't be swapped.
 * A plain "<name>" (older version, QA script) is wrapped on sight and deleted. Keystore trouble reads as absent:
 * never a crash, and the log carries only the name and the exception class.
 */
object Vault {
    val NAMES = listOf("tg_token", "google_key", "tomtom_key", "link_secret")
    private const val ALIAS = "aqua_vault"
    private const val GCM = "AES/GCM/NoPadding"
    private const val IV = 12
    // Telegram reads the token several times per poll: one Keystore round trip per value per process, not per read.
    // Read without the lock, so the UI tick never waits behind a background Keystore call.
    private val cache = java.util.concurrent.ConcurrentHashMap<String, String>()
    // Names whose blob failed to decrypt, with when: read as absent for 10 min, then tried again (a TEE hiccup heals).
    private val failed = HashMap<String, Long>()

    private fun wrapped(name: String) = name + "_w"

    /** Is a value stored? Prefs only, no decrypt: cheap enough for per-tick checks. */
    fun has(c: Context, name: String) = MainActivity.prefs(c).let { it.contains(name) || it.contains(wrapped(name)) }

    /**
     * A cached value comes back at once from any thread. On the main thread a miss reads as absent and never
     * touches the Keystore: migrate at start and the background readers (Telegram poll, PixelLink, Roads) fill the cache.
     */
    fun get(c: Context, name: String): String? = cache[name] ?: if (Looper.myLooper() == Looper.getMainLooper()) null else load(c, name)

    @Synchronized private fun load(c: Context, name: String): String? {
        cache[name]?.let { return it }
        val p = MainActivity.prefs(c)
        p.getString(name, null)?.let { plain -> put(c, name, plain); cache[name] = plain; return plain } // kept plain if wrapping failed
        failed[name]?.let { if (SystemClock.elapsedRealtime() - it < 600_000) return null }
        val blob = p.getString(wrapped(name), null) ?: return null
        return try {
            open(ks().getKey(ALIAS, null) as SecretKey, name, blob).also { cache[name] = it }
        } catch (e: Exception) {
            Log.w(MainActivity.TAG, "vault: $name unreadable: ${e.javaClass.simpleName}")
            failed[name] = SystemClock.elapsedRealtime()
            null
        }
    }

    /** Wraps and stores [value], deleting any plain copy. False (nothing written) if the Keystore failed. */
    @Synchronized fun put(c: Context, name: String, value: String): Boolean = try {
        // Never replaces the key: on Android 11 every Keystore error, a passing TEE or daemon hiccup included,
        // looks like a dead key. A failure costs this one write; a key that is really dead needs System › Hard reset.
        val blob = seal(key(c), name, value)
        MainActivity.prefs(c).edit().putString(wrapped(name), blob).remove(name).apply()
        cache[name] = value
        failed -= name
        true
    } catch (e: Exception) {
        Log.w(MainActivity.TAG, "vault: $name not stored: ${e.javaClass.simpleName}")
        false
    }

    @Synchronized fun remove(c: Context, name: String) {
        cache.remove(name)
        failed -= name
        MainActivity.prefs(c).edit().remove(name).remove(wrapped(name)).apply()
    }

    /** At start, off the main thread: wraps any plain value left in prefs and warms the cache, so later reads skip the Keystore. */
    fun migrate(c: Context) = NAMES.forEach { if (has(c, it)) get(c, it) }

    private fun ks() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    /**
     * The wrapping key, made on first use only. getKey also returns null when a binder call fails, and generating
     * under the same alias deletes the old key, so a missing key with any wrapped value stored is an error, not a first use.
     */
    private fun key(c: Context): SecretKey = ks().getKey(ALIAS, null) as? SecretKey ?: run {
        val p = MainActivity.prefs(c)
        check(NAMES.none { p.contains(wrapped(it)) }) { "key missing" }
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    }.run {
        init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        generateKey()
    }

    /** base64(IV + ciphertext + tag). The provider picks a fresh random 12-byte IV (Keystore refuses a caller's IV). */
    fun seal(key: SecretKey, name: String, value: String): String {
        val c = Cipher.getInstance(GCM)
        c.init(Cipher.ENCRYPT_MODE, key)
        c.updateAAD(name.toByteArray())
        val iv = c.iv
        check(iv.size == IV) { "iv ${iv.size}" }
        return Base64.getEncoder().encodeToString(iv + c.doFinal(value.toByteArray()))
    }

    fun open(key: SecretKey, name: String, blob: String): String {
        val b = Base64.getDecoder().decode(blob)
        require(b.size > IV + 16) { "short" }
        val c = Cipher.getInstance(GCM)
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, b, 0, IV))
        c.updateAAD(name.toByteArray())
        return String(c.doFinal(b, IV, b.size - IV))
    }
}
