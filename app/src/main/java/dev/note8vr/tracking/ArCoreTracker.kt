package dev.note8vr.tracking

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Range
import android.view.Surface
import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Session
import com.google.ar.core.SharedCamera
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Vec3
import java.util.EnumSet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * ARCore session in Shared Camera mode: ARCore and the app use the same
 * Camera2 device. ARCore gets its own surfaces (GPU texture + tracking
 * stream); the app adds an ImageReader (YUV_420_888, 640x480) whose frames
 * go to hand tracking.
 *
 * Camera configs are tried in order: 60 fps (when asked for and offered),
 * then 30 fps, and only if neither can add the app stream, 30 fps without it.
 */
class ArCoreTracker(private val context: Context) {

    class FrameResult(
        val isNewFrame: Boolean,
        val timestampNs: Long,
        val trackingState: TrackingState,
        val failureReason: TrackingFailureReason,
        /** Physical camera pose in ARCore world. */
        val cameraPose: Pose,
    )

    var imageListener: CameraImageListener? = null
    @Volatile var focusAuto = true
    /** Try a 60 fps camera config first (set before [create]). */
    var prefer60fps = false
    @Volatile var cameraFpsTarget = 30
        private set

    @Volatile var imageIntrinsics: CameraIntrinsics? = null
        private set
    @Volatile var cameraFps = 0f
        private set
    @Volatile var lastError: String? = null
        private set
    @Volatile var hasAppImageStream = true
        private set
    /** "camera 0 · Depth API yes · raw depth yes · ToF no" (camera check). */
    @Volatile var capabilityLine: String? = null
        private set

    val passthrough = PassthroughQuad()
    var cameraTextureId = 0
        private set

    private var session: Session? = null
    private var sharedCamera: SharedCamera? = null
    private var cameraId: String = ""
    private var imageWidth = 640
    private var imageHeight = 480

    private var cameraThread: HandlerThread? = null
    private var handler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null

    @Volatile private var arActive = false
    @Volatile private var resumed = false
    @Volatile private var opening = false
    private var textureReady = false
    private var lastFrameTimestamp = 0L
    private var cameraFrames = 0
    private var cameraFpsWindowStart = 0L
    private var useAppSurface = true
    private var configCandidates: List<CameraConfig> = emptyList()
    private var configIndex = 0

