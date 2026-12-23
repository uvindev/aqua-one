package com.iamuvin.copilot

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Surface
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom

/**
 * The live camera view client (docs/LINK.md › Live camera view, port 7016), parked only: the 7014 handshake with the
 * video roles and the "aqua-video-v1" key, then sealed binary frames decoded by MediaCodec onto [surface]. Every frame
 * is fed to the decoder (a skipped access unit would smear the picture until the next keyframe); of the decoded ones
 * only the newest is rendered. A decode error or a full decoder resets it and asks for a keyframe (0x03). [stop] closes
 * the socket and returns at once; its callback runs on the reader thread once the decoder is released, so the caller
 * removes the SurfaceView only then (the codec is done with [surface] before it is destroyed, and the main thread never
 * waits: Uvin, 2026-12-23). [stopAndWait] is for a surfaceDestroyed the system starts. Ended on its own (refused, dropped, no decoder), [onEnd] gets the reason
 * on the reader thread. Nothing is stored or logged but the decoder and the reason.
 */
class LiveCam(private val ctx: Context, private val link: PixelLink, private val surface: Surface, private val onEnd: (String) -> Unit) {
    @Volatile private var sock: Socket? = null
    @Volatile private var stopped = false
    private var thread: Thread? = null
    private var released = false // guarded by this: the reader thread has let go of the decoder (or never ran)
    private var after: (() -> Unit)? = null // guarded by this

    fun start() { thread = Thread(::run, "live-cam").also { it.start() } }

    /** Closes the socket; [then] runs once the decoder is released (on the reader thread, or here if it already is). Never waits. */
    fun stop(then: () -> Unit) {
        stopped = true
        try { sock?.close() } catch (e: Exception) { }
        val now = synchronized(this) { if (released || thread == null) true else { after = then; false } }
        if (now) then()
    }

    /** The system is destroying the surface itself (the cockpit stopping): the contract needs the codec gone first, so this waits (500 ms at most). */
    fun stopAndWait() {
        stopped = true
        try { sock?.close() } catch (e: Exception) { }
        try { thread?.join(500) } catch (e: InterruptedException) { }
    }

