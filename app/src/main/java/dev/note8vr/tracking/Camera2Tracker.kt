package dev.note8vr.tracking

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Fallback when ARCore is unavailable: plain Camera2 with a SurfaceTexture
 * (passthrough) and a YUV ImageReader (hand tracking). Head tracking is
 * 3DoF in this mode.
 */
class Camera2Tracker(private val context: Context) {
    var imageListener: CameraImageListener? = null

    @Volatile var cameraFps = 0f
        private set
    @Volatile var lastError: String? = null
        private set
    @Volatile var isRunning = false
        private set
    /** Rotation (rad) about the camera's z axis that brings the sensor image upright in landscape. */
    var sensorRoll = 0f
        private set
    /** Offset added to sensor timestamps to express them in CLOCK_BOOTTIME. */
    var timestampToBootNs = 0L
        private set

    val passthrough = PassthroughQuad()
    var textureId = 0
        private set
    @Volatile var imageIntrinsics: CameraIntrinsics? = null
        private set
    private var textureIntrinsics: CameraIntrinsics? = null

    private var surfaceTexture: SurfaceTexture? = null
    private val frameAvailable = AtomicBoolean(false)
    private val stMatrix = FloatArray(16)

    private var cameraThread: HandlerThread? = null
    private var handler: Handler? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var previewSurface: Surface? = null
    @Volatile private var resumed = false
    @Volatile private var opening = false
    private var frames = 0
    private var fpsWindow = 0L

    var imageSize = Size(640, 480)
    private var textureSize = Size(1280, 720)

    // ---- GL thread -------------------------------------------------------------

    fun onGlSurfaceCreated(texture: Int) {
        textureId = texture
        surfaceTexture?.release()
        surfaceTexture = SurfaceTexture(texture).also {
            it.setDefaultBufferSize(textureSize.width, textureSize.height)
            it.setOnFrameAvailableListener { frameAvailable.set(true) }
        }
        // The capture session must target the new surface.
        if (resumed) {
            handler?.post {
                closeOnThread()
                openCamera()
            }
        }
    }

    /** Latches the newest camera frame into the texture. Returns true if a new frame arrived. */
    fun update(): Boolean {
        val st = surfaceTexture ?: return false
        if (!frameAvailable.getAndSet(false)) return false
        try {
            st.updateTexImage()
        } catch (t: Throwable) {
            return false
        }
        if (!passthrough.isValid) {
            st.getTransformMatrix(stMatrix)
            val k = textureIntrinsics ?: return true
            val uv = FloatArray(8)
            // Standard GL tex coords of the corners (BL, BR, TL, TR) through the SurfaceTexture transform.
            val corners = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
            for (i in 0 until 4) {
                val s = corners[i * 2]
                val t = corners[i * 2 + 1]
                uv[i * 2] = stMatrix[0] * s + stMatrix[4] * t + stMatrix[12]
                uv[i * 2 + 1] = stMatrix[1] * s + stMatrix[5] * t + stMatrix[13]
            }
            passthrough.set(0f, 0f, 1f, 1f, k, uv)
        }
        return true
    }

    // ---- lifecycle (main thread) -------------------------------------------------

    fun resume() {
        resumed = true
        if (cameraThread == null) {
            cameraThread = HandlerThread("Camera2").also { it.start() }
            handler = Handler(cameraThread!!.looper)
        }
        if (!opening && device == null) {
            opening = true
            handler?.post { openCamera() }
        }
    }

    fun pause() {
        resumed = false
        val h = handler
        if (h != null) {
            val latch = CountDownLatch(1)
            h.post { closeOnThread(); latch.countDown() }
            latch.await(2, TimeUnit.SECONDS)
        }
        cameraThread?.quitSafely()
        cameraThread = null
        handler = null
        isRunning = false
    }

