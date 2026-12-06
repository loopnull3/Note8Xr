package dev.note8vr.hands

import android.content.Context
import android.graphics.Bitmap
import android.media.Image
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.components.containers.Category
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import dev.note8vr.AppSettings
import dev.note8vr.math.Vec3
import dev.note8vr.render.NativeBridge
import dev.note8vr.tracking.CameraImageListener
import dev.note8vr.tracking.CameraIntrinsics
import dev.note8vr.tracking.TrackingManager
import dev.note8vr.xr.FrameContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * MediaPipe HandLandmarker (LIVE_STREAM, 2 hands, GPU with CPU fallback).
 *
 * Pipeline: camera thread converts YUV_420_888 to RGBA (native) and submits
 * at most one frame at a time to MediaPipe; the result callback lifts the
 * landmarks to 3D, transforms them to the render world with the camera pose
 * of that frame and feeds the per-hand filters. The GL thread evaluates the
 * filtered hands at render time ([update]).
 */
class HandTracker(
    private val context: Context,
    private val settings: AppSettings,
    private val tracking: TrackingManager,
) : CameraImageListener {

    val left = TrackedHand(Handedness.LEFT)
    val right = TrackedHand(Handedness.RIGHT)
    val hands: List<TrackedHand> = listOf(left, right)

    @Volatile var fps = 0f
        private set
    @Volatile var latencyMs = 0f
        private set
    @Volatile var delegateName = "-"
        private set
    @Volatile var lastError: String? = null
        private set
    @Volatile var isRunning = false
        private set
    /** Max submitted frames per second (lowered by the thermal governor). */
    @Volatile var maxFps = 30f
    /** Process images at half resolution (thermal fallback). */
    @Volatile var halfResolution = false

    private val slots = mapOf(Handedness.LEFT to HandSlot(), Handedness.RIGHT to HandSlot())

    private var landmarker: HandLandmarker? = null
    private var useGpu = true
    private var gpuErrors = 0
    private var initThread: HandlerThread? = null
    private var initHandler: Handler? = null

    private val inFlight = AtomicBoolean(false)
    private var lastSubmitNs = 0L
    private var lastSubmitMs = 0L
    private var rgba: ByteBuffer? = null
    private val bitmaps = arrayOfNulls<Bitmap>(2)
    private var bitmapIndex = 0

    // Info about the frame currently in flight (one at a time).
    @Volatile private var pendingCaptureNs = 0L
    @Volatile private var pendingSubmitNs = 0L
    @Volatile private var pendingIntrinsics: CameraIntrinsics? = null

    private var resultCount = 0
    private var lastSkewLogNs = 0L
    private var fpsWindowStart = 0L
    private val liftBuffer = Array(HandJoint.COUNT) { Vec3.ZERO }

    // ---- lifecycle ---------------------------------------------------------------

    fun start() {
        if (initThread != null) return
        initThread = HandlerThread("HandInit").also { it.start() }
        initHandler = Handler(initThread!!.looper)
        initHandler?.post { createLandmarker() }
        tracking.imageListener = this
    }

    fun stop() {
        tracking.imageListener = null
        initHandler?.post {
            landmarker?.close()
            landmarker = null
            isRunning = false
        }
        initThread?.quitSafely()
        initThread = null
        initHandler = null
        inFlight.set(false)
    }

    private fun createLandmarker() {
        landmarker?.close()
        landmarker = null
        val delegates = if (useGpu) listOf(Delegate.GPU, Delegate.CPU) else listOf(Delegate.CPU)
        for (d in delegates) {
            try {
                val base = BaseOptions.builder()
                    .setModelAssetPath(MODEL_ASSET)
                    .setDelegate(d)
                    .build()
                val options = HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(base)
                    .setRunningMode(RunningMode.LIVE_STREAM)
                    .setNumHands(2)
                    .setMinHandDetectionConfidence(0.5f)
                    .setMinHandPresenceConfidence(0.5f)
                    .setMinTrackingConfidence(0.5f)
                    .setResultListener { result: HandLandmarkerResult, _: MPImage -> onResult(result) }
                    .setErrorListener { e: RuntimeException -> onError(e) }
                    .build()
                landmarker = HandLandmarker.createFromOptions(context, options)
                delegateName = d.name
                useGpu = d == Delegate.GPU
                isRunning = true
                lastError = null
                Log.i(TAG, "HandLandmarker ready on $d")
                return
            } catch (t: Throwable) {
                Log.w(TAG, "HandLandmarker init failed on $d", t)
                lastError = "init ${d.name}: ${t.message}"
            }
        }
        isRunning = false
    }

    private fun onError(e: RuntimeException) {
        Log.e(TAG, "MediaPipe error", e)
        lastError = e.message
        inFlight.set(false)
        if (useGpu && ++gpuErrors >= 3) {
            // GPU delegate keeps failing on this device: fall back to CPU.
            useGpu = false
            initHandler?.post { createLandmarker() }
        }
    }

    // ---- camera thread -------------------------------------------------------------

    override fun onCameraImage(image: Image, timestampNs: Long, intrinsics: CameraIntrinsics?) {
        val lm = landmarker ?: return
        if (!settings.handTracking || intrinsics == null) return
        val now = System.nanoTime()
        if (now - lastSubmitNs < (1e9f / maxFps.coerceAtLeast(1f)).toLong()) return
        if (!inFlight.compareAndSet(false, true)) {
            // Previous frame still running: drop this one to keep latency low.
            if (now - pendingSubmitNs > 1_000_000_000L) inFlight.set(false) // watchdog
            return
        }
        val tsMs = timestampNs / 1_000_000L
        if (tsMs <= lastSubmitMs) {
            inFlight.set(false)
            return
        }
        try {
            val shift = if (halfResolution) 1 else 0
            val w = image.width shr shift
            val h = image.height shr shift
            val needed = w * h * 4
            var buf = rgba
            if (buf == null || buf.capacity() != needed) {
                buf = ByteBuffer.allocateDirect(needed).order(ByteOrder.nativeOrder())
                rgba = buf
                bitmaps[0] = null
                bitmaps[1] = null
            }
            val planes = image.planes
            val ok = NativeBridge.nativeYuvToRgba(
                planes[0].buffer, planes[1].buffer, planes[2].buffer,
                planes[0].rowStride, planes[1].rowStride, planes[1].pixelStride,
                image.width, image.height, if (halfResolution) 2 else 1, buf!!,
            )
            if (!ok) {
                inFlight.set(false)
                return
            }
            bitmapIndex = (bitmapIndex + 1) % 2
            val bmp = bitmaps[bitmapIndex]?.takeIf { it.width == w && it.height == h }
                ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bitmaps[bitmapIndex] = it }
            buf.rewind()
            bmp.copyPixelsFromBuffer(buf)
            buf.rewind()

            pendingCaptureNs = timestampNs
            pendingSubmitNs = now
            pendingIntrinsics = intrinsics.scaledTo(w, h)
            lastSubmitNs = now
            lastSubmitMs = tsMs
            lm.detectAsync(BitmapImageBuilder(bmp).build(), tsMs)
        } catch (t: Throwable) {
            Log.e(TAG, "submit failed", t)
            lastError = t.message
            inFlight.set(false)
        }
    }

    // ---- MediaPipe result thread -----------------------------------------------------

    private fun onResult(result: HandLandmarkerResult) {
        val captureNs = pendingCaptureNs
        val k = pendingIntrinsics
        val arrival = SystemClock.elapsedRealtimeNanos()
        latencyMs = (System.nanoTime() - pendingSubmitNs) / 1e6f
        inFlight.set(false)
        countResult()
        if (k == null) return
        if (arrival - lastSkewLogNs > 5_000_000_000L) {
            lastSkewLogNs = arrival
            Log.i(TAG, "hands %.1f fps, %s, latency %.0f ms, pose skew %.1f ms, img %dx%d".format(
                fps, delegateName, latencyMs, tracking.cameraPoseSkewMs(captureNs), k.width, k.height))
        }
        val camPose = tracking.cameraPoseAt(captureNs) ?: return

        val landmarks = result.landmarks()
        val world = result.worldLandmarks()
        val handed = handednessOf(result)
        val seen = HashSet<Handedness>()
        val palm = settings.palmWidth
        for (i in landmarks.indices) {
            if (i >= world.size) break
            val lm2 = landmarks[i]
            val lm3 = world[i]
            if (lm2.size < HandJoint.COUNT || lm3.size < HandJoint.COUNT) continue
            val norm = FloatArray(HandJoint.COUNT * 2)
            val w3 = FloatArray(HandJoint.COUNT * 3)
            for (j in 0 until HandJoint.COUNT) {
                norm[j * 2] = lm2[j].x()
                norm[j * 2 + 1] = lm2[j].y()
                w3[j * 3] = lm3[j].x()
                w3[j * 3 + 1] = lm3[j].y()
                w3[j * 3 + 2] = lm3[j].z()
            }
            val cat = handed.getOrNull(i)?.firstOrNull()
            // MediaPipe assumes a mirrored (selfie) image; the rear camera is not mirrored.
            var side = when (cat?.categoryName()) {
                "Left" -> Handedness.RIGHT
                "Right" -> Handedness.LEFT
                else -> if (norm[0] < 0.5f) Handedness.LEFT else Handedness.RIGHT
            }
            if (side in seen) side = if (side == Handedness.LEFT) Handedness.RIGHT else Handedness.LEFT
            if (!HandLifter.lift(norm, w3, k, palm, liftBuffer)) continue
            seen.add(side)

            val rays = Array(HandJoint.COUNT) { j -> k.rayThroughPixel(norm[j * 2] * k.width, norm[j * 2 + 1] * k.height) }
            val worldJoints = Array(HandJoint.COUNT) { j -> camPose.transformPoint(liftBuffer[j]) }
            val root = worldJoints[HandJoint.WRIST]
            val local = Array(HandJoint.COUNT) { j -> worldJoints[j] - root }
            slots[side]?.push(
                HandObservation(side, cat?.score() ?: 1f, captureNs, arrival, root, local, rays, camPose),
            )
        }
    }

    private fun countResult() {
        val now = System.nanoTime()
        if (fpsWindowStart == 0L) fpsWindowStart = now
        resultCount++
        if (now - fpsWindowStart >= 1_000_000_000L) {
            fps = resultCount * 1e9f / (now - fpsWindowStart)
            resultCount = 0
            fpsWindowStart = now
        }
    }

    // ---- GL thread -------------------------------------------------------------------

    /** Evaluates both hands for this render frame (interpolation + prediction). */
    fun update(ctx: FrameContext) {
        val renderNs = ctx.predictedTimeNs
        val lead = (settings.handPredictionMs * 1e6f).toLong()
        for (hand in hands) {
            slots[hand.handedness]?.evaluate(renderNs, lead, ctx.dt, hand)
        }
    }

    companion object {
        private const val TAG = "note8vr.Hands"
        const val MODEL_ASSET = "models/hand_landmarker.task"

        private val handednessMethod: java.lang.reflect.Method? by lazy {
            val cls = HandLandmarkerResult::class.java
            runCatching { cls.getMethod("handedness") }.getOrNull()
                ?: runCatching { cls.getMethod("handednesses") }.getOrNull()
        }

        /** `handedness()` was renamed across MediaPipe releases; resolve it at runtime. */
        @Suppress("UNCHECKED_CAST")
        fun handednessOf(r: HandLandmarkerResult): List<List<Category>> =
            (runCatching { handednessMethod?.invoke(r) }.getOrNull() as? List<List<Category>>) ?: emptyList()
    }
}
