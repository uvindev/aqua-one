package com.iamuvin.copilot.link

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.AudioManager
import android.media.AudioRecord
import android.media.ToneGenerator
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.cameraCharacteristics
import androidx.camera.camera2.interop.cameraId
import androidx.camera.camera2.interop.toCameraSelector
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ConcurrentCamera
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.google.mediapipe.tasks.audio.audioclassifier.AudioClassifier
import com.google.mediapipe.tasks.audio.audioclassifier.AudioClassifierResult
import com.google.mediapipe.tasks.audio.core.RunningMode
import com.google.mediapipe.tasks.components.containers.AudioData
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetectorResult
import com.google.mediapipe.tasks.vision.core.RunningMode as VisionMode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Full Power (0.10, docs/LINK.md › 0.10): Guardian Eye (front camera), Siren Alert (microphone) and Pixel Vision (back
 * camera). It runs on the charger, below SEVERE heat, and only while the car is linked (a Pixel on the bedside charger
 * runs no camera). Owned by LinkService. [update] and the camera binding run on the main thread (LifecycleRegistry's
 * rule); each camera's analyzer, its models and their listeners run on that camera's own thread, the classifier on its own.
 * No frame or sound is stored or sent, except one back frame to Gemini when the car asks `look`.
 */
class Ai(private val svc: LinkService) : LifecycleOwner {
    private val reg = LifecycleRegistry(this)
    override fun getLifecycle(): Lifecycle = reg // lifecycle 2.5.1 (what CameraX resolves to here): a Java getter
    private val main = Handler(Looper.getMainLooper())
    private val gate = AlertGate()

    // ---- main thread ----
    private var car = false
    private var carSince = 0L
    private var destroyed = false
    private var provider: ProcessCameraProvider? = null
    private var asked = false // ProcessCameraProvider requested
    private var eyeUse: ImageAnalysis? = null
    @Volatile private var roadUse: ImageAnalysis? = null // look() reads it on the link thread
    private var pair: Boolean? = null // a concurrent front + back pair, read once; false after a concurrent bind failed
    private var sirenOn = false // this owns Mic.SIREN and the classifier runs
    private var viewer: Preview.SurfaceProvider? = null // the live view (7016) wants the back camera's Preview
    private var refuse: (() -> Unit)? = null // closes that connection when the Preview can't be had
    private var previewUse: Preview? = null

    private val pm = svc.getSystemService(PowerManager::class.java)
    @Volatile private var heat = pm.currentThermalStatus
    private val hot = PowerManager.OnThermalStatusChangedListener { s ->
        if (s != heat) Log.i(LinkService.TAG, "thermal $s") // the 20-min thermal log reads these
        heat = s
        update()
    }
    private var hotLine = Hot() // main thread
    private val tick = Runnable { update() } // Cameras.plan depends on the hour and the minutes driven

    /** The car linked (sensors on) or gone (car off). Main thread. */
    fun car(on: Boolean) {
        if (on && !car) {
            carSince = SystemClock.elapsedRealtime()
            eyeExec.execute { fatigue = Fatigue() } // a new drive: a new yaw baseline
            hotLine = Hot() // and a new "vision paused" line if it is still too hot
        }
        car = on
        update()
    }

    /**
     * Decides what runs, from scratch each time: link up or down, charging, heat, a switch, the Camera check, the mic
     * coming free, the foreground types changing, and once a minute. Crash detection is not here: heat never touches it.
     */
    fun update() {
        if (destroyed) return
        main.removeCallbacks(tick)
        val p = LinkService.prefs(svc)
        val fg = svc.fgType
        val on = (car || Speed.bench()) && Thermal.fullPower(plugged(svc), heat) // bench: the debug build's desk test only
        val sound = on && Thermal.cameraAndSound(heat)
        val cams = sound && (fg and ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA) != 0 && granted(Manifest.permission.CAMERA) &&
            !CameraCheckActivity.open // the check has the back camera while it's open
        val eye = cams && p.getBoolean(K_EYE, true)
        val vision = cams && Thermal.vision(heat) && p.getBoolean(K_VISION, false) && p.getBoolean(K_ROAD, false)
        // Pixel Vision Live: ours on and the linked car's vlive on this session; else the 15 Hz objs exactly as before.
        val vl = vision && p.getBoolean(K_LIVE, false) && svc.vlive()
        mountSensor(vl)
        // Read here, not only in the listener: a Pixel already SEVERE at link-up gives no change to hear.
        if (hotLine.feed(heat, (car || Speed.bench()) && plugged(svc) && p.getBoolean(K_VISION, false) && p.getBoolean(K_ROAD, false))) alert("hot")
        video = Thermal.video(heat)
        // Live view: the camera service type, not Full Power's charger (parked, by the car's choice). Heat as Thermal.video.
        val live = viewer != null && (fg and ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA) != 0 && granted(Manifest.permission.CAMERA) &&
            !CameraCheckActivity.open && video
        if (viewer != null && !live) {
            Log.i(LinkService.TAG, "video: no back camera (camera type ${(fg and ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA) != 0}, " +
                "check open ${CameraCheckActivity.open}, hot ${!video})")
            drop()
        }
        cameras(eye, vision, live, vl)
        siren(sound && (fg and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) != 0 &&
            granted(Manifest.permission.RECORD_AUDIO) && p.getBoolean(K_SIREN, true))
        val parts = listOfNotNull("Guardian Eye".takeIf { eyeUse != null }, (if (roadLive) "Pixel Vision Live" else "Pixel Vision").takeIf { roadUse != null }, "Siren Alert".takeIf { sirenOn },
            "Live view".takeIf { previewUse != null })
        state = if (!on) "" else if (parts.isEmpty()) "On, nothing running" else "On: " + parts.joinToString(", ")
        if (on) main.postDelayed(tick, 60_000)
    }

    /** The heard-or-crash mic owner took the mic from the siren: stop the recorder now, before the recogniser starts. Main thread. */
    fun preempted() {
        if (!sirenOn) return
        sirenOn = false
        rec?.let { try { it.stop() } catch (e: IllegalStateException) { } }
        sh.post(::listenStop)
    }

    /** The live view (Video) wants the back camera's Preview into [sp]; [no] closes it if the Preview can't be had. Main thread. */
    fun live(sp: Preview.SurfaceProvider, no: () -> Unit) {
        viewer = sp; refuse = no
        previewUse?.setSurfaceProvider(sp) // a newer connection while one is bound: its own surface request, no rebind
        update()
    }

