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
 * of that frame, assigns each hand to a track and feeds the track filters.
 * The GL thread evaluates the filtered hands at render time ([update]).
 *
 * Track assignment: by distance to where each track is predicted to be,
 * MediaPipe's left/right label only breaks ties and starts new tracks, so a
 * flickering label does not make hands jump. A track whose labels keep
 * disagreeing moves to the other side when that side is free.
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
    /** Max submitted frames per second (device maximum, lowered by the thermal governor). */
    @Volatile var maxFps = 30f
    /** Process images at half resolution (thermal fallback). */
    @Volatile var halfResolution = false

    /** Track per side, indexed by [Handedness.ordinal]; swapped under the lock when a track changes side. */
    private val slots = arrayOf(HandSlot(), HandSlot())

    // Quality statistics (debug panel), 5 s windows.
    @Volatile var detectRate = 0f
        private set
    @Volatile var twoHandRate = 0f
        private set
    @Volatile var displayLatencyMs = 0f
        private set
    @Volatile var captureToResultMs = 0f
        private set
    @Volatile var lostAtEdge = 0
        private set
    @Volatile var lostInView = 0
        private set
    @Volatile var sideSwaps = 0
        private set
    @Volatile var imageSize = "-"
        private set
    /** False when image timestamps are not in CLOCK_BOOTTIME (latency then estimated). */
    @Volatile var clockAligned = true
        private set
    private var statFrames = 0
    private var statWithHand = 0
    private var statTwo = 0
    private var statWindowStart = 0L
    private val wasTracked = BooleanArray(2)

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
                    .setMinHandDetectionConfidence(DETECTION_CONFIDENCE)
                    .setMinHandPresenceConfidence(PRESENCE_CONFIDENCE)
                    .setMinTrackingConfidence(TRACKING_CONFIDENCE)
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
        val inferNs = System.nanoTime() - pendingSubmitNs
        latencyMs = inferNs / 1e6f
        inFlight.set(false)
        countResult()
        if (k == null) return
        // Capture time on the render clock. Camera timestamps are CLOCK_BOOTTIME on most devices; if not,
        // estimate it from the inference time plus a typical camera pipeline delay.
        val pipe = arrival - captureNs
        clockAligned = pipe in 0L..MAX_PIPELINE_NS
        val captureBoot = if (clockAligned) captureNs else arrival - inferNs - ASSUMED_CAMERA_DELAY_NS
        captureToResultMs += ((arrival - captureBoot) / 1e6f - captureToResultMs) * 0.1f
        if (arrival - lastSkewLogNs > 5_000_000_000L) {
            lastSkewLogNs = arrival
            Log.i(TAG, "hands %.1f fps, %s, infer %.0f ms, capture->result %.0f ms (clock %s), capture->display %.0f ms, pose skew %.1f ms, img %dx%d, detect %.0f%% two %.0f%%, lost edge %d / in view %d, swaps %d".format(
                fps, delegateName, latencyMs, captureToResultMs, if (clockAligned) "boot" else "estimated", displayLatencyMs,
                tracking.cameraPoseSkewMs(captureNs), k.width, k.height, detectRate * 100f, twoHandRate * 100f,
                lostAtEdge, lostInView, sideSwaps))
        }
        imageSize = "${k.width}x${k.height}"
        val camPose = tracking.cameraPoseAt(captureNs) ?: return

        val landmarks = result.landmarks()
        val world = result.worldLandmarks()
        val handed = handednessOf(result)
        val palm = settings.palmWidth
        val found = ArrayList<HandObservation>(2)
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
            val label = when (cat?.categoryName()) {
                "Left" -> Handedness.RIGHT
                "Right" -> Handedness.LEFT
                else -> null
            }
            if (!HandLifter.lift(norm, w3, k, palm, liftBuffer)) continue
            var ix = 0f
            var iy = 0f
            for (j in PALM_JOINTS) {
                ix += norm[j * 2]
                iy += norm[j * 2 + 1]
            }
            val rays = Array(HandJoint.COUNT) { j -> k.rayThroughPixel(norm[j * 2] * k.width, norm[j * 2 + 1] * k.height) }
            val worldJoints = Array(HandJoint.COUNT) { j -> camPose.transformPoint(liftBuffer[j]) }
            val root = worldJoints[HandJoint.WRIST]
            val local = Array(HandJoint.COUNT) { j -> worldJoints[j] - root }
            found.add(HandObservation(label, cat?.score() ?: 0.5f, captureNs, captureBoot, arrival, root, local, rays, camPose,
                ix / PALM_JOINTS.size, iy / PALM_JOINTS.size))
        }
        countDetections(found.size)
        if (found.isEmpty()) return

        synchronized(slots) {
            val sides = assign(found, captureBoot)
            for (n in found.indices) {
                val side = sides[n]
                val obs = found[n]
                slots[side.ordinal].push(obs, obs.label?.let { it == side })
            }
            // A confirmed track whose labels keep saying "other side" moves there if it is free.
            for (side in Handedness.entries) {
                val slot = slots[side.ordinal]
                val other = 1 - side.ordinal
                if (slot.hits >= SWAP_MIN_HITS && slot.labelEvidence < -SWAP_EVIDENCE && !slots[other].isActive(captureBoot)) {
                    slots[side.ordinal] = slots[other]
                    slots[other] = slot
                    sideSwaps++
                    Log.i(TAG, "hand track moved ${side.name} -> ${Handedness.entries[other].name} (label evidence %.2f)".format(slot.labelEvidence))
                    break
                }
            }
        }
    }

    private fun assign(found: List<HandObservation>, atBootNs: Long): Array<Handedness> {
        val active = BooleanArray(2) { slots[it].isActive(atBootNs) }
        val predicted = Array(2) { if (active[it]) slots[it].predictedRoot(atBootNs) else Vec3.ZERO }
        return HandAssociation.assign(
            found.map { HandAssociation.Candidate(it.root, it.label, it.score, it.imageX) }, active, predicted,
        )
    }

    private fun countDetections(n: Int) {
        val now = System.nanoTime()
        if (statWindowStart == 0L) statWindowStart = now
        statFrames++
        if (n >= 1) statWithHand++
        if (n >= 2) statTwo++
        if (now - statWindowStart >= 5_000_000_000L) {
            detectRate = statWithHand.toFloat() / statFrames
            twoHandRate = statTwo.toFloat() / statFrames
            statFrames = 0
            statWithHand = 0
            statTwo = 0
            statWindowStart = now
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
        val tau = settings.handPredictionMs / 1000f
        var latency = 0f
        var n = 0
        synchronized(slots) {
            for (hand in hands) {
                val slot = slots[hand.handedness.ordinal]
                slot.evaluate(renderNs, tau, ctx.dt, hand)
                val i = hand.handedness.ordinal
                if (wasTracked[i] && !hand.isTracked) {
                    if (slot.lostAtEdge) lostAtEdge++ else lostInView++
                }
                wasTracked[i] = hand.isTracked
                if (hand.isTracked) {
                    latency += slot.displayLatencyMs
                    n++
                }
            }
        }
        if (n > 0) displayLatencyMs = latency / n
    }

    /**
     * Where a hand is about to leave or just left the camera view: palm center in the image (0..1)
     * and a strength 0..1 (1 = at the edge now). Used for the tracking-zone hint. GL thread.
     */
    fun edgeHints(renderNs: Long, out: MutableList<FloatArray>) {
        out.clear()
        synchronized(slots) {
            for (hand in hands) {
                val slot = slots[hand.handedness.ordinal]
                val edge = HandSlot.edgeDistance(slot.imageX, slot.imageY)
                val strength = if (hand.isTracked) {
                    ((HandSlot.EDGE_MARGIN * 0.8f - edge) / (HandSlot.EDGE_MARGIN * 0.8f)).coerceIn(0f, 1f)
                } else if (slot.lostAtEdge && slot.lostAtNs != 0L) {
                    (1f - (renderNs - slot.lostAtNs) / HINT_AFTER_LOSS_NS.toFloat()).coerceIn(0f, 1f)
                } else 0f
                if (strength > 0f) out.add(floatArrayOf(slot.imageX, slot.imageY, strength))
            }
        }
    }

    companion object {
        private const val TAG = "note8vr.Hands"
        const val MODEL_ASSET = "models/hand_landmarker.task"

        // Palm detection stays strict (no ghost hands); presence/tracking a bit looser so a hand that is
        // already tracked survives motion blur and the image edge instead of dropping out.
        private const val DETECTION_CONFIDENCE = 0.5f
        private const val PRESENCE_CONFIDENCE = 0.4f
        private const val TRACKING_CONFIDENCE = 0.4f

        private val PALM_JOINTS = intArrayOf(HandJoint.WRIST, HandJoint.INDEX_MCP, HandJoint.MIDDLE_MCP, HandJoint.RING_MCP, HandJoint.PINKY_MCP)
        private const val SWAP_MIN_HITS = 8
        private const val SWAP_EVIDENCE = 0.45f
        private const val MAX_PIPELINE_NS = 500_000_000L
        private const val ASSUMED_CAMERA_DELAY_NS = 35_000_000L
        private const val HINT_AFTER_LOSS_NS = 1_500_000_000L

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
