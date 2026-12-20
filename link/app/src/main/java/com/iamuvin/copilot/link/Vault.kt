package com.iamuvin.copilot.link

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.Log
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/**
 * The Pixel's secrets (pairing secret, Gemini key, maps key, bot token) in private prefs, each wrapped with an Android Keystore
 * AES-256-GCM key: StrongBox when the Pixel has it, else the TEE. Prefs hold only "w_<name>" = base64(iv ‖ blob).
 * Never logs a value. Keystore can't run on the JVM, so this file has no unit tests; Wire holds the pure parts.
 */
object Vault {
    private const val ALIAS = "link-vault"

    fun has(c: Context, name: String) = LinkService.prefs(c).run { contains("w_$name") || contains(name) }

    /** The plain value, or null if unset or unreadable. A plain value from before the vault is wrapped, then deleted. */
    @Synchronized fun get(c: Context, name: String): ByteArray? {
        return try {
            val p = LinkService.prefs(c)
            p.getString(name, null)?.let { plain ->
                try { put(c, name, plain.toByteArray()) } catch (e: Exception) { // still plain: tried again next time
                    Log.w(LinkService.TAG, "vault: $name not wrapped (${e.javaClass.simpleName})")
                }
                return plain.toByteArray()
            }
            val w = p.getString("w_$name", null) ?: return null
            val b = Base64.getDecoder().decode(w) // a corrupt pref reads as absent
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }
                .doFinal(b, 12, b.size - 12)
        } catch (e: Exception) { // a wrong-typed pref, bad base64, GeneralSecurityException, or a Keystore ProviderException: never crash the caller
            Log.w(LinkService.TAG, "vault: $name unreadable (${e.javaClass.simpleName})") // the name only
            null
        }
    }

    /** Wraps and stores, and removes any plain copy. Blocking (StrongBox is slow on first use). */
    @Synchronized fun put(c: Context, name: String, value: ByteArray) {
        val gcm = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) } // Keystore picks the IV
        val blob = Base64.getEncoder().encodeToString(gcm.iv + gcm.doFinal(value))
        LinkService.prefs(c).edit().putString("w_$name", blob).remove(name).apply()
    }

    /** Wraps the plain secrets an earlier version stored, and drops the v2 pairing code. */
    fun migrate(c: Context) {
        get(c, LinkService.K_GEMINI)
        get(c, LinkService.K_BOT)
        LinkService.prefs(c).edit().remove("code").apply()
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        fun make(strongBox: Boolean) = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setIsStrongBoxBacked(strongBox)
                .build())
        }.generateKey()
        val k = try { make(true) } catch (e: StrongBoxUnavailableException) {
            Log.w(LinkService.TAG, "vault: StrongBox unavailable, using TEE")
            make(false)
        }
        // Once, on generation: the level only (2 StrongBox, 1 TEE, 0 software), never the key.
        runCatching { SecretKeyFactory.getInstance(k.algorithm, "AndroidKeyStore").getKeySpec(k, KeyInfo::class.java) as KeyInfo }
            .onSuccess { Log.i(LinkService.TAG, "vault: key security level ${it.securityLevel}") }
        return k
    }
}