    /** That connection is over: Preview goes at the next bind. Main thread. */
    fun unlive(sp: Preview.SurfaceProvider) {
        if (viewer !== sp) return // a newer connection has it now
        viewer = null; refuse = null
        update()
    }

    private fun drop() { val n = refuse; viewer = null; refuse = null; n?.invoke() }

    fun destroy() {
        car = false
        viewer = null; refuse = null // LinkService closes the connection itself
        update() // everything off, the mic released
        destroyed = true
        main.removeCallbacks(tick)
        pm.removeThermalStatusListener(hot)
        if (reg.currentState != Lifecycle.State.INITIALIZED) reg.currentState = Lifecycle.State.DESTROYED
        sh.post { listenStop(); clf?.close(); clf = null }
        sirenThread.quitSafely()
        // ponytail: the two executors are never shut down: an ML Kit listener still in flight would be rejected on a Play
        // services thread. Two idle threads per service instance; the service lives as long as the process.
        eyeExec.execute { faces?.close(); faces = null }
        roadExec.execute { det?.close(); texts?.close(); tone?.release(); det = null; texts = null; tone = null; liveDet?.close(); liveDet = null }
        mountSensor(false); mountThread?.quitSafely()
    }

    private fun granted(p: String) = svc.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    // Test mode: the rules see TestMode.KMH (above every floor) while parked; never while really moving (it ends then).
    private fun kmh() = if (LinkService.testOn()) TestMode.KMH else Speed.kmh(LinkService.kmhNow())

    /** One alert line to the car, the same k at most every 10 s. Never more than k and v leave the Pixel. Any thread. */
    private fun alert(k: String, v: Int? = null) {
        if (!gate.allow(k, SystemClock.elapsedRealtime())) return
        val t = LinkService.testOn() // the car says "Test." first
        svc.send(if (v == null) Wire.line("t" to "alert", "k" to k, "test" to t) else Wire.line("t" to "alert", "k" to k, "v" to v, "test" to t))
        Log.i(LinkService.TAG, "alert $k${if (t) " (test)" else ""}")
    }

    // ---- cameras (main thread) ----

