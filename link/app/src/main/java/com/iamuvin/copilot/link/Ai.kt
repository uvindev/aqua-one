package com.iamuvin.copilot.link

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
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
import java.util.concurrent.atomic.AtomicReference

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
        cameras(eye, vision, live)
        siren(sound && (fg and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) != 0 &&
            granted(Manifest.permission.RECORD_AUDIO) && p.getBoolean(K_SIREN, true))
        val parts = listOfNotNull("Guardian Eye".takeIf { eyeUse != null }, "Pixel Vision".takeIf { roadUse != null }, "Siren Alert".takeIf { sirenOn },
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
        roadExec.execute { det?.close(); texts?.close(); tone?.release(); det = null; texts = null; tone = null }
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
    private fun cameras(eye: Boolean, vision: Boolean, live: Boolean) {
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
        if (front == (eyeUse != null) && back == (roadUse != null) && live == (previewUse != null)) return
        // unbindAll, never unbind(UseCase): CameraX 1.7.0 throws UnsupportedOperationException on that in concurrent mode
        // and keeps the concurrent mode until unbindAll (a crash at every drive's end; the pair never back after a single bind).
        pr.unbindAll()
        eyeUse = null; roadUse = null; previewUse = null
        if (!front && !back && !live) { if (reg.currentState != Lifecycle.State.INITIALIZED) reg.currentState = Lifecycle.State.CREATED; return }
        reg.currentState = Lifecycle.State.RESUMED
        val e = if (front) analysis(Size(640, 480), CameraCharacteristics.LENS_FACING_FRONT, 5, eyeExec, false, ::eye) else null
        // 720p: a sign 50 m off needs the pixels. 15 fps for objs at 15 Hz; upright RGBA for the object model. With the live
        // view 30: the AE range is one for the whole capture session, so 15 would hold the video to 15 fps (Pace still paces the model).
        val r = if (back) analysis(Size(1280, 720), CameraCharacteristics.LENS_FACING_BACK, if (live) 30 else 15, roadExec, true, ::road) else null
        if (r != null) lens(pr) // before the bind: its first frame reads them
        val pv = if (live) Preview.Builder().setResolutionSelector(ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY) // CameraX defaults to 4:3 (review)
            .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
            .build().also { p -> viewer?.let(p::setSurfaceProvider) } else null
        val backUses = listOfNotNull(r, pv)
        try {
            if (e != null && backUses.isNotEmpty()) pr.bindToLifecycle(listOf(
                ConcurrentCamera.SingleCameraConfig(CameraSelector.DEFAULT_FRONT_CAMERA, UseCaseGroup.Builder().addUseCase(e).build(), this),
                ConcurrentCamera.SingleCameraConfig(CameraSelector.DEFAULT_BACK_CAMERA, UseCaseGroup.Builder().apply { backUses.forEach(::addUseCase) }.build(), this)))
            else if (e != null) pr.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, e)
            else pr.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, *backUses.toTypedArray())
            eyeUse = e; roadUse = r; previewUse = pv
            sized.clear()
            Log.i(LinkService.TAG, "full power cameras: front=$front back=$back live=$live")
        } catch (x: Exception) {
            Log.w(LinkService.TAG, "full power cameras refused: ${x.javaClass.simpleName} (front=$front back=$back live=$live)")
            pr.unbindAll() // as above: unbind(UseCase) throws in concurrent mode
            // The Preview didn't fit this binding: the same set without it, and the live view refused. Never a reason to
            // give up the pair, which held before the Preview came.
            if (pv != null) { drop(); cameras(eye, vision, false) }
            else if (e != null && r != null) { pair = false; cameras(eye, vision, false) } // the pair didn't hold: time-share instead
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
        val seen = detect(b, t)?.let { tracker.feed(t, it, f, w) }
        if (seen != null) {
            detected.incrementAndGet()
            // No focal length read: no distances, so no objs (logged above as NaN). An empty list is sent: the road is clear.
            if (!f.isNaN() && LinkService.prefs(svc).getBoolean(K_OBJS, true)) svc.sendObjs(Vision.objsLine(t, seen))
            if (v >= Ttc.MIN_KMH) {
                val o = seen.filter { it.k != "light" && it.cx / w >= Ttc.CX_FROM && it.cx / w <= Ttc.CX_TO }.maxByOrNull { it.h }
                if (o == null || o.id != track) { ttc.lost(); track = o?.id } // a new box is a new approach
                if (o != null && ttc.feed(t, o.h / h, o.cx / w, v)) { alert("fcw"); beep() }
            } else { ttc.lost(); track = null } // an approach seen before the slow-down is over
        }
        if (t - textAt >= TEXT_MS) {
            textAt = t
            val tr = texts ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also { texts = it }
            tr.process(InputImage.fromBitmap(b, 0)).addOnSuccessListener(roadExec) { r ->
                // Each number once per frame: Signs wants two reads in 3 s, not two copies on one sign.
                r.textBlocks.flatMap { x -> x.lines.flatMap { it.elements } }.mapNotNull { it.text.toIntOrNull() }.toSet()
                    .forEach { n -> signs.feed(n, t)?.let { alert("sign", it) } }
            }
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
        val KEYS = setOf(K_EYE, K_SIREN, K_VISION, K_ROAD)
        private const val FRAME_MS = 200L // ~5 fps
        private const val TEXT_MS = 1000L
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
