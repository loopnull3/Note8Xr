package dev.note8vr.tracking

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.util.Log
import com.google.ar.core.ArCoreApk
import com.google.ar.core.TrackingState
import dev.note8vr.AppSettings
import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Vec3
import dev.note8vr.render.DrawList
import dev.note8vr.xr.FrameContext

/**
 * Chooses the tracking backend and produces the render head pose:
 *  - ARCORE: 6DoF (Cardboard rotation + ARCore position) + Shared Camera.
 *  - CAMERA2: 3DoF, camera only for passthrough/hands.
 *  - NONE: 3DoF without camera (no permission / no camera).
 */
class TrackingManager(private val context: Context, private val settings: AppSettings) {
    enum class Mode { UNDECIDED, ARCORE, CAMERA2, NONE }

    @Volatile var mode = Mode.UNDECIDED
        private set
    @Volatile var statusText = "starting"
        private set
    @Volatile var isSixDof = false
        private set

    val fusion = HeadPoseFusion()
    /** Physical camera poses in render world, keyed by sensor timestamp. */
    val cameraPoses = PoseHistory()
    /** Head poses in render world keyed by CLOCK_BOOTTIME (3DoF camera mapping). */
    private val headPoses = PoseHistory(120)

    private var arCore: ArCoreTracker? = null
    private var camera2: Camera2Tracker? = null
    private var installRequested = false
    private var oesTexture = 0
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var lastCameraRender: Pose? = null

    /** Set by the hand tracker (stage 3); forwarded to whichever backend runs. */
    var imageListener: CameraImageListener? = null
        set(value) {
            field = value
            arCore?.imageListener = value
            camera2?.imageListener = value
        }

    val cameraFps: Float get() = arCore?.cameraFps ?: camera2?.cameraFps ?: 0f
    /** Render-world pose of the physical camera for the latest frame (GL thread). */
    val latestCameraPose: Pose? get() = lastCameraRender
    /** Frame rate the camera was asked for (30 or 60). */
    val cameraFpsTarget: Int get() = arCore?.cameraFpsTarget ?: camera2?.fpsTarget ?: 0
    val imageIntrinsics: CameraIntrinsics? get() = arCore?.imageIntrinsics ?: camera2?.imageIntrinsics
    /** True when hands come from the ultra-wide camera (3DoF). */
    @Volatile var usingWideCamera = false
        private set
    /** ARCore camera and depth support, once ARCore has started (camera check). */
    val arCoreCapability: String?
        get() = arCore?.capabilityLine ?: if (mode == Mode.CAMERA2 || mode == Mode.NONE) "not running (${statusText})" else null
    /** Camera the hands are tracked on ("main", "ultra-wide 104°", ...). */
    val handCameraLabel: String get() = camera2?.cameraLabel ?: if (arCore != null) "main" else "-"

    init {
        applySettings()
        settings.addListener { applySettings() }
    }

    private fun applySettings() {
        fusion.cameraToHeadOffset = Vec3(settings.camOffsetX, settings.camOffsetY, settings.camOffsetZ)
        fusion.eyeHeight = settings.eyeHeight
        fusion.predictionScale = if (settings.positionPrediction) 1f else 0f
    }

    // ---- lifecycle (main thread) -----------------------------------------------