    fun destroy() {
        pause()
        surfaceTexture?.release()
        surfaceTexture = null
    }

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        val st = surfaceTexture
        if (st == null || !resumed) {
            opening = false
            return
        }
        try {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = manager.cameraIdList.firstOrNull {
                manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_BACK
            } ?: throw IllegalStateException("no back camera")
            val ch = manager.getCameraCharacteristics(id)
            val orientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            sensorRoll = Math.toRadians((orientation - 90).toDouble()).toFloat()
            val source = ch.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)
            timestampToBootNs = if (source == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME) 0L
            else SystemClock.elapsedRealtimeNanos() - System.nanoTime()

            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val yuvSizes = map?.getOutputSizes(ImageFormat.YUV_420_888) ?: emptyArray()
            imageSize = yuvSizes.minByOrNull { kotlin.math.abs(it.width * it.height - 640 * 480) + (if (it.width * 3 == it.height * 4) 0 else 100000) }
                ?: Size(640, 480)
            val texSizes = map?.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()
            textureSize = texSizes.minByOrNull { kotlin.math.abs(it.width * it.height - 1280 * 720) } ?: Size(1280, 720)
            st.setDefaultBufferSize(textureSize.width, textureSize.height)

            // Intrinsics from the lens focal length and the physical sensor size.
            val focal = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 4.2f
            val sensor = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            val sensorW = sensor?.width ?: 5.6f
            textureIntrinsics = intrinsicsFor(textureSize, focal, sensorW)
            imageIntrinsics = intrinsicsFor(imageSize, focal, sensorW)
            passthroughInvalidate()

            val r = ImageReader.newInstance(imageSize.width, imageSize.height, ImageFormat.YUV_420_888, 3)
            r.setOnImageAvailableListener({ onImage(it) }, handler)
            reader = r
            previewSurface = Surface(st)
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    device = d
                    startSession(d)
                }

                override fun onDisconnected(d: CameraDevice) {
                    d.close(); device = null; opening = false; isRunning = false
                }

                override fun onError(d: CameraDevice, error: Int) {
                    lastError = "camera error $error"
                    d.close(); device = null; opening = false; isRunning = false
                }
            }, handler)
        } catch (t: Throwable) {
            Log.e(TAG, "openCamera", t)
            lastError = t.message
            opening = false
        }
    }

    private fun intrinsicsFor(size: Size, focalMm: Float, sensorWidthMm: Float): CameraIntrinsics {
        val fx = focalMm / sensorWidthMm * size.width
        return CameraIntrinsics(fx, fx, size.width / 2f, size.height / 2f, size.width, size.height)
    }

    private fun passthroughInvalidate() {
        // Recomputed on the next GL update with the new intrinsics.
        passthrough.set(0f, 0f, 0f, 0f, CameraIntrinsics(1f, 1f, 0f, 0f, 1, 1), FloatArray(8))
    }

    private fun startSession(d: CameraDevice) {
        val preview = previewSurface ?: return
        val img = reader?.surface ?: return
        try {
            val builder = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            builder.addTarget(preview)
            builder.addTarget(img)
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(30, 30))
            @Suppress("DEPRECATION")
            d.createCaptureSession(listOf(preview, img), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    try {
                        s.setRepeatingRequest(builder.build(), null, handler)
                        isRunning = true
                        lastError = null
                    } catch (t: Throwable) {
                        lastError = t.message
                    }
                    opening = false
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    lastError = "configure failed"
                    opening = false
                }
            }, handler)
        } catch (t: Throwable) {
            Log.e(TAG, "startSession", t)
            lastError = t.message
            opening = false
        }
    }

    private fun onImage(r: ImageReader) {
        val image = try { r.acquireLatestImage() } catch (t: Throwable) { null } ?: return
        try {
            val now = System.nanoTime()
            if (fpsWindow == 0L) fpsWindow = now
            frames++
            if (now - fpsWindow >= 1_000_000_000L) {
                cameraFps = frames * 1e9f / (now - fpsWindow)
                frames = 0
                fpsWindow = now
            }
            imageListener?.onCameraImage(image, image.timestamp + timestampToBootNs, imageIntrinsics)
        } catch (t: Throwable) {
            Log.e(TAG, "image listener", t)
        } finally {
            image.close()
        }
    }

    private fun closeOnThread() {
        try { session?.close() } catch (_: Throwable) {}
        session = null
        try { device?.close() } catch (_: Throwable) {}
        device = null
        try { reader?.close() } catch (_: Throwable) {}
        reader = null
        previewSurface?.release()
        previewSurface = null
        opening = false
        isRunning = false
    }

    companion object {
        private const val TAG = "note8vr.Camera2"
    }
}
