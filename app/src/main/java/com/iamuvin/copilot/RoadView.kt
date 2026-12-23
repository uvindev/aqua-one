package com.iamuvin.copilot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import org.json.JSONObject
import java.util.Locale

/**
 * Road View's drawing (brief § 5, docs/design/roadview-sprites/README.md) at the README's 1156×684: a canvas of another
 * size gets it centred at 1:1, never scaled (the main area is 1154×684 on the player, so a pixel goes each side).
 * Layers: road-bg.webp, the lane dashes scrolling with the distance driven, the green band to the lead, the sprites far
 * to near, the ego, then the overlay (the gap to the lead). Sprites load lazily, decoded at about their drawn size (a
 * power-of-2 sample), in an LRU of 40. One thread at a time.
 */
class RoadPainter(private val ctx: Context) {
    private class Spec(val w: Int, val h: Int, val ax: Float, val ay: Float)
    private val specs = HashMap<String, Spec>()
    private val cache = LruCache<String, Bitmap>(40)
    private val bg: Bitmap?
    private val sprite = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFC2C7CF.toInt() }
    private val band = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xD920CF61.toInt() } // #20CF61 at 85%
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt(); textSize = 26f; textAlign = Paint.Align.CENTER
        typeface = ctx.resources.getFont(R.font.exo2_600); fontFeatureSettings = "tnum"
        setShadowLayer(4f, 0f, 1f, 0xCC000000.toInt())
    }
    private val path = Path()
    private val pt = FloatArray(2)
    private val dst = RectF()

    init {
        val m = ctx.assets.open("roadview/manifest.json").use { JSONObject(it.readBytes().toString(Charsets.UTF_8)) }.getJSONObject("sprites")
        for (k in m.keys()) m.getJSONObject(k).let { specs[k.removeSuffix(".webp")] = Spec(it.getInt("w"), it.getInt("h"), it.getDouble("ax").toFloat(), it.getDouble("ay").toFloat()) }
        bg = ctx.assets.open("roadview/road-bg.webp").use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }) }
    }

    /** [d] far to near ([n] of them), [lead] its id or −1, [driven] metres since Road View started, [ownMs] our speed. */
    fun draw(c: Canvas, d: Array<RoadScene.Drawn>, n: Int, lead: Int, driven: Double, ownMs: Double) {
        c.save()
        c.translate(((c.width - RoadCam.W) / 2).toFloat(), ((c.height - RoadCam.H) / 2).toFloat())
        bg?.let { c.drawBitmap(it, 0f, 0f, null) } ?: c.drawColor(0xFF0B1530.toInt())
        dashes(c, driven)
        var leadZ = -1.0
        for (i in 0 until n) if (d[i].id == lead) leadZ = d[i].z
        if (leadZ > RoadCam.BUMPER) quad(c, -0.88, 0.88, RoadCam.BUMPER, leadZ, band)
        for (i in 0 until n) d[i].let { o -> zc(o).let { z -> draw(c, RoadCam.sprite(o.id, o.k, o.x, z, o.vz, ownMs), o.x, z, o.a) } }
        draw(c, EGO, 0.0, 0.0, 1f)
        if (leadZ > RoadCam.BUMPER && RoadCam.project(0.0, 0.0, leadZ, pt)) // the gap, from our bumper, just under the lead
            c.drawText(String.format(Locale.UK, "%.0f m", leadZ - RoadCam.BUMPER), pt[0], minOf(pt[1] + 34f, RoadCam.H - 8f), label)
        c.restore()
    }

    private fun zc(o: RoadScene.Drawn) = o.z + RoadCam.half(o.k) // the sprite's anchor is the vehicle's centre

    /** Lines at x = −5.25, −1.75, 1.75 and 11.25, 14.75 from Z −6 to 160: 4 m dashes, 6 m gaps, 0.15 m wide, moving with [driven]. */
    private fun dashes(c: Canvas, driven: Double) {
        path.rewind()
        val phase = driven % 10.0
        for (x in LINES) {
            var z = -6.0 - phase
            while (z < 160.0) {
                val a = maxOf(z, -6.0); val b = minOf(z + 4, 160.0)
                if (b > a) addQuad(x - 0.075, x + 0.075, a, b)
                z += 10.0
            }
        }
        c.drawPath(path, dash)
    }

    private fun quad(c: Canvas, x0: Double, x1: Double, z0: Double, z1: Double, p: Paint) { path.rewind(); addQuad(x0, x1, z0, z1); c.drawPath(path, p) }

    private fun addQuad(x0: Double, x1: Double, z0: Double, z1: Double) {
        if (!RoadCam.project(x0, 0.0, z0, pt)) return
        path.moveTo(pt[0], pt[1])
        RoadCam.project(x1, 0.0, z0, pt); path.lineTo(pt[0], pt[1])
        RoadCam.project(x1, 0.0, z1, pt); path.lineTo(pt[0], pt[1])
        RoadCam.project(x0, 0.0, z1, pt); path.lineTo(pt[0], pt[1])
        path.close()
    }

    private fun draw(c: Canvas, name: String, x: Double, z: Double, a: Float) {
        val s = specs[name] ?: return
        if (a <= 0f || !RoadCam.project(x, 0.0, z, pt)) return
        val k = RoadCam.scale(z).toFloat()
        val sample = Integer.highestOneBit(maxOf(1, (1f / k).toInt())) // decoded at about the drawn size, never under it
        val b = bitmap(name, sample) ?: return
        dst.set(pt[0] - s.ax * k, pt[1] - s.ay * k, pt[0] + (s.w - s.ax) * k, pt[1] + (s.h - s.ay) * k)
        if (dst.right < 0 || dst.left > RoadCam.W || dst.bottom < 0 || dst.top > RoadCam.H) return
        sprite.alpha = (a * 255).toInt()
        c.drawBitmap(b, null, dst, sprite)
    }

    private fun bitmap(name: String, sample: Int): Bitmap? {
        val key = "$name@$sample"
        cache.get(key)?.let { return it }
        // ponytail: decoded on the render thread the first time a sprite and size show (a few ms); the self-test warms the common ones.
        val b = try { ctx.assets.open("roadview/$name.webp").use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } }
            catch (e: Exception) { null } ?: return null
        cache.put(key, b)
        return b
    }

    companion object {
        private val LINES = doubleArrayOf(-5.25, -1.75, 1.75, 11.25, 14.75)
        const val EGO = "ego_rear_y0_p31"
        private const val WARM = 30

        /**
         * Road View's own self-test (it draws nothing until this passes on the device): 120 frames of a busy synthetic
         * scene drawn offscreen through lockHardwareCanvas on an ImageReader's surface (the SurfaceView's path), each
         * timed lock to post; p95 under 8 ms passes. Where the hardware path can't be made offscreen, a software Bitmap
         * stands in (slower, so a pass there is a pass), and the line says so. Worker thread.
         */
        fun selfTest(c: Context): Pair<Boolean, String> {
            val p = RoadPainter(c)
            val scene = RoadScene()
            val kinds = arrayOf("car", "car", "car", "bus", "truck", "moto", "bike", "person", "car", "car", "truck", "car")
            scene.feed(Pass(1, 0, kinds.mapIndexed { i, k -> LiveObj(i, k, -5.0 + (i % 5) * 3.5, 4.0 + i * 6, 0.0, if (i % 2 == 0) -3.0 else -25.0) }), 0)
            val n = IntArray(1)
            val ms = DoubleArray(120)
            fun frames(draw: (Int) -> Unit) {
                for (i in 0 until WARM + ms.size) {
                    val t0 = System.nanoTime()
                    draw(i)
                    if (i >= WARM) ms[i - WARM] = (System.nanoTime() - t0) / 1e6 // the first ones decode the sprites (the cache is warm on the road)
                }
            }
            fun one(cv: Canvas, i: Int) { scene.step(i * 16_666_667L, 1.0 / 60, 200L + i * 16, n); p.draw(cv, scene.drawn, n[0], scene.lead, i * 0.23, 13.9) }
            var how = "hardware canvas"
            try {
                val r = if (Build.VERSION.SDK_INT >= 29) ImageReader.newInstance(RoadCam.W, RoadCam.H, PixelFormat.RGBA_8888, 3, HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)
                    else ImageReader.newInstance(RoadCam.W, RoadCam.H, PixelFormat.RGBA_8888, 3)
                try {
                    frames { i -> val cv = r.surface.lockHardwareCanvas(); try { one(cv, i) } finally { r.surface.unlockCanvasAndPost(cv) }; r.acquireLatestImage()?.close() }
                } finally { r.close() }
            } catch (e: Exception) {
                how = "software canvas, the hardware one failed offscreen (${e.javaClass.simpleName})"
                val b = Bitmap.createBitmap(RoadCam.W, RoadCam.H, Bitmap.Config.ARGB_8888)
                val cv = Canvas(b)
                frames { i -> one(cv, i) }
                b.recycle()
            }
            val ok = JankGuard.selfTestOk(ms)
            return ok to String.format(Locale.UK, "Road View self-test: p95 %.1f ms, p50 %.1f ms over %d offscreen frames, %s (pass under %.0f ms)",
                Window.pct(ms, 0.95), Window.pct(ms, 0.5), ms.size, how, JankGuard.P95_MS)
        }
    }
}