    fun resume(activity: Activity) {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            statusText = "no camera permission (3DoF)"
            if (mode == Mode.UNDECIDED) mode = Mode.NONE
            return
        }
        if (mode == Mode.UNDECIDED || mode == Mode.NONE) decideMode(activity)
        when (mode) {
            Mode.ARCORE -> arCore?.resume()
            Mode.CAMERA2 -> camera2?.resume()
            else -> Unit
        }
    }

    fun pause() {
        arCore?.pause()
        camera2?.pause()
    }

    fun destroy() {
        arCore?.destroy()
        camera2?.destroy()
    }

    private fun decideMode(activity: Activity) {
        // The ultra-wide setting only wins over ARCore when the phone really exposes an ultra-wide camera
        // to apps; otherwise it would cost 6DoF for nothing.
        val wide = settings.wideHandCamera && Camera2Tracker.hasWiderBackCamera(context)
        if (settings.wideHandCamera && !wide) Log.i(TAG, "ultra-wide hand camera requested but not exposed: keeping ARCore")
        usingWideCamera = wide
        if (settings.useArCore && !wide) {
            try {
                when (ArCoreApk.getInstance().requestInstall(activity, !installRequested)) {
                    ArCoreApk.InstallStatus.INSTALL_REQUESTED -> {
                        installRequested = true
                        statusText = "installing ARCore"
                        mode = Mode.UNDECIDED
                        return
                    }
                    ArCoreApk.InstallStatus.INSTALLED -> Unit
                    else -> Unit
                }
                val tracker = ArCoreTracker(context)
                tracker.focusAuto = settings.autoFocus
                tracker.prefer60fps = settings.camera60fps
                tracker.create()
                tracker.imageListener = imageListener
                if (oesTexture != 0) tracker.onGlSurfaceCreated(oesTexture)
                if (surfaceWidth > 0) tracker.onSurfaceChanged(surfaceWidth, surfaceHeight)
                arCore = tracker
                mode = Mode.ARCORE
                statusText = "ARCore starting"
                Log.i(TAG, "Using ARCore 6DoF")
                return
            } catch (t: Throwable) {
                Log.w(TAG, "ARCore unavailable, falling back to 3DoF", t)
                statusText = "ARCore unavailable: ${t.javaClass.simpleName}"
            }
        }
        val c2 = Camera2Tracker(context, preferWide = wide, prefer60fps = settings.camera60fps)
        c2.imageListener = imageListener
        if (oesTexture != 0) c2.onGlSurfaceCreated(oesTexture)
        camera2 = c2
        mode = Mode.CAMERA2
        if (!settings.useArCore) statusText = "3DoF (ARCore disabled)"
    }

    // ---- GL thread -------------------------------------------------------------

    fun onGlSurfaceCreated() {
        oesTexture = createOesTexture()
        arCore?.onGlSurfaceCreated(oesTexture)
        camera2?.onGlSurfaceCreated(oesTexture)
    }

    fun onSurfaceChanged(width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
        arCore?.onSurfaceChanged(width, height)
    }

    /**
     * Updates tracking for this frame and returns the render head pose.
     * @param cardboardHead Cardboard pose (rotation + neck model position)
     * @param angularSpeed head angular speed (rad/s)
     */
    fun update(ctx: FrameContext, cardboardHead: Pose, angularSpeed: Float): Pose {
        var sixDof = false
        when (mode) {
            Mode.ARCORE -> {
                val ar = arCore
                val r = ar?.update()
                if (r != null) {
                    if (r.trackingState == TrackingState.TRACKING) {
                        if (r.isNewFrame) {
                            fusion.onArFrame(r.cameraPose, r.timestampNs, ctx.predictedTimeNs - settingsPredictionNs(),
                                cardboardHead.rotation, angularSpeed, ctx.dt)
                            val camRender = fusion.arToRender(r.cameraPose)
                            cameraPoses.add(r.timestampNs, camRender)
                            lastCameraRender = camRender
                        }
                        sixDof = true
                        statusText = "ARCore tracking"
                    } else {
                        if (r.isNewFrame) fusion.onTrackingLost()
                        statusText = "ARCore ${r.trackingState.name.lowercase()} (${r.failureReason.name.lowercase()})"
                    }
                } else if (ar?.lastError != null) {
                    statusText = "ARCore error: ${ar.lastError}"
                }
            }
            Mode.CAMERA2 -> {
                val c2 = camera2
                c2?.update()
                statusText = when {
                    c2?.lastError != null -> "3DoF (camera error: ${c2.lastError})"
                    c2?.isRunning == true -> when {
                        usingWideCamera -> "3DoF (${c2.cameraLabel} hand camera)"
                        settings.useArCore -> "3DoF (ARCore unavailable)"
                        else -> "3DoF (ARCore off)"
                    }
                    else -> "3DoF (camera starting)"
                }
            }
            else -> Unit
        }
        val head = fusion.headPose(cardboardHead, ctx.predictedTimeNs, sixDof || (mode == Mode.ARCORE && fusion.hasPosition))
        isSixDof = sixDof
        headPoses.add(ctx.predictedTimeNs, head)
        if (mode == Mode.CAMERA2) {
            lastCameraRender = head * cameraFromHeadPose()
        }
        return head
    }

    /** Physical camera pose relative to the head (inverse of the configured extrinsic offset). */
    private fun cameraFromHeadPose(): Pose {
        val roll = camera2?.sensorRoll ?: 0f
        val headInCamera = fusion.cameraToHeadOffset
        val camRot = Quat.axisAngle(Vec3(0f, 0f, 1f), roll)
        // head = cam * T(offset)  =>  cam = head * T(-offset), then sensor roll.
        return Pose(-headInCamera, Quat.IDENTITY) * Pose(Vec3.ZERO, camRot)
    }

    private fun settingsPredictionNs() = (settings.predictionMs * 1e6f).toLong()

    /**
     * Age of [timestampNs] relative to the newest tracked camera pose in ms
     * (diagnostic: large values mean the image and pose clocks differ).
     */
    fun cameraPoseSkewMs(timestampNs: Long): Float {
        val latest = if (mode == Mode.ARCORE) cameraPoses.latestTimestamp() else headPoses.latestTimestamp()
        return if (latest == 0L) Float.NaN else (latest - timestampNs) / 1e6f
    }

    /** Render-world pose of the physical camera when [timestampNs] (sensor clock) was captured. */
    fun cameraPoseAt(timestampNs: Long): Pose? = when (mode) {
        Mode.ARCORE -> cameraPoses.lookup(timestampNs) ?: cameraPoses.latest()
        Mode.CAMERA2 -> (headPoses.lookup(timestampNs, 100_000_000L) ?: headPoses.latest())?.let { it * cameraFromHeadPose() }
        else -> null
    }

    /** Draws the camera feed (see [dev.note8vr.xr.SpatialEnvironment.passthroughDrawer]). */
    fun drawPassthrough(list: DrawList, ctx: FrameContext, opacity: Float): Boolean {
        val pose = lastCameraRender ?: return false
        val depth = settings.passthroughDepth
        return when (mode) {
            Mode.ARCORE -> {
                val ar = arCore ?: return false
                if (!ar.passthrough.isValid) return false
                ar.passthrough.draw(list, pose, ar.cameraTextureId, depth, opacity)
                true
            }
            Mode.CAMERA2 -> {
                val c2 = camera2 ?: return false
                if (!c2.passthrough.isValid || !c2.isRunning) return false
                c2.passthrough.draw(list, pose, c2.textureId, depth, opacity)
                true
            }
            else -> false
        }
    }

    fun recenter() {
        fusion.requestRecenter()
        cameraPoses.clear()
    }

    private fun createOesTexture(): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, ids[0])
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        return ids[0]
    }

    companion object {
        private const val TAG = "note8vr.Tracking"
    }
}