    private fun run() {
        var codec: MediaCodec? = null
        var why = "closed"
        try {
            val secret = PixelLink.secret(ctx) ?: run { why = "not paired"; return }
            val host = link.peer ?: run { why = "no link"; return }
            Socket().use { s ->
                sock = s
                if (stopped) return
                link.net?.bindSocket(s)
                s.connect(InetSocketAddress(host, PORT), 3000)
                s.soTimeout = 5_000 // 30 fps from the Pixel: 5 s of nothing is a dead socket
                val inp = s.getInputStream().buffered()
                val out = s.getOutputStream()
                fun plain(j: JSONObject) { out.write((j.toString() + "\n").toByteArray()); out.flush() }
                val nCar = ByteArray(16).also(SecureRandom()::nextBytes)
                plain(JSONObject().put("t", "hello").put("v", 3).put("n", PixelLink.hex(nCar)))
                val chal = PixelLink.parse(PixelLink.readLine(inp) ?: return) ?: JSONObject()
                val nPixel = chal.optString("n").takeIf { Regex("^[0-9a-f]{32}$").matches(it) }?.let(PixelLink::unhex)
                if (chal.optString("t") != "chal" || nPixel == null || !PixelLink.same(chal.optString("mac"), PixelLink.proof(secret, "video-pixel", nCar, nPixel))) {
                    why = "the Pixel's proof failed"; return
                }
                plain(JSONObject().put("t", "auth").put("mac", PixelLink.proof(secret, "video-player", nCar, nPixel)))
                if ((PixelLink.parse(PixelLink.readLine(inp) ?: return) ?: JSONObject()).optString("t") != "ok") { why = "refused"; return }
                val key = PixelLink.sessionKey(secret, nCar, nPixel, VideoWire.LABEL)
                var sent = 0L
                var asked = 0L
                fun keyframe() { // at most one a second
                    val now = System.nanoTime() / 1_000_000
                    if (now - asked < 1000) return
                    asked = now
                    out.write(VideoWire.seal(key, PixelLink.TO_PIXEL, ++sent, VideoWire.KEY_REQUEST, 0, ByteArray(0), ByteArray(12).also(SecureRandom()::nextBytes))); out.flush()
                }
                Log.i(MainActivity.TAG, "video: connected")
                keyframe() // on every (re)connect
                var got = 0L
                val info = MediaCodec.BufferInfo()
                while (!stopped) {
                    val f = VideoWire.read(inp, key, PixelLink.FROM_PIXEL, ++got)
                    if (f.type != VideoWire.CONFIG && f.type != VideoWire.UNIT) continue
                    // No decoder yet (start, or reset after an error): a config makes one; a unit asks again for the
                    // config and a keyframe (at most once a second), so a swallowed request can't leave it black.
                    if (codec == null) {
                        if (f.type == VideoWire.CONFIG) codec = decoder() ?: run { why = "no H.264 decoder"; return }
                        else { keyframe(); continue }
                    }
                    val c = codec ?: continue
                    try {
                        val i = c.dequeueInputBuffer(50_000)
                        if (i < 0) throw IllegalStateException("decoder full")
                        c.getInputBuffer(i)!!.apply { clear(); put(f.payload) }
                        c.queueInputBuffer(i, 0, f.payload.size, f.ptsUs, if (f.type == VideoWire.CONFIG) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0)
                        var last = -1 // render only the newest decoded frame
                        while (true) {
                            val o = c.dequeueOutputBuffer(info, 0)
                            if (o >= 0) { if (last >= 0) c.releaseOutputBuffer(last, false); last = o }
                            else if (o == MediaCodec.INFO_TRY_AGAIN_LATER) break
                        }
                        if (last >= 0) c.releaseOutputBuffer(last, true)
                    } catch (e: IllegalStateException) { // CodecException is one: reset, and the Pixel resends its config and a keyframe
                        Log.i(MainActivity.TAG, "video: decode error (${e.javaClass.simpleName}), keyframe requested")
                        try { c.release() } catch (x: Exception) { }
                        codec = null
                        keyframe()
                    }
                }
            }
        } catch (e: Exception) {
            if (!stopped) why = "dropped (${e.javaClass.simpleName})"
        } finally {
            try { codec?.stop() } catch (e: Exception) { }
            try { codec?.release() } catch (e: Exception) { }
            sock = null
            Log.i(MainActivity.TAG, "video: $why")
            val then = synchronized(this) { released = true; after }
            then?.invoke()
            if (!stopped) onEnd(why)
        }
    }

    /** The first H.264 decoder in [Decoders.order] that configures on the surface; KEY_LOW_LATENCY only where it's reported. */
    private fun decoder(): MediaCodec? {
        val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder && it.supportedTypes.any { t -> t.equals(MIME, ignoreCase = true) } }.map {
            val hw = if (Build.VERSION.SDK_INT >= 29) it.isHardwareAccelerated else !it.name.startsWith("OMX.google.") && !it.name.startsWith("c2.android.")
            val low = Build.VERSION.SDK_INT >= 30 && it.getCapabilitiesForType(MIME).isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)
            Decoders.Dec(it.name, hw, low)
        }
        for (d in Decoders.order(all)) {
            val c = try { MediaCodec.createByCodecName(d.name) } catch (e: Exception) { continue }
            try {
                val fmt = MediaFormat.createVideoFormat(MIME, 1280, 720)
                if (d.lowLatency && Build.VERSION.SDK_INT >= 30) fmt.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                c.configure(fmt, surface, null, 0)
                c.start()
                Log.i(MainActivity.TAG, "video: decoder ${d.name} (${if (d.hw) "hardware" else "software"}), low latency ${if (d.lowLatency) "yes" else "no"}")
                return c
            } catch (e: Exception) {
                Log.i(MainActivity.TAG, "video: decoder ${d.name} refused (${e.javaClass.simpleName}), next")
                try { c.release() } catch (x: Exception) { }
            }
        }
        Log.i(MainActivity.TAG, "video: no H.264 decoder (${all.size} listed)")
        return null
    }

    companion object {
        const val PORT = 7016
        private const val MIME = "video/avc"
    }
}
