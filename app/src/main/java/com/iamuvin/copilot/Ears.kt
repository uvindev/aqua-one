package com.iamuvin.copilot

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService

/**
 * Offline speech: Vosk with the small en-US model (assets/model-en-us, unpacked once to filesDir), in grammar mode.
 * Google's offline recognizer exists on the player but is disabled below Android 12 (HARDWARE.md › Speech).
 * Each listen builds a grammar from the phrases the cockpit can act on, plus "[unk]" for anything else.
 */
object Ears {
    /** "not loaded", "loading", "ready" or "failed: …", for System › Diagnostics. */
    @Volatile var state = "not loaded"
    @Volatile private var model: Model? = null
    private var service: SpeechService? = null
    private var rec: Recognizer? = null
    val ready get() = model != null

    /**
     * Unpacks (first run only) and loads the model on a background-priority thread, so it never competes with the
     * cockpit at key-on. Safe to call more than once. [then] runs on that thread.
     */
    fun load(c: Context, then: () -> Unit = {}) {
        if (model != null || state == "loading") return
        state = "loading"
        val app = c.applicationContext
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            try {
                LibVosk.setLogLevel(LogLevel.WARNINGS)
                model = Model(StorageService.sync(app, "model-en-us", "model"))
                state = "ready"
                then()
            } catch (e: Throwable) { // IOException, or the native library failing to load
                state = "failed: ${e.message?.take(80)}"
                Log.w(MainActivity.TAG, "voice model: $e")
            }
        }.start()
    }

    /**
     * Listens once for up to [timeoutMs]. [onText] gets the recognised phrase, "" when only words outside the
     * grammar were heard ("[unk]"), or null for silence, a timeout or an error. Callbacks arrive on the main thread.
     */
    fun listen(phrases: Collection<String>, timeoutMs: Int, onText: (String?) -> Unit): Boolean {
        val m = model ?: return false
        stop()
        val grammar = JSONArray(phrases.map { it.lowercase() }.distinct() + "[unk]").toString()
        return try {
            val r = Recognizer(m, 16000f, grammar).also { rec = it }
            var done = false
            fun finish(json: String?) {
                if (done) return
                done = true
                stop() // also frees the recognizer
                val raw = json?.let { runCatching { JSONObject(it).optString("text") }.getOrNull() }.orEmpty().trim()
                onText(if (raw.isEmpty()) null else raw.replace("[unk]", "").trim())
            }
            service = SpeechService(r, 16000f).also {
                it.startListening(object : RecognitionListener {
                    override fun onPartialResult(hypothesis: String?) {}
                    override fun onResult(hypothesis: String?) { finish(hypothesis) } // end of the first utterance
                    override fun onFinalResult(hypothesis: String?) { finish(hypothesis) }
                    override fun onError(e: Exception?) { Log.w(MainActivity.TAG, "listen: $e"); finish(null) }
                    override fun onTimeout() { finish(null) }
                }, timeoutMs)
            }
            true
        } catch (e: Exception) {
            Log.w(MainActivity.TAG, "listen failed: $e")
            stop() // frees a recognizer whose SpeechService couldn't open the microphone
            false
        }
    }

    /** cancel(), not stop(): stop() still posts a final result, which would run a command after a cancelled listen. */
    fun stop() {
        service?.let { it.cancel(); it.shutdown() }
        service = null
        rec?.close() // the audio thread has ended: safe to free the native recognizer
        rec = null
    }

    private interface Vocab : com.sun.jna.Library { fun vosk_model_find_word(model: com.sun.jna.Pointer, word: String): Int }
    private val vocab by lazy { runCatching { com.sun.jna.Native.load("vosk", Vocab::class.java) }.getOrNull() }

    /** Words of [phrase] the model's vocabulary lacks: a saved place the voice could never hear. Empty if unknown. */
    fun unknownWords(phrase: String): List<String> {
        val m = model ?: return emptyList()
        val v = vocab ?: return emptyList()
        return phrase.lowercase().split(' ').filter { it.isNotBlank() && runCatching { v.vosk_model_find_word(m.pointer, it) < 0 }.getOrDefault(false) }
    }
}
