package com.iamuvin.copilot.link

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.util.concurrent.Executor

/**
 * One live camera view connection on 7016 (docs/LINK.md › Live camera view), after its handshake: the back camera's
 * CameraX Preview (Ai.live) into a MediaCodec H.264 encoder, each output buffer sealed as a frame to the car. The
 * encoder's thread is the only writer, so it owns the send counter; the caller's thread reads the car's keyframe
 * requests. A main-thread tick closes it within 1 s of the gate failing (driving, moving, hot, unlinked, switched off).
 * Frames live in memory only: never written to disk or logged.
 */
class Video(private val svc: LinkService, private val s: Socket, private val inp: InputStream, private val key: ByteArray) {
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("link-video-enc").apply { start() }
    private val h = Handler(thread.looper)
    private val onH = Executor { h.post(it) }
    @Volatile private var closed = false

    // ---- the encoder's thread ----
    private var codec: MediaCodec? = null // the newest; a rebind in Ai (Vision on or off) brings a new request and encoder
    private var sent = 0L
    private var keyed = false // a keyframe has gone since the last start or drop: access units may follow
    private var config: ByteArray? = null // the newest encoder's SPS/PPS, sent again before a requested keyframe

    /** For Ai.live: CameraX calls it on the main thread; the encoder is made on its own. */
    val provider = Preview.SurfaceProvider { req -> h.post { start(req) } }

    /** Reads the car's frames until the socket closes; a keyframe request (0x03): the codec config again, then a sync frame. */
    fun run() {
        main.post { if (!closed) { svc.ai.live(provider, ::close); tick.run() } }
        var got = 0L
        while (!closed) {
            val f = Wire.readFrame(inp, key, Wire.FROM_CAR, ++got) ?: throw IOException("bad seal")
            // Guarded (review 2026-12-22): the socket may close before this runs, and an uncaught IOException here
            // would kill the whole Link process (crash detection with it). Nothing goes out once closed.
            if (f.type == Wire.KEY_REQUEST) h.post {
                if (closed) return@post
                try { config?.let { send(Wire.CONFIG, 0, it) }; sync() } catch (e: IOException) { close() }
            }
        }
    }

    /** Any thread, once: the socket closes (a blocked write ends), Preview goes (its surface's result then frees the encoder). */
    fun close() {
        if (closed) return
        closed = true
        try { s.close() } catch (e: IOException) { }
        main.post { main.removeCallbacks(tick); svc.ai.unlive(provider) }
        h.post { if (codec == null) thread.quitSafely() } // with an encoder, its surface's result callback quits instead
    }

    private val tick = object : Runnable {
        override fun run() {
            if (closed) return
            val why = svc.liveWhy()
            if (why != null) { Log.i(LinkService.TAG, "video: closed ($why)"); close(); return }
            main.postDelayed(this, 1000)
        }
    }

    /**
     * The surface CameraX asks for, at the size it picked (asked for 1280x720): an encoder for exactly that size at 30
     * fps, read from MediaCodecList, else none and the connection closes. Logged: the encoder, the size, the rate mode.
     */
    private fun start(req: SurfaceRequest) {
        if (closed) { req.willNotProvideSurface(); return }
        val w = req.resolution.width
        val ht = req.resolution.height
        req.setTransformationInfoListener(onH) { Log.i(LinkService.TAG, "video: rotation ${it.rotationDegrees}") } // [UNVERIFIED on the 8a]
        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, ht).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 2_500_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        }
        val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(f) // size and rate checked here
        if (name == null) {
            Log.i(LinkService.TAG, "video: no H.264 encoder for ${w}x$ht at 30 fps")
            req.willNotProvideSurface(); close(); return
        }
        val c = try { MediaCodec.createByCodecName(name) } catch (e: Exception) {
            Log.w(LinkService.TAG, "video: encoder $name refused (${e.javaClass.simpleName})"); req.willNotProvideSurface(); close(); return
        }
        val cbr = c.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).encoderCapabilities
            ?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR) == true
        if (cbr) f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
        val surface = try {
            c.setCallback(drain, h)
            c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.createInputSurface().also { c.start() }
        } catch (e: Exception) {
            Log.w(LinkService.TAG, "video: encoder $name refused (${e.javaClass.simpleName})"); c.release(); req.willNotProvideSurface(); close(); return
        }
        codec = c
        keyed = false
        config = null
        sync() // a new connection starts on a keyframe
        Log.i(LinkService.TAG, "video: encoder $name ${w}x$ht 30 fps, ${if (cbr) "CBR" else "default rate mode"}")
        req.provideSurface(surface, onH) { // the camera has let go of the surface: only now the encoder can go
            try { c.stop() } catch (e: IllegalStateException) { }
            c.release()
            surface.release()
            if (codec === c) codec = null
            if (closed && codec == null) thread.quitSafely()
        }
    }

    /** One sealed frame to the car. Over 512 KB: not sent, false (the car would close). Throws when the socket is gone. Encoder thread. */
    private fun send(type: Int, ptsUs: Long, data: ByteArray): Boolean {
        val frame = Wire.sealFrame(key, Wire.TO_CAR, sent + 1, type, ptsUs, data) ?: return false
        sent++
        s.getOutputStream().apply { write(frame); flush() }
        return true
    }

    /** PARAMETER_KEY_REQUEST_SYNC_FRAME on the running encoder. Encoder thread. */
    private fun sync() {
        try { codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) } catch (e: IllegalStateException) { }
    }

    /** Codec config (0x01) as it comes, then access units (0x02) from the first keyframe on. Encoder thread. */
    private val drain = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, i: Int) {} // a surface input: no input buffers
        override fun onOutputFormatChanged(c: MediaCodec, f: MediaFormat) {}
        override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
            Log.w(LinkService.TAG, "video: encoder error ${e.errorCode}"); close()
        }

        override fun onOutputBufferAvailable(c: MediaCodec, i: Int, info: MediaCodec.BufferInfo) {
            try {
                if (c !== codec) return // an older encoder still draining after a rebind: never two streams on one socket
                // Driving: not one more frame (the tick also checks heat, the link and the switch, once a second).
                if (LinkService.snap?.optString("s") == "driving" || LinkService.kmhNow() >= 1f) { close(); return }
                val b = c.getOutputBuffer(i)
                val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                if (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) keyed = true
                if (closed || b == null || info.size == 0 || !(config || keyed)) return
                val data = ByteArray(info.size)
                b.position(info.offset)
                b.get(data)
                if (config) this@Video.config = data
                // Over 512 KB: the car would close on it; drop it and wait for the next keyframe.
                if (!send(if (config) Wire.CONFIG else Wire.UNIT, info.presentationTimeUs, data)) { keyed = false; sync() }
            } catch (e: IOException) {
                close()
            } finally {
                try { c.releaseOutputBuffer(i, false) } catch (e: IllegalStateException) { }
            }
        }
    }
}