    /**
     * Binds front and back as asked; both only on a concurrent pair, else Cameras.plan time-shares them. [live] adds a
     * Preview on the back (the live view, parked): beside the back analysis, alone, or in the pair's back group; without a
     * pair the front yields to it. A bind refused with the Preview is retried without it, and the live view is refused.
     */
    private fun cameras(eye: Boolean, vision: Boolean, live: Boolean, vl: Boolean) {
        var (front, back) = if (eye && vision) Cameras.plan(concurrent(), Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
            ((SystemClock.elapsedRealtime() - carSince) / 60_000).toInt()) else eye to vision
        if (live && front && !concurrent()) front = false // parked: Guardian Eye says nothing below its speed floor anyway
        val pr = provider
        if (pr == null) {
            if ((front || back || live) && !asked) {
                asked = true
                val f = ProcessCameraProvider.getInstance(svc)
                f.addListener({ provider = try { f.get() } catch (e: Exception) { null }; update() }, svc.mainExecutor)
            }
            return
        }
        // The Camera check's unbindAll takes our use cases away while it is open: forget those, so look() and Settings see it.
        if (eyeUse?.let(pr::isBound) == false) eyeUse = null
        if (roadUse?.let(pr::isBound) == false) roadUse = null
        if (previewUse?.let(pr::isBound) == false) previewUse = null
        if (front == (eyeUse != null) && back == (roadUse != null) && live == (previewUse != null) && (!back || vl == roadLive)) return
        // unbindAll, never unbind(UseCase): CameraX 1.7.0 throws UnsupportedOperationException on that in concurrent mode
        // and keeps the concurrent mode until unbindAll (a crash at every drive's end; the pair never back after a single bind).
        pr.unbindAll()
        eyeUse = null; roadUse = null; previewUse = null; roadLive = false
        if (!front && !back && !live) { if (reg.currentState != Lifecycle.State.INITIALIZED) reg.currentState = Lifecycle.State.CREATED; return }
        reg.currentState = Lifecycle.State.RESUMED
        val e = if (front) analysis(Size(640, 480), CameraCharacteristics.LENS_FACING_FRONT, 5, eyeExec, false, ::eye) else null
        // 720p: a sign 50 m off needs the pixels. 15 fps for objs at 15 Hz; upright RGBA for the object model. With the live
        // view 30: the AE range is one for the whole capture session, so 15 would hold the video to 15 fps (Pace still paces the model).
        // Vision Live: the main back camera picked by field of view, its own capture settings and analyzer.
        val (backSel, mainChars) = if (back && vl) mainBack(pr) else CameraSelector.DEFAULT_BACK_CAMERA to null
        val r = if (!back) null else if (vl) liveAnalysis(mainChars)
            else analysis(Size(1280, 720), CameraCharacteristics.LENS_FACING_BACK, if (live) 30 else 15, roadExec, true, ::road)
        if (r != null) { if (vl) liveStart(mainChars) else lens(pr) } // before the bind: its first frame reads them
        val pv = if (live) Preview.Builder().setResolutionSelector(ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY) // CameraX defaults to 4:3 (review)
            .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
            .build().also { p -> viewer?.let(p::setSurfaceProvider) } else null
        val backUses = listOfNotNull(r, pv)
        try {
            if (e != null && backUses.isNotEmpty()) pr.bindToLifecycle(listOf(
                ConcurrentCamera.SingleCameraConfig(CameraSelector.DEFAULT_FRONT_CAMERA, UseCaseGroup.Builder().addUseCase(e).build(), this),
                ConcurrentCamera.SingleCameraConfig(backSel, UseCaseGroup.Builder().apply { backUses.forEach(::addUseCase) }.build(), this)))
            else if (e != null) pr.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, e)
            else pr.bindToLifecycle(this, backSel, *backUses.toTypedArray())
            eyeUse = e; roadUse = r; previewUse = pv; roadLive = r != null && vl
            sized.clear()
            Log.i(LinkService.TAG, "full power cameras: front=$front back=$back live=$live vision live=${r != null && vl}")
        } catch (x: Exception) {
            Log.w(LinkService.TAG, "full power cameras refused: ${x.javaClass.simpleName} (front=$front back=$back live=$live vision live=$vl)")
            pr.unbindAll() // as above: unbind(UseCase) throws in concurrent mode
            // The Preview didn't fit this binding: the same set without it, and the live view refused. Never a reason to
            // give up the pair, which held before the Preview came.
            if (pv != null) { drop(); cameras(eye, vision, false, vl) }
            else if (e != null && r != null) { pair = false; cameras(eye, vision, false, vl) } // the pair didn't hold: time-share instead
        }
    }

    /** Which camera has logged its first frame's real size and rotation since the last bind (HARDWARE.md › Cameras). */
    private val sized = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun firstFrame(cam: String, p: ImageProxy) {
        if (sized.add(cam)) Log.i(LinkService.TAG, "$cam frame ${p.width}x${p.height} rot ${p.imageInfo.rotationDegrees}")
    }

    /**
     * [minFps]: the capture rate is held to the camera's lowest AE target range whose top is at least this (back 10 for
     * signs, front 5), not the default 30: the analyzers read 5 fps, so the rest is heat. [UNVERIFIED on the 8a]: the
     * ranges it lists, and whether a fixed range still lets the concurrent pair bind (a refusal drops to time-sharing).
     */
    // DEPRECATION: in 1.7.0 the replacement camera2Interop on UseCase.Builder has no capture-request option (only output
    // configuration); SessionConfig.Builder has one, but the single and concurrent binds here take use cases, not a SessionConfig.
    @Suppress("DEPRECATION")
    @OptIn(markerClass = [ExperimentalCamera2Interop::class])
    private fun analysis(size: Size, facing: Int, minFps: Int, exec: ExecutorService, upright: Boolean, f: (ImageProxy) -> Unit): ImageAnalysis {
        val b = ImageAnalysis.Builder()
            .setResolutionSelector(ResolutionSelector.Builder()
                // A 16:9 request (the back camera) asks for 16:9, matching the live-view Preview; CameraX's default is 4:3.
                .apply { if (size.width * 9 == size.height * 16) setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY) }
                .setResolutionStrategy(ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST) // a slow model drops frames, never queues them
        // CameraX turns the frame upright itself (rotationDegrees then reads 0), so the boxes are in the upright frame for
        // certain: nothing depends on which frame MediaPipe reports a rotated input's boxes in.
        if (upright) b.setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).setOutputImageRotationEnabled(true)
        fps(facing, minFps)?.let { Camera2Interop.Extender(b).setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
        return b.build().also { it.setAnalyzer(exec, f) }
    }

    /** The first camera of [facing]'s lowest AE target fps range (by top, then bottom) with a top of [min] or more; null: leave the default. */
    private fun fps(facing: Int, min: Int): Range<Int>? = try {
        val cm = svc.getSystemService(CameraManager::class.java)
        cm.cameraIdList.map(cm::getCameraCharacteristics).firstOrNull { it.get(CameraCharacteristics.LENS_FACING) == facing }
            ?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.filter { it.upper >= min }?.minWithOrNull(compareBy<Range<Int>>({ it.upper }, { it.lower }))
    } catch (e: CameraAccessException) { null }.also { Log.i(LinkService.TAG, "cameras: facing $facing fps $it") }

    /**
     * The bound back camera's focal length and sensor width (CameraX's own pick for DEFAULT_BACK_CAMERA), for the distance
     * rule; the first back frame turns them into focalPx. Main thread, before each back bind.
     */
    private fun lens(pr: ProcessCameraProvider) {
        val c = try { CameraSelector.DEFAULT_BACK_CAMERA.filter(pr.availableCameraInfos).firstOrNull()?.cameraCharacteristics }
            catch (e: Exception) { null } // none: focal NaN, logged at the first frame, and no objs
        lensMm = c?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        sensorMm = c?.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width
        focal = 0.0
    }

    /** CameraManager's concurrent sets hold a front and a back camera together. Read once. [UNVERIFIED on the 8a]. */
    private fun concurrent(): Boolean = pair ?: run {
        val cm = svc.getSystemService(CameraManager::class.java)
        fun facing(id: String) = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
        try {
            cm.concurrentCameraIds.any { set ->
                set.any { facing(it) == CameraCharacteristics.LENS_FACING_FRONT } && set.any { facing(it) == CameraCharacteristics.LENS_FACING_BACK }
            }
        } catch (e: CameraAccessException) { false }.also { pair = it; Log.i(LinkService.TAG, "cameras: concurrent pair=$it") }
    }

    // ---- Guardian Eye: front camera, its own thread ----

    private val eyeExec = Executors.newSingleThreadExecutor { Thread(it, "link-eye") }
    private var faces: FaceDetector? = null
    private var fatigue = Fatigue()
    private var eyeAt = 0L

    /** About 5 fps: frames inside 200 ms are closed unread. The frame lives only until ML Kit is done with it. */
    @OptIn(markerClass = [ExperimentalGetImage::class])
    private fun eye(p: ImageProxy) {
        val t = SystemClock.elapsedRealtime()
        val img = p.image
        if (img == null || t - eyeAt < FRAME_MS) { p.close(); return }
        eyeAt = t
        firstFrame("front", p)
        val v = kmh()
        // Heat: below the fatigue rule's floor its answer is always nothing, so no face model; the reset it would do still happens.
        if (!(v >= Fatigue.MIN_KMH)) { fatigue.reset(); p.close(); return } // NaN counts as slow, as in Fatigue
        val d = faces ?: FaceDetection.getClient(FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL).build()).also { faces = it }
        d.process(InputImage.fromMediaImage(img, p.imageInfo.rotationDegrees))
            .addOnSuccessListener(eyeExec) { list ->
                val f = list.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() } // the nearest face: the driver
                when (fatigue.feed(t, v, f != null, f?.leftEyeOpenProbability, f?.rightEyeOpenProbability, f?.headEulerAngleY)) {
                    "fatigue2" -> alert("fatigue", 2)
                    "fatigue1" -> alert("fatigue", 1)
                    "distract" -> alert("distract")
                }
            }
            .addOnCompleteListener(eyeExec) { p.close() }
    }

    // ---- Pixel Vision: back camera, its own thread ----

    private val roadExec = Executors.newSingleThreadExecutor { Thread(it, "link-road") }
    private var det: ObjectDetector? = null
    private var detFailed = false // one try per service: a missing model or R8 rule would fail every frame the same way
    private var texts: TextRecognizer? = null
    private val pace = Pace()
    private val tracker = Tracker()
    private val ttc = Ttc()
    private val signs = Signs()
    private var track: Int? = null
    private var textAt = 0L
    private var tone: ToneGenerator? = null
    @Volatile private var lensMm: Float? = null // the bound back camera's (lens()), main thread writes
    @Volatile private var sensorMm: Float? = null
    @Volatile private var focal = 0.0 // focalPx of the analysis frame; 0: not read since the last bind. Road thread; lens() resets it

    /** A car's look waiting for the next back frame. */
    private class Look(val id: Any?)
    private val look = AtomicReference<Look?>(null)

    /**
     * Object detection at 15 Hz (10 Hz from MODERATE heat) at any speed: tracked, sent as objs, and the centre third's
     * biggest box feeds the collision warning at its speed. Text at 1 fps for speed signs.
     */
    private fun road(p: ImageProxy) {
        val t = SystemClock.elapsedRealtime()
        if (!pace.due(t, Thermal.visionGapMs(heat))) { p.close(); return }
        firstFrame("back", p)
        // ponytail: a fresh 1280x720 bitmap a frame (about 3.7 MB at 15 Hz); reuse one if GC shows in the 20-min heat run.
        val b = try { p.toBitmap() } catch (e: Exception) { null } finally { p.close() } ?: return // upright RGBA (analysis())
        look.getAndSet(null)?.let { l -> jpeg(b).let { if (it != null) ask(l.id, it) else svc.answer(l.id, null, "error") } }
        val w = b.width.toFloat()
        val h = b.height.toFloat()
        // Read once per frame (review): lens() resets it to 0 on a rebind, and a second read could feed d = 0.
        val f = focal.takeIf { it != 0.0 } ?: Vision.focalPx(lensMm, sensorMm, b.width, b.height).also {
            focal = it
            Log.i(LinkService.TAG, "vision: focal ${"%.0f".format(it)} px (lens $lensMm mm, sensor $sensorMm mm, frame ${b.width}x${b.height})")
        }
        val v = kmh()
        liveDet?.let { it.close(); liveDet = null } // Vision Live ended: its detector goes (road thread, as it was made)
        val seen = detect(b, t)?.let { tracker.feed(t, it, f, w) }
        if (seen != null) {
            detected.incrementAndGet()
            // No focal length read: no distances, so no objs (logged above as NaN). An empty list is sent: the road is clear.
            if (!f.isNaN() && LinkService.prefs(svc).getBoolean(K_OBJS, true)) svc.sendObjs(Vision.objsLine(t, seen))
            fcw(t, seen, w, h, v)
        }
        if (t - textAt >= TEXT_MS) { textAt = t; signs(b, t) }
    }

    /** The collision warning from the box tracker's tracks at [v] km/h. Road thread. */
    private fun fcw(t: Long, seen: List<Tracker.Track>, w: Float, h: Float, v: Float) {
        if (v >= Ttc.MIN_KMH) {
            val o = seen.filter { it.k != "light" && it.cx / w >= Ttc.CX_FROM && it.cx / w <= Ttc.CX_TO }.maxByOrNull { it.h }
            if (o == null || o.id != track) { ttc.lost(); track = o?.id } // a new box is a new approach
            if (o != null && ttc.feed(t, o.h / h, o.cx / w, v)) { alert("fcw"); beep() }
        } else { ttc.lost(); track = null } // an approach seen before the slow-down is over
    }

    /** Speed signs from [b] at 1 fps (ML Kit holds the bitmap until it is done). Road thread. */
    private fun signs(b: Bitmap, t: Long) {
        val tr = texts ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also { texts = it }
        tr.process(InputImage.fromBitmap(b, 0)).addOnSuccessListener(roadExec) { r ->
            // Each number once per frame: Signs wants two reads in 3 s, not two copies on one sign.
            r.textBlocks.flatMap { x -> x.lines.flatMap { it.elements } }.mapNotNull { it.text.toIntOrNull() }.toSet()
                .forEach { n -> signs.feed(n, t)?.let { alert("sign", it) } }
        }
    }

    /** EfficientDet-Lite0 (int8) in VIDEO mode on this thread: the frame's boxes, or null with no detector. Road thread. */
    private fun detect(b: Bitmap, t: Long): List<Box>? {
        val d = det ?: if (detFailed) return null else try {
            ObjectDetector.createFromOptions(svc, ObjectDetector.ObjectDetectorOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).build())
                .setRunningMode(VisionMode.VIDEO)
                .setScoreThreshold(0.4f)
                .setCategoryAllowlist(Vision.LABELS) // the labelmap's own spelling (checked against the model's labels.txt)
                .build()).also { det = it; Log.i(LinkService.TAG, "vision: detector $MODEL") }
        } catch (e: Exception) { detFailed = true; Log.w(LinkService.TAG, "vision: no detector (${e.javaClass.simpleName})"); return null }
        return try {
            d.detectForVideo(BitmapImageBuilder(b).build(), t).detections().mapNotNull { x ->
                val r = x.boundingBox()
                x.categories().maxByOrNull { it.score() }?.let { Box(it.categoryName(), r.left, r.top, r.right, r.bottom) }
            }
        } catch (e: Exception) { Log.w(LinkService.TAG, "vision: frame dropped (${e.javaClass.simpleName})"); null }
    }

    private val detected = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var fpsAt = SystemClock.elapsedRealtime()

    /** Pixel Vision's object detections a second since the last call (stat, every 5 s), one decimal; 0 with it off. Any thread. */
    fun fps(): Double {
        val now = SystemClock.elapsedRealtime()
        val n = detected.getAndSet(0)
        val dt = now - fpsAt
        fpsAt = now
        return if (roadUse == null) 0.0 else Stat.fps(n, dt)
    }

    /** A short beep on the Pixel itself with the fcw: the car's voice can lag. Alarm stream, so a silent ringer still beeps. */
    private fun beep() {
        val g = tone ?: try { ToneGenerator(AudioManager.STREAM_ALARM, 90) } catch (e: RuntimeException) { null }?.also { tone = it }
        g?.startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
    }

    /**
     * Car → Pixel look {id}: the next back frame as a JPEG (memory only) to Gemini once, then answer {id, text, err}. No back
     * camera running, or no frame within 2 s: err at once, and the car says "Can't see right now." Any thread.
     */
    fun look(id: Any?) {
        val l = Look(id)
        if (roadUse == null) { svc.answer(id, null, "error"); return }
        look.getAndSet(l)?.let { svc.answer(it.id, null, "error") } // the car keeps one pending id: an older look is over
        main.postDelayed({ if (look.compareAndSet(l, null)) svc.answer(id, null, "error") }, 2000)
    }

    private fun ask(id: Any?, jpeg: ByteArray) = Thread({
        val (text, err) = Gemini.look(Vault.get(svc, LinkService.K_GEMINI)?.let { String(it) }, jpeg)
        svc.answer(id, text, err)
    }, "link-look").start()

    /** The upright frame, JPEG 80. Only for a look; never written anywhere. */
    private fun jpeg(b: Bitmap): ByteArray? = try {
        ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    } catch (e: Exception) { Log.w(LinkService.TAG, "look: no frame (${e.javaClass.simpleName})"); null }

    // ---- Pixel Vision Live (docs/VISION-LIVE-PROMPT.md, LINK.md › Pixel Vision Live): main back camera, two passes ----

    @Volatile private var roadLive = false // the bound back analysis is Vision Live's; main thread writes
    @Volatile private var liveLens: Lens? = null // the bound main camera's numbers (liveStart), read at its frames
    private var liveDet: ObjectDetector? = null // made and closed on the road thread; its listener runs on MediaPipe's
    private var liveDetFailed = false
    private val livePace = Pace()
    private val liveRate = LiveRate() // result thread writes, road thread reads slow
    private val liveTracker = LiveTracker() // result thread only
    // Road thread: the frame and the two pass inputs, reused. A pass input is written only while no pass is in flight.
    private var frameBmp: Bitmap? = null
    private var fullBmp: Bitmap? = null
    private var cropBmp: Bitmap? = null
    private var liveCam: Cam? = null
    private var camKey = ""
    private var clock = SensorClock.NONE
    private var clockTries = 0
    private var nextKind = 0 // 0: the whole frame padded square, 1: the 640 crop on the horizon
    private var lastTs = 0L // MediaPipe's timestamps must go up

    /** The one pass in flight: MediaPipe's timestamp, kind, the box shift back to the frame, capture time, and its camera. */
    private class Pass(val ts: Long, val kind: Int, val dx: Int, val dy: Int, val size: Int, val tNs: Long, val tMs: Long,
                       val sentMs: Long, val geo: Geo, val w: Int, val h: Int)
    private val inFlight = AtomicReference<Pass?>(null)

    // stat (LINK.md › Pixel status): camera frames, passes and inference times since the last read
    private val liveFrames = AtomicInteger()
    private val livePasses = AtomicInteger()
    private val inferMs = ArrayList<Int>() // locked on itself
    @Volatile private var liveAt = SystemClock.elapsedRealtime()

    /**
     * The back camera nearest an 80° diagonal field of view (the main one, not the ultrawide), by its shortest focal
     * length and sensor size; logged with every back camera's. CameraX's default back camera when none reads.
     */
    private fun mainBack(pr: ProcessCameraProvider): Pair<CameraSelector, CameraCharacteristics?> {
        fun fov(c: CameraCharacteristics): Double {
            val f = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return Double.NaN // as lens()
            val s = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return Double.NaN
            return Math.toDegrees(2 * kotlin.math.atan(kotlin.math.hypot(s.width.toDouble(), s.height.toDouble()) / (2 * f)))
        }
        val backs = try { CameraSelector.DEFAULT_BACK_CAMERA.filter(pr.availableCameraInfos) } catch (e: Exception) { emptyList() }
        val fovs = backs.map { it to fov(it.cameraCharacteristics) }
        val pick = fovs.filter { !it.second.isNaN() }.minByOrNull { kotlin.math.abs(it.second - 80) }?.first
        Log.i(LinkService.TAG, "vision live: back cameras ${fovs.joinToString { (i, f) -> "${i.cameraId} ${"%.0f".format(f)}° (focal " +
            "${i.cameraCharacteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString("/")} mm)" }}, main ${pick?.cameraId}")
        return (pick?.cameraId?.toCameraSelector() ?: CameraSelector.DEFAULT_BACK_CAMERA) to pick?.cameraCharacteristics
    }

    /**
     * 1280x720, newest frame only, upright RGBA, a fixed 30 fps ([30,30] if listed, else the highest fixed range),
     * video stabilisation off, focus at infinity with AF off where the lens focuses manually, else continuous video AF.
     * Everything picked is logged. [UNVERIFIED on the 8a]: the ranges, the AF capability, whether the pair still binds.
     */
    @Suppress("DEPRECATION") // as analysis(): 1.7.0's replacement has no capture-request option for these binds
    @OptIn(markerClass = [ExperimentalCamera2Interop::class])
    private fun liveAnalysis(c: CameraCharacteristics?): ImageAnalysis {
        val b = ImageAnalysis.Builder()
            .setResolutionSelector(ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).setOutputImageRotationEnabled(true)
        mount.up?.let { b.setTargetRotation(Mount.rotation(it)) } // upright to the world, not to the display
        val x = Camera2Interop.Extender(b)
        val ranges = c?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
        val fixed = ranges.firstOrNull { it.lower == 30 && it.upper == 30 } ?: ranges.filter { it.lower == it.upper }.maxByOrNull { it.upper }
        fixed?.let { x.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
        x.setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        // Manual focus: the MANUAL_SENSOR capability and a lens that focuses (a fixed-focus lens lists 0).
        val manual = c?.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) == true &&
            (c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f) > 0f
        if (manual) {
            x.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            x.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, 0f) // 0 dioptres: infinity
        } else x.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
        Log.i(LinkService.TAG, "vision live: fps $fixed of ${ranges.joinToString()}, stabilisation off, focus " +
            if (manual) "infinity (AF off)" else "continuous video")
        return b.build().also { it.setAnalyzer(roadExec, ::liveFrame) }
    }

    /** Before a Vision Live bind: the main camera's numbers for the intrinsics, a fresh start for the clock and the stats. */
    private fun liveStart(c: CameraCharacteristics?) {
        liveLens = c?.let { k ->
            val act = k.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return@let null
            val pre = k.get(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE) ?: act
            val pix = k.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
            val phys = k.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            Lens(k.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION), k.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f,
                phys?.width ?: 0f, phys?.height ?: 0f, pix?.width ?: 0, pix?.height ?: 0, act.left, act.top, act.width(), act.height(),
                pre.left, pre.top, k.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90)
        }
        roadExec.execute { camKey = ""; clock = SensorClock.NONE; clockTries = 0; inFlight.set(null) }
        liveFrames.set(0); livePasses.set(0); synchronized(inferMs) { inferMs.clear() }; liveAt = SystemClock.elapsedRealtime()
    }

    /**
     * Every back frame at 30 fps (counted for cf). A pass when none is in flight and the rate is due (LiveRate, heat on
     * top): even passes the whole frame padded square with black bars, odd ones a 640 crop centred on the horizon row and
     * the image centre. A look and the 1 fps speed signs read the same frame. Road thread.
     */
    private fun liveFrame(p: ImageProxy) {
        liveFrames.incrementAndGet()
        val boot = SystemClock.elapsedRealtimeNanos()
        val mono = System.nanoTime()
        val ts = p.imageInfo.timestamp
        if (clock == SensorClock.NONE && clockTries < 30) {
            clock = SensorClock.pick(ts, boot, mono)
            if (clock != SensorClock.NONE || ++clockTries == 30) Log.i(LinkService.TAG, "vision live: sensor clock " +
                when (clock) { SensorClock.BOOT -> "elapsedRealtimeNanos"; SensorClock.MONO -> "nanoTime"; else -> "not found, arrival time used" } +
                " (behind by ${(boot - ts) / 1_000_000} / ${(mono - ts) / 1_000_000} ms)")
        }
        val tNs = SensorClock.boot(clock, ts, boot, mono)
        val t = SystemClock.elapsedRealtime()
        inFlight.get()?.let { if (t - it.sentMs > 500) inFlight.compareAndSet(it, null) } // a pass MediaPipe never answered
        val pass = inFlight.get() == null && livePace.due(t, Thermal.liveGapMs(heat, liveRate.slow))
        val text = t - textAt >= TEXT_MS
        if (!pass && !text && look.get() == null) { p.close(); return }
        firstFrame("back", p)
        val b = try { frame(p) } catch (e: Exception) { null } finally { p.close() } ?: return
        look.getAndSet(null)?.let { l -> jpeg(b).let { if (it != null) ask(l.id, it) else svc.answer(l.id, null, "error") } }
        if (text) { textAt = t; signs(b.copy(Bitmap.Config.ARGB_8888, false), t) } // a copy: the frame is reused
        if (pass) submit(b, tNs, t)
    }

    /** The RGBA frame into the reused bitmap (a straight copy when rows are packed), else a fresh one. Road thread. */
    private fun frame(p: ImageProxy): Bitmap {
        val pl = p.planes.firstOrNull()
        if (pl == null || pl.pixelStride != 4 || pl.rowStride != p.width * 4) return p.toBitmap()
        val b = frameBmp?.takeIf { it.width == p.width && it.height == p.height }
            ?: Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888).also { frameBmp = it }
        pl.buffer.rewind()
        b.copyPixelsFromBuffer(pl.buffer)
        return b
    }

    /** One pass of [b] (captured at [tNs]) to the LIVE_STREAM detector. Road thread. */
    private fun submit(b: Bitmap, tNs: Long, t: Long) {
        det?.let { it.close(); det = null } // the 15 Hz detector isn't needed while Live runs
        val d = liveDetector() ?: return
        val lens = liveLens
        val rot = roadUse?.targetRotation ?: 0
        val rd = lens?.let { Intrinsics.rotDeg(it.orientation, rot) } ?: 0
        val key = "${b.width}x${b.height} rot $rd"
        if (key != camKey) {
            camKey = key
            liveCam = lens?.let { Intrinsics.of(it, b.width, b.height, rd) }
            Log.i(LinkService.TAG, "vision live: frame $key, intrinsics ${liveCam ?: "none"} (" +
                (if (lens?.cal != null) "calibration" else "derived") + "; an 80° diagonal at 1280x720 is about fx 875)")
        }
        val cam = liveCam ?: return // no intrinsics: no distances, so no passes (logged above)
        val up = mount.up
        val (pitch, roll) = if (up != null) Mount.pitchRoll(up, rot) else 0.0 to 0.0
        if (up != null && Mount.rotation(up) != rot) {
            val want = Mount.rotation(up) // the Pixel turned since the bind: the frame follows gravity, not the display
            main.post { if (roadLive) roadUse?.targetRotation = want }
        }
        logMount(pitch, roll, cam)
        val pr = LinkService.prefs(svc)
        val geo = Geo(cam, pitch, roll, pr.getFloat(K_HEIGHT, HEIGHT).toDouble())
        val kind = nextKind
        nextKind = 1 - kind
        val w = b.width; val h = b.height
        val input: Bitmap; val dx: Int; val dy: Int; val size: Int
        if (kind == 0) {
            size = max(w, h)
            input = fullBmp?.takeIf { it.width == size } ?: Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.BLACK); fullBmp = it }
            dx = -(size - w) / 2; dy = -(size - h) / 2
            Canvas(input).drawBitmap(b, -dx.toFloat(), -dy.toFloat(), null)
        } else {
            size = minOf(CROP, w, h)
            input = cropBmp?.takeIf { it.width == size } ?: Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { cropBmp = it }
            dx = (cam.cx - size / 2.0).roundToInt().coerceIn(0, w - size)
            dy = (geo.horizon() - size / 2.0).roundToInt().coerceIn(0, h - size)
            Canvas(input).drawBitmap(b, Rect(dx, dy, dx + size, dy + size), Rect(0, 0, size, size), null)
        }
        val ms = max(lastTs + 1, tNs / 1_000_000)
        lastTs = ms
        inFlight.set(Pass(ms, kind, dx, dy, size, tNs, t, SystemClock.elapsedRealtime(), geo, w, h))
        try { d.detectAsync(BitmapImageBuilder(input).build(), ms) }
        catch (e: Exception) { inFlight.set(null); Log.w(LinkService.TAG, "vision live: pass dropped (${e.javaClass.simpleName})") }
    }

    private var mountLogged = 0L

    /** The mount angle and horizon row: at the first pass, then once a minute. Road thread. */
    private fun logMount(pitch: Double, roll: Double, cam: Cam) {
        val now = SystemClock.elapsedRealtime()
        if (mountLogged != 0L && now - mountLogged < 60_000) return
        mountLogged = now
        Log.i(LinkService.TAG, String.format(java.util.Locale.US, "vision live: pitch %.1f° roll %.1f° horizon row %.0f%s",
            Math.toDegrees(pitch), Math.toDegrees(roll), cam.cy - cam.fy * kotlin.math.tan(pitch), if (mount.up == null) " (no gravity yet)" else ""))
    }

    /** EfficientDet-Lite0 (int8) in LIVE_STREAM mode: score 0.4, 25 results, the six road classes. Road thread. */
    private fun liveDetector(): ObjectDetector? = liveDet ?: if (liveDetFailed) null else try {
        ObjectDetector.createFromOptions(svc, ObjectDetector.ObjectDetectorOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).build())
            .setRunningMode(VisionMode.LIVE_STREAM)
            .setScoreThreshold(0.4f)
            .setMaxResults(25)
            .setCategoryAllowlist(Live.LABELS)
            .setResultListener { r, _ -> liveResult(r) }
            .setErrorListener { e -> inFlight.set(null); Log.w(LinkService.TAG, "vision live: ${e.javaClass.simpleName}") }
            .build()).also { liveDet = it; Log.i(LinkService.TAG, "vision live: detector $MODEL, LIVE_STREAM") }
    } catch (e: Exception) { liveDetFailed = true; Log.w(LinkService.TAG, "vision live: no detector (${e.javaClass.simpleName})"); null }

    /**
     * One pass's boxes, mapped back to the frame (a crop box cut by an inner crop edge is dropped: its width and bottom
     * are wrong), through the geometry and the tracker, then sent: a datagram, and objv when asked. The whole-frame
     * passes also feed the box tracker for the collision warning, as before. MediaPipe's result thread.
     */
    private fun liveResult(r: ObjectDetectorResult) {
        val ps = inFlight.get()?.takeIf { it.ts == r.timestampMs() } ?: return
        val ms = (SystemClock.elapsedRealtime() - ps.sentMs).toInt()
        val boxes = r.detections().mapNotNull { x ->
            val c = x.categories().maxByOrNull { it.score() } ?: return@mapNotNull null
            val bb = x.boundingBox()
            if (ps.kind == 1 && ((bb.left <= 1f && ps.dx > 0) || (bb.top <= 1f && ps.dy > 0) ||
                (bb.right >= ps.size - 1 && ps.dx + ps.size < ps.w) || (bb.bottom >= ps.size - 1 && ps.dy + ps.size < ps.h))) return@mapNotNull null
            Box(c.categoryName(), (bb.left + ps.dx).coerceIn(0f, ps.w.toFloat()), (bb.top + ps.dy).coerceIn(0f, ps.h.toFloat()),
                (bb.right + ps.dx).coerceIn(0f, ps.w.toFloat()), (bb.bottom + ps.dy).coerceIn(0f, ps.h.toFloat()))
        }
        inFlight.set(null) // the inputs are free: the next pass may go
        livePasses.incrementAndGet(); detected.incrementAndGet()
        synchronized(inferMs) { inferMs += ms }
        if (liveRate.feed(ms)) Log.i(LinkService.TAG, "vision live: ${if (liveRate.slow) 20 else 30} passes a second (mean inference ${"%.0f".format(liveRate.mean())} ms)")
        val seen = liveTracker.feed(ps.tNs, VLog.dets(ps.geo, boxes))
        val pr = LinkService.prefs(svc)
        // "Objects to the car" off: nothing is sent, as with the 15 Hz objs (the passes still feed the collision warning).
        if (pr.getBoolean(K_OBJS, true)) svc.sendPass(ps.tNs, Live.objs(seen, pr.getFloat(K_BUMPER, BUMPER).toDouble(), pr.getFloat(K_OFFSET, OFFSET).toDouble()))
        if (LinkService.testOn()) record(ps, boxes) else if (vlog != null || vlogFull) closeLog() // after the send: not in the age
        if (ps.kind == 0) roadExec.execute { fcw(ps.tMs, tracker.feed(ps.tMs, boxes, ps.geo.cam.fx, ps.w.toFloat()), ps.w.toFloat(), ps.h.toFloat(), kmh()) }
    }

    /** Vision Live's stat over the last read: cf, i50, i95, pps; zeros while it isn't running. Any thread (io's stat tick). */
    fun liveStat(): DoubleArray {
        val now = SystemClock.elapsedRealtime()
        val dt = now - liveAt
        liveAt = now
        val f = liveFrames.getAndSet(0); val n = livePasses.getAndSet(0)
        val xs = synchronized(inferMs) { ArrayList(inferMs).also { inferMs.clear() } }
        if (!roadLive || roadUse == null) return DoubleArray(4)
        return doubleArrayOf(Stat.fps(f, dt), LiveRate.pct(xs, 50).toDouble(), LiveRate.pct(xs, 95).toDouble(), Stat.fps(n, dt))
    }

    // The parked detection log (test mode): filesDir/vlog/<start ms>.txt, the newest VLog.KEEP kept. Never uploaded.
    private var vlog: java.io.Writer? = null // result thread
    private var vlogBytes = 0L
    private var vlogFull = false

    private fun record(ps: Pass, boxes: List<Box>) {
        if (vlogFull) return
        val w = vlog ?: try {
            val dir = java.io.File(svc.filesDir, "vlog").apply { mkdirs() }
            dir.listFiles()?.sortedByDescending { it.name }?.drop(VLog.KEEP - 1)?.forEach { it.delete() }
            java.io.File(dir, "${System.currentTimeMillis()}.txt").bufferedWriter().also { vlog = it; Log.i(LinkService.TAG, "vision live: recording detections (test mode)") }
        } catch (e: java.io.IOException) { vlogFull = true; return }
        val line = VLog.line(ps.tNs, ps.kind, ps.geo, boxes)
        try {
            if (vlogBytes + line.length > VLog.MAX_BYTES) { vlogFull = true; w.close(); vlog = null; Log.i(LinkService.TAG, "vision live: detection log full"); return }
            w.write(line); vlogBytes += line.length
        } catch (e: java.io.IOException) { vlogFull = true; vlog = null }
    }

    private fun closeLog() {
        try { vlog?.close() } catch (e: java.io.IOException) { }
        if (vlog != null) Log.i(LinkService.TAG, "vision live: detection log closed")
        vlog = null; vlogBytes = 0L; vlogFull = false
    }

    // Gravity at 50 Hz on its own thread, only while Vision Live is wanted (the link's own gravity stays at 15 Hz).
    private val mount = Mount()
    private var mountThread: HandlerThread? = null
    private var mountOn = false // main thread
    private val gravity = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) = mount.feed(e.timestamp, e.values[0], e.values[1], e.values[2])
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    private fun mountSensor(on: Boolean) {
        if (on == mountOn) return
        val sm = svc.getSystemService(SensorManager::class.java)
        if (on) {
            val g = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: run { Log.i(LinkService.TAG, "vision live: no gravity sensor, pitch and roll 0"); return }
            val th = mountThread ?: HandlerThread("link-mount").apply { start() }.also { mountThread = it }
            sm.registerListener(gravity, g, 20_000, Handler(th.looper))
        } else sm.unregisterListener(gravity)
        mountOn = on
    }

    // ---- Siren Alert: the microphone as Mic.SIREN, its own thread ----

    /** Main thread: start when wanted and the mic is free; stop and give it back when not. A preempted siren waits for update(). */
    private fun siren(want: Boolean) {
        if (want && !sirenOn) {
            if (!svc.mic.request(Mic.SIREN)) return // Talk, a car listen or a crash has it: their release calls update()
            sirenOn = true
            sh.post(::listenStart)
        } else if (!want && sirenOn) {
            sirenOn = false
            svc.mic.release(Mic.SIREN)
            sh.post(::listenStop)
        }
    }

    private val sirenThread = HandlerThread("link-siren").apply { start() }
    private val sh = Handler(sirenThread.looper)
    private var clf: AudioClassifier? = null // siren thread
    @Volatile private var rec: AudioRecord? = null
    private var data: AudioData? = null
    private val sirens = SirenGate() // fed from the classifier's result thread only

    private fun listenStart() {
        if (rec != null) return
        val c = clf ?: try {
            AudioClassifier.createFromOptions(svc, AudioClassifier.AudioClassifierOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("yamnet.tflite").build())
                .setRunningMode(RunningMode.AUDIO_STREAM)
                .setCategoryAllowlist(SIREN_CLASSES) // the label list's own spelling (checked against yamnet_label_list.txt)
                .setResultListener(::heard)
                .setErrorListener { e -> Log.w(LinkService.TAG, "siren: ${e.javaClass.simpleName}") }
                .build())
        } catch (e: Exception) { Log.w(LinkService.TAG, "siren: no classifier (${e.javaClass.simpleName})"); null }
        clf = c ?: return
        val r = try { c.createAudioRecord(1, RATE, WINDOW * 4) } catch (e: Exception) { // 4 bytes a float sample
            Log.w(LinkService.TAG, "siren: no recorder (${e.javaClass.simpleName})"); null
        } ?: return
        try { r.startRecording() } catch (e: IllegalStateException) { r.release(); return }
        rec = r
        data = AudioData.create(r.format, WINDOW)
        Log.i(LinkService.TAG, "siren: listening")
        sh.postDelayed(window, WINDOW_MS)
    }

    /** One YAMNet window (15,600 samples, 0.975 s) to the classifier. Timestamps from uptime: always increasing. */
    private val window = object : Runnable {
        override fun run() {
            val r = rec ?: return
            // Heat: the window is still read (the recorder stays drained, the next one fresh) but not classified below the
            // siren rule's speed floor, where SirenGate says no anyway.
            try { data?.load(r); if (kmh() >= sirens.minKmh) data?.let { clf?.classifyAsync(it, SystemClock.uptimeMillis()) } else sirens.reset() } catch (e: Exception) {
                Log.w(LinkService.TAG, "siren: window dropped (${e.javaClass.simpleName})")
            }
            sh.postDelayed(this, WINDOW_MS)
        }
    }

    private fun listenStop() {
        sh.removeCallbacks(window)
        val r = rec ?: return
        rec = null
        try { r.stop() } catch (e: IllegalStateException) { }
        r.release()
        Log.i(LinkService.TAG, "siren: stopped")
    }

    private fun heard(res: AudioClassifierResult) {
        val score = res.classificationResults().flatMap { it.classifications() }.flatMap { it.categories() }.maxOfOrNull { it.score() } ?: 0f
        val paused = svc.mic.holder.let { it == Mic.TALK || it == Mic.CRASH } // Captain listening: never a siren over it
        if (sirens.feed(score, kmh(), SystemClock.elapsedRealtime(), paused)) alert("siren")
    }

    // Last, after every field above exists: the first callback may come as soon as the main thread is free.
    init { pm.addThermalStatusListener(svc.mainExecutor, hot) }

    companion object {
        const val K_EYE = "ai_eye"
        const val K_SIREN = "ai_siren"
        const val K_VISION = "ai_vision"
        const val K_ROAD = "road_ok" // the Camera check's "Road visible" tick
        const val K_OBJS = "ai_objs" // 1.0.0 final: objs to the car while Pixel Vision runs
        const val K_LIVE = "vision_live" // Pixel Vision Live (Settings › Vision), off until the self-test passes
        // Settings › Vision, metres (VISION-LIVE-PROMPT.md › 3), applied before sending: defaults to measure in the Aqua.
        const val K_HEIGHT = "vision_height"
        const val K_BUMPER = "vision_bumper"
        const val K_OFFSET = "vision_offset"
        const val HEIGHT = 1.25f
        const val BUMPER = 1.8f
        const val OFFSET = 0f
        val KEYS = setOf(K_EYE, K_SIREN, K_VISION, K_ROAD, K_LIVE)
        private const val FRAME_MS = 200L // ~5 fps
        private const val TEXT_MS = 1000L
        private const val CROP = 640 // Vision Live's odd pass
        private const val MODEL = "efficientdet_lite0.tflite"
        private const val RATE = 16_000
        private const val WINDOW = 15_600
        private const val WINDOW_MS = 975L
        private val SIREN_CLASSES = listOf("Siren", "Civil defense siren", "Police car (siren)", "Ambulance (siren)",
            "Fire engine, fire truck (siren)", "Emergency vehicle")

        /** What Full Power runs now, for Settings; empty when it is off. */
        @Volatile var state = ""

        /** The live camera view may run: false from MODERATE heat (Thermal.video). For the 7016 video socket. */
        @Volatile var video = true

        /** On a charger, from the sticky battery broadcast. Plugged, not "charging": an 80% charge limit stops charging but not Full Power. */
        fun plugged(c: Context) = (c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    }
}
