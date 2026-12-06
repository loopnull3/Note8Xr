package dev.note8vr.render

import android.content.Context
import java.nio.ByteBuffer
import java.nio.FloatBuffer

/** JNI surface of libnote8vr.so (see app/src/main/cpp/jni_bridge.cc). */
object NativeBridge {
    init {
        // The Cardboard SDK library must be loaded through System.loadLibrary so
        // its JNI methods (used by the QR scanner activity) can be resolved.
        System.loadLibrary("GfxPluginCardboard")
        System.loadLibrary("note8vr")
    }

    // Indices of the array filled by nativeGetInfo (mirrors InfoIndex in vr_app.h).
    const val INFO_EYE_WIDTH = 0
    const val INFO_EYE_HEIGHT = 1
    const val INFO_MSAA = 2
    const val INFO_DEFAULT_VIEWER = 3
    const val INFO_FOV_LEFT = 4
    const val INFO_COUNT = 9

    external fun nativeCreate(context: Context): Long
    external fun nativeDestroy(app: Long)
    external fun nativeOnSurfaceCreated(app: Long)
    external fun nativeOnSurfaceChanged(app: Long, width: Int, height: Int)
    external fun nativeOnPause(app: Long)
    external fun nativeOnResume(app: Long)
    external fun nativeSwitchViewer(app: Long)
    external fun nativeRecenter(app: Long)
    external fun nativeSetRenderOptions(app: Long, renderScale: Float, msaa: Int, predictionNs: Long)

    /** Fills [outPose] with world_from_head (px py pz qx qy qz qw); returns the predicted time or 0. */
    external fun nativeBeginFrame(app: Long, outPose: FloatArray): Long

    external fun nativeDrawFrame(app: Long, headPose: FloatArray, records: FloatBuffer, count: Int, clearRgba: FloatArray)
    external fun nativeGetInfo(app: Long, out: FloatArray)

    /** YUV_420_888 planes to RGBA8888 (optionally 2x downscaled). */
    external fun nativeYuvToRgba(
        y: ByteBuffer, u: ByteBuffer, v: ByteBuffer,
        yRowStride: Int, uvRowStride: Int, uvPixelStride: Int,
        width: Int, height: Int, downscale: Int, out: ByteBuffer,
    ): Boolean
}