/**
 * The Road View surface: its own render thread (a HandlerThread at display priority) paced by that thread's
 * Choreographer, drawing through lockHardwareCanvas. Each frame steps [PixelLink.scene] to the draw time on the
 * Pixel's clock. It stops asking for frames when the scene is still and the car is parked; [wake] (a new pass, a speed
 * change, the surface coming) starts it again. Frames of one run feed the jank guard ([onJank] with the minute's %).
 */
@android.annotation.SuppressLint("ViewConstructor") // made in code only, never inflated
class RoadView(c: Context, private val link: PixelLink, private val speedMs: () -> Double, private val onJank: (Double) -> Unit) : SurfaceView(c), SurfaceHolder.Callback {
    private val thread = HandlerThread("road-view", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val h = Handler(thread.looper)
    private var choreo: Choreographer? = null // render thread
    private var painter: RoadPainter? = null // render thread
    @Volatile private var ok = false
    private var running = false
    private var prevNs = 0L
    private var driven = 0.0
    private val n = IntArray(1)
    /** Frames over 25 ms (1.5 vsyncs at 60 Hz) [UNVERIFIED: the player's display rate]. */
    val guard = JankGuard(25.0)
    /** Age at draw (ms): Pixel time at the frame − the newest pass's capture time. */
    val ages = Window()
    /** The last frame drawn (elapsedRealtime), 0 = none. */
    @Volatile var drewAt = 0L
        private set

    init {
        holder.addCallback(this)
        h.post { choreo = Choreographer.getInstance() } // the render thread's own
    }

    fun wake() { h.post(kick) }

    private val kick = Runnable {
        if (ok && !running) { running = true; prevNs = 0L; choreo?.postFrameCallback(frame) } // a fresh run: no frame gap counted across the idle
    }

    private val frame = Choreographer.FrameCallback { ns -> doFrame(ns) }

    private fun doFrame(ns: Long) {
        if (!ok) { running = false; return }
        val now = SystemClock.elapsedRealtime()
        val dt = if (prevNs == 0L) 1.0 / 60 else (ns - prevNs) / 1e9
        if (prevNs != 0L && guard.frame(dt * 1000)) onJank(guard.pct)
        prevNs = ns
        val own = speedMs()
        driven += own * minOf(dt, 0.1)
        val p = painter ?: try { RoadPainter(context).also { painter = it } } catch (e: Exception) { Log.w(MainActivity.TAG, "road view: $e"); running = false; return }
        val scene = link.scene
        val pixelNs = link.pixelNowNs()
        val busy = scene.step(pixelNs, minOf(dt, 0.1), now, n)
        val cv = try { holder.lockHardwareCanvas() } catch (e: Exception) { null } // the surface went meanwhile
        if (cv != null) try { p.draw(cv, scene.drawn, n[0], scene.lead, driven, own) } finally { try { holder.unlockCanvasAndPost(cv) } catch (e: Exception) { } }
        drewAt = now
        scene.lastT.takeIf { it > 0 }?.let { ages.add(now, (pixelNs - it) / 1e6) }
        if (busy || own > 0.3) choreo?.postFrameCallback(frame) else running = false
    }

    override fun surfaceCreated(h: SurfaceHolder) { ok = true; wake() }
    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) { Log.i(MainActivity.TAG, "road view: surface ${w}x$ht (drawn 1:1 at ${RoadCam.W}x${RoadCam.H}, centred)"); wake() }
    // A frame in progress holds the surface's lock, so the surface goes only after it; no later frame touches it.
    override fun surfaceDestroyed(h: SurfaceHolder) { ok = false }

    /** The cockpit is going: the render thread ends after what it has queued. */
    fun release() { ok = false; thread.quitSafely() }
}