    /** Creates and configures the ARCore session. Throws if ARCore can't run. */
    fun create() {
        val s = Session(context, EnumSet.of(Session.Feature.SHARED_CAMERA))
        fun best(fps: CameraConfig.TargetFps): CameraConfig? {
            val filter = CameraConfigFilter(s)
                .setTargetFps(EnumSet.of(fps))
                .setDepthSensorUsage(EnumSet.of(CameraConfig.DepthSensorUsage.DO_NOT_USE))
                .setFacingDirection(CameraConfig.FacingDirection.BACK)
            // Prefer a 640x480 CPU image and the smallest GPU texture (cheapest passthrough).
            return s.getSupportedCameraConfigs(filter).minByOrNull { c ->
                val img = c.imageSize
                val tex = c.textureSize
                val imgPenalty = if (img.width == 640 && img.height == 480) 0 else 10_000_000
                imgPenalty + tex.width * tex.height
            }
        }
        val c60 = if (prefer60fps) runCatching { best(CameraConfig.TargetFps.TARGET_FPS_60) }.getOrNull() else null
        val c30 = best(CameraConfig.TargetFps.TARGET_FPS_30)
        configCandidates = listOfNotNull(c60, c30)
        configIndex = 0
        Log.i(TAG, "Camera configs: 60 fps ${if (c60 != null) "available" else if (prefer60fps) "not offered" else "not requested"}")
        configCandidates.firstOrNull()?.let { applyConfig(s, it) }
        val config = Config(s).apply {
            updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
            focusMode = if (focusAuto) Config.FocusMode.AUTO else Config.FocusMode.FIXED
            planeFindingMode = Config.PlaneFindingMode.DISABLED
            lightEstimationMode = Config.LightEstimationMode.DISABLED
            depthMode = Config.DepthMode.DISABLED
        }
        s.configure(config)
        capabilityLine = runCatching {
            val depth = s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)
            val raw = s.isDepthModeSupported(Config.DepthMode.RAW_DEPTH_ONLY)
            val tof = s.getSupportedCameraConfigs(
                CameraConfigFilter(s).setDepthSensorUsage(EnumSet.of(CameraConfig.DepthSensorUsage.REQUIRE_AND_USE)),
            ).isNotEmpty()
            "camera ${s.cameraConfig.cameraId} · Depth API ${yn(depth)} · raw depth ${yn(raw)} · ToF ${yn(tof)}"
        }.getOrElse { "capability query failed: ${it.javaClass.simpleName}" }
        Log.i(TAG, "ARCore $capabilityLine")
        if (cameraTextureId != 0) s.setCameraTextureName(cameraTextureId)
        session = s
        sharedCamera = s.sharedCamera
        cameraId = s.cameraConfig.cameraId
        imageWidth = s.cameraConfig.imageSize.width
        imageHeight = s.cameraConfig.imageSize.height
    }

    private fun yn(b: Boolean) = if (b) "yes" else "no"

    /** Selects [c] (session paused). */
    private fun applyConfig(s: Session, c: CameraConfig) {
        s.cameraConfig = c
        cameraId = c.cameraId
        imageWidth = c.imageSize.width
        imageHeight = c.imageSize.height
        cameraFpsTarget = c.fpsRange.upper
        Log.i(TAG, "Camera config: image ${c.imageSize} texture ${c.textureSize} fps ${c.fpsRange}")
    }

    // ---- GL thread -----------------------------------------------------------

    fun onGlSurfaceCreated(textureId: Int) {
        cameraTextureId = textureId
        session?.setCameraTextureName(textureId)
        textureReady = true
        maybeOpenCamera()
    }

    fun onSurfaceChanged(width: Int, height: Int) {
        session?.setDisplayGeometry(Surface.ROTATION_90, width, height)
    }

    /** Runs ARCore for this render frame. Returns null while not running. */
    fun update(): FrameResult? {
        val s = session ?: return null
        if (!arActive) return null
        val frame: Frame = try {
            s.update()
        } catch (t: Throwable) {
            lastError = t.javaClass.simpleName
            return null
        }
        val camera = frame.camera
        val ts = frame.timestamp
        val isNew = ts != lastFrameTimestamp && ts != 0L
        lastFrameTimestamp = ts
        if (isNew && (!passthrough.isValid || frame.hasDisplayGeometryChanged())) {
            updatePassthroughGeometry(frame)
        }
        if (isNew && imageIntrinsics == null) {
            val k = camera.imageIntrinsics
            val f = k.focalLength
            val c = k.principalPoint
            val d = k.imageDimensions
            if (f[0] > 0f && d[0] > 0) imageIntrinsics = CameraIntrinsics(f[0], f[1], c[0], c[1], d[0], d[1])
        }
        val p = camera.pose
        return FrameResult(
            isNewFrame = isNew,
            timestampNs = ts,
            trackingState = camera.trackingState,
            failureReason = camera.trackingFailureReason,
            cameraPose = Pose(Vec3(p.tx(), p.ty(), p.tz()), Quat(p.qx(), p.qy(), p.qz(), p.qw())),
        )
    }

    private fun updatePassthroughGeometry(frame: Frame) {
        val k = frame.camera.imageIntrinsics
        val f = k.focalLength
        val c = k.principalPoint
        val d = k.imageDimensions
        if (f[0] <= 0f || d[0] <= 0) return
        val intr = CameraIntrinsics(f[0], f[1], c[0], c[1], d[0], d[1])
        // Where do the texture corners fall in the (CPU) image? The two streams
        // can have different crops (16:9 texture vs 4:3 image).
        val texCorners = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
        val inImage = FloatArray(8)
        frame.transformCoordinates2d(Coordinates2d.TEXTURE_NORMALIZED, texCorners, Coordinates2d.IMAGE_NORMALIZED, inImage)
        var minX = 1e9f; var maxX = -1e9f; var minY = 1e9f; var maxY = -1e9f
        for (i in 0 until 4) {
            minX = minOf(minX, inImage[i * 2]); maxX = maxOf(maxX, inImage[i * 2])
            minY = minOf(minY, inImage[i * 2 + 1]); maxY = maxOf(maxY, inImage[i * 2 + 1])
        }
        // Quad corners BL, BR, TL, TR in image-normalized coordinates (y down).
        val corners = floatArrayOf(minX, maxY, maxX, maxY, minX, minY, maxX, minY)
        val uv = FloatArray(8)
        frame.transformCoordinates2d(Coordinates2d.IMAGE_NORMALIZED, corners, Coordinates2d.TEXTURE_NORMALIZED, uv)
        passthrough.set(minX, minY, maxX, maxY, intr, uv)
        Log.i(TAG, "Passthrough rect image=[$minX,$minY]-[$maxX,$maxY] uv=${uv.joinToString()}")
    }

    // ---- lifecycle (main thread) ---------------------------------------------

    fun resume() {
        resumed = true
        if (cameraThread == null) {
            cameraThread = HandlerThread("ArCamera").also { it.start() }
            handler = Handler(cameraThread!!.looper)
        }
        maybeOpenCamera()
    }

    fun pause() {
        resumed = false
        arActive = false
        try {
            session?.pause()
        } catch (t: Throwable) {
            Log.w(TAG, "session.pause", t)
        }
        closeCamera()
        cameraThread?.quitSafely()
        cameraThread = null
        handler = null
        lastFrameTimestamp = 0L
    }

    fun destroy() {
        pause()
        session?.close()
        session = null
    }

    private fun maybeOpenCamera() {
        val h = handler ?: return
        if (!resumed || !textureReady || opening || cameraDevice != null || session == null) return
        opening = true
        h.post { openCamera() }
    }

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        val shared = sharedCamera ?: run { opening = false; return }
        try {
            if (useAppSurface) {
                val reader = ImageReader.newInstance(imageWidth, imageHeight, ImageFormat.YUV_420_888, 3)
                reader.setOnImageAvailableListener({ r -> onImage(r) }, handler)
                imageReader = reader
                shared.setAppSurfaces(cameraId, listOf(reader.surface))
            } else {
                shared.setAppSurfaces(cameraId, emptyList())
            }
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val callback = shared.createARDeviceStateCallback(deviceCallback, handler)
            manager.openCamera(cameraId, callback, handler)
        } catch (t: Throwable) {
            Log.e(TAG, "openCamera failed", t)
            lastError = "openCamera: ${t.message}"
            opening = false
        }
    }

    private val deviceCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(device: CameraDevice) {
            cameraDevice = device
            createCaptureSession(device)
        }

        override fun onDisconnected(device: CameraDevice) {
            Log.w(TAG, "camera disconnected")
            device.close()
            cameraDevice = null
            opening = false
        }

        override fun onError(device: CameraDevice, error: Int) {
            Log.e(TAG, "camera error $error")
            lastError = "camera error $error"
            device.close()
            cameraDevice = null
            opening = false
        }
    }

    private fun createCaptureSession(device: CameraDevice) {
        val shared = sharedCamera ?: return
        try {
            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
            val surfaces = ArrayList(shared.arCoreSurfaces)
            imageReader?.surface?.let { if (useAppSurface) surfaces.add(it) }
            for (s in surfaces) builder.addTarget(s)
            // Fixed frame rate: exposure stays at most one frame long (less motion blur on hands),
            // and the rate does not drop in dim light.
            builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(cameraFpsTarget, cameraFpsTarget))
            val request = builder.build()
            val callback = shared.createARSessionStateCallback(object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    try {
                        session.setRepeatingRequest(request, null, handler)
                    } catch (t: Throwable) {
                        Log.e(TAG, "setRepeatingRequest", t)
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    Log.e(TAG, "capture session configure failed (appSurface=$useAppSurface, ${cameraFpsTarget} fps)")
                    val s = this@ArCoreTracker.session
                    if (useAppSurface && s != null && configIndex + 1 < configCandidates.size) {
                        // e.g. 60 fps + app stream is too much for this camera: try the next config (30 fps).
                        configIndex++
                        closeCameraOnThread()
                        try {
                            applyConfig(s, configCandidates[configIndex])
                        } catch (t: Throwable) {
                            Log.e(TAG, "camera config fallback", t)
                        }
                        opening = true
                        handler?.post { openCamera() }
                    } else if (useAppSurface) {
                        // Some devices can't add a third stream: retry without the app ImageReader.
                        useAppSurface = false
                        hasAppImageStream = false
                        closeCameraOnThread()
                        opening = true
                        handler?.post { openCamera() }
                    } else {
                        lastError = "capture session configure failed"
                        opening = false
                    }
                }

                override fun onActive(session: CameraCaptureSession) {
                    if (!arActive && resumed) {
                        try {
                            this@ArCoreTracker.session?.resume()
                            arActive = true
                            lastError = null
                            Log.i(TAG, "ARCore resumed (app image stream: $useAppSurface)")
                        } catch (t: Throwable) {
                            Log.e(TAG, "ARCore resume failed", t)
                            lastError = "resume: ${t.javaClass.simpleName}"
                        }
                    }
                    opening = false
                }
            }, handler)
            device.createCaptureSession(surfaces, callback, handler)
        } catch (t: Throwable) {
            Log.e(TAG, "createCaptureSession", t)
            lastError = "capture: ${t.message}"
            opening = false
        }
    }

    private fun onImage(reader: ImageReader) {
        val image = try { reader.acquireLatestImage() } catch (t: Throwable) { null } ?: return
        try {
            val now = System.nanoTime()
            if (cameraFpsWindowStart == 0L) cameraFpsWindowStart = now
            cameraFrames++
            if (now - cameraFpsWindowStart >= 1_000_000_000L) {
                cameraFps = cameraFrames * 1e9f / (now - cameraFpsWindowStart)
                cameraFrames = 0
                cameraFpsWindowStart = now
            }
            imageListener?.onCameraImage(image, image.timestamp, imageIntrinsics)
        } catch (t: Throwable) {
            Log.e(TAG, "image listener", t)
        } finally {
            image.close()
        }
    }

    private fun closeCamera() {
        val h = handler
        if (h == null) {
            closeCameraOnThread()
            return
        }
        val latch = CountDownLatch(1)
        h.post {
            closeCameraOnThread()
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
    }

    private fun closeCameraOnThread() {
        try { captureSession?.close() } catch (_: Throwable) {}
        captureSession = null
        try { cameraDevice?.close() } catch (_: Throwable) {}
        cameraDevice = null
        try { imageReader?.close() } catch (_: Throwable) {}
        imageReader = null
        opening = false
    }

    companion object {
        private const val TAG = "note8vr.ArCore"
    }
}
