package dev.note8vr.tracking

import android.media.Image
import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Vec3
import dev.note8vr.render.DrawFlags
import dev.note8vr.render.DrawKind
import dev.note8vr.render.DrawList
import dev.note8vr.render.MeshId
import dev.note8vr.render.Color

/** Pinhole intrinsics in pixels for an image of [width] x [height]. */
data class CameraIntrinsics(val fx: Float, val fy: Float, val cx: Float, val cy: Float, val width: Int, val height: Int) {
    /** Direction (camera GL frame: x right, y up, -z forward) through pixel (px, py), not normalized, z = -1. */
    fun rayThroughPixel(px: Float, py: Float) = Vec3((px - cx) / fx, -(py - cy) / fy, -1f)

    fun scaledTo(w: Int, h: Int): CameraIntrinsics {
        val sx = w.toFloat() / width
        val sy = h.toFloat() / height
        return CameraIntrinsics(fx * sx, fy * sy, cx * sx, cy * sy, w, h)
    }
}

/**
 * Receives camera images for hand tracking. Called on the camera thread; the
 * image is closed right after the call returns, so copy what you need.
 * [timestampNs] is the sensor timestamp, comparable with
 * [TrackingManager.cameraPoseAt].
 */
fun interface CameraImageListener {
    fun onCameraImage(image: Image, timestampNs: Long, intrinsics: CameraIntrinsics?)
}

/** Thread-safe ring buffer of timestamped poses. */
class PoseHistory(private val capacity: Int = 90) {
    private val stamps = LongArray(capacity)
    private val poses = arrayOfNulls<Pose>(capacity)
    private var next = 0
    private var size = 0

    @Synchronized
    fun add(timestampNs: Long, pose: Pose) {
        stamps[next] = timestampNs
        poses[next] = pose
        next = (next + 1) % capacity
        if (size < capacity) size++
    }

    /** Pose with the closest timestamp (within [toleranceNs]), interpolated when bracketed. */
    @Synchronized
    fun lookup(timestampNs: Long, toleranceNs: Long = 60_000_000L): Pose? {
        var before = -1
        var after = -1
        for (i in 0 until size) {
            val idx = (next - 1 - i + capacity) % capacity
            val t = stamps[idx]
            if (t <= timestampNs) {
                if (before < 0 || t > stamps[before]) before = idx
            } else {
                if (after < 0 || t < stamps[after]) after = idx
            }
        }
        if (before >= 0 && after >= 0) {
            val t0 = stamps[before]
            val t1 = stamps[after]
            val a = if (t1 > t0) ((timestampNs - t0).toFloat() / (t1 - t0)) else 0f
            return Pose.lerp(poses[before]!!, poses[after]!!, a)
        }
        val best = if (before >= 0) before else after
        if (best < 0) return null
        return if (kotlin.math.abs(stamps[best] - timestampNs) <= toleranceNs) poses[best] else null
    }

    @Synchronized
    fun latest(): Pose? = if (size == 0) null else poses[(next - 1 + capacity) % capacity]

    /** Timestamp of the newest entry, or 0 when empty. */
    @Synchronized
    fun latestTimestamp(): Long = if (size == 0) 0L else stamps[(next - 1 + capacity) % capacity]

    @Synchronized
    fun clear() {
        size = 0
        next = 0
    }
}

/**
 * A camera image rendered as a world-locked quad in front of the camera
 * pose it was captured from (so it stays registered while the head moves).
 */
class PassthroughQuad {
    /** Quad center/size in the camera frame at unit depth (z = -1). */
    private var centerX = 0f
    private var centerY = 0f
    private var width = 1f
    private var height = 1f
    /** Texture coordinates of the quad corners BL, BR, TL, TR. */
    val uv = FloatArray(8)
    var isValid = false
        private set

    /**
     * Sets the geometry from the image-normalized rectangle (x right, y down,
     * 0..1) covered by the texture, the intrinsics of that image and the uv of
     * each corner.
     */
    fun set(minX: Float, minY: Float, maxX: Float, maxY: Float, k: CameraIntrinsics, cornerUv: FloatArray) {
        val bl = k.rayThroughPixel(minX * k.width, maxY * k.height)
        val tr = k.rayThroughPixel(maxX * k.width, minY * k.height)
        centerX = (bl.x + tr.x) * 0.5f
        centerY = (bl.y + tr.y) * 0.5f
        width = kotlin.math.abs(tr.x - bl.x)
        height = kotlin.math.abs(tr.y - bl.y)
        System.arraycopy(cornerUv, 0, uv, 0, 8)
        isValid = width > 0f && height > 0f
    }

    fun draw(list: DrawList, cameraRender: Pose, texture: Int, depth: Float, opacity: Float) {
        if (!isValid || texture == 0) return
        val local = Pose(Vec3(centerX * depth, centerY * depth, -depth), Quat.IDENTITY)
        val pose = cameraRender * local
        val flags = DrawFlags.NO_DEPTH_TEST or DrawFlags.NO_DEPTH_WRITE or (if (opacity < 0.999f) DrawFlags.BLEND else 0)
        list.add(
            DrawKind.OES, MeshId.QUAD, pose, Vec3(width * depth, height * depth, 1f),
            Color(1f, 1f, 1f, opacity), flags, texture, uv,
        )
    }
}
