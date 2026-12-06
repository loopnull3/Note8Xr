package dev.note8vr.render

import dev.note8vr.math.Pose
import dev.note8vr.math.Vec3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** Shader/pipeline selector (mirrors DrawKind in scene_renderer.h). */
object DrawKind {
    const val LIT = 1
    const val UNLIT = 2
    const val OES = 3
    const val GRID = 4
    const val SKY = 5
}

/** Built-in meshes (mirrors MeshId in meshes.h). */
object MeshId {
    const val CUBE = 0
    const val QUAD = 1
    const val SPHERE = 2
    const val CYLINDER = 3
    const val RING = 4
}

object DrawFlags {
    const val NO_DEPTH_TEST = 1
    const val NO_DEPTH_WRITE = 2
    const val BLEND = 4
    const val CULL_BACK = 8
    const val ADDITIVE = 16
    const val TRANSPARENT = BLEND or NO_DEPTH_WRITE
    const val OVERLAY = BLEND or NO_DEPTH_WRITE or NO_DEPTH_TEST
}

data class Color(val r: Float, val g: Float, val b: Float, val a: Float = 1f) {
    fun withAlpha(alpha: Float) = Color(r, g, b, alpha)
    fun scaled(s: Float) = Color(r * s, g * s, b * s, a)

    companion object {
        val WHITE = Color(1f, 1f, 1f)
        val BLACK = Color(0f, 0f, 0f)
        val ACCENT = Color(0.55f, 0.72f, 1f)
        fun rgb(hex: Int, a: Float = 1f) =
            Color(((hex shr 16) and 0xff) / 255f, ((hex shr 8) and 0xff) / 255f, (hex and 0xff) / 255f, a)
    }
}

/**
 * Per-frame list of draw records consumed by the native renderer in one JNI
 * call. Layout must match scene_renderer.h (RECORD_FLOATS floats each).
 */
class DrawList(private val capacity: Int = 2048) {
    val buffer: FloatBuffer = ByteBuffer.allocateDirect(capacity * RECORD_FLOATS * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val rec = FloatArray(RECORD_FLOATS)

    var count = 0
        private set

    fun clear() {
        count = 0
    }

    fun add(
        kind: Int,
        mesh: Int,
        pose: Pose,
        scale: Vec3,
        color: Color,
        flags: Int = 0,
        texture: Int = 0,
        uv: FloatArray? = null,
        p0: Float = 0f, p1: Float = 0f, p2: Float = 0f, p3: Float = 0f,
    ) {
        if (count >= capacity) return
        val r = rec
        r[0] = kind.toFloat()
        r[1] = mesh.toFloat()
        r[2] = texture.toFloat()
        r[3] = flags.toFloat()
        r[4] = color.r; r[5] = color.g; r[6] = color.b; r[7] = color.a
        writeModel(r, 8, pose, scale)
        val src = uv ?: DEFAULT_UV
        for (i in 0 until 8) r[24 + i] = src[i]
        r[32] = p0; r[33] = p1; r[34] = p2; r[35] = p3
        buffer.position(count * RECORD_FLOATS)
        buffer.put(r)
        count++
    }

    companion object {
        const val RECORD_FLOATS = 36

        /** Quad corner uvs: BL, BR, TL, TR. */
        val DEFAULT_UV = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)

        /** Column-major T * R * S. */
        fun writeModel(out: FloatArray, o: Int, pose: Pose, s: Vec3) {
            val q = pose.rotation
            val xx = q.x * q.x; val yy = q.y * q.y; val zz = q.z * q.z
            val xy = q.x * q.y; val xz = q.x * q.z; val yz = q.y * q.z
            val wx = q.w * q.x; val wy = q.w * q.y; val wz = q.w * q.z
            out[o + 0] = (1 - 2 * (yy + zz)) * s.x
            out[o + 1] = (2 * (xy + wz)) * s.x
            out[o + 2] = (2 * (xz - wy)) * s.x
            out[o + 3] = 0f
            out[o + 4] = (2 * (xy - wz)) * s.y
            out[o + 5] = (1 - 2 * (xx + zz)) * s.y
            out[o + 6] = (2 * (yz + wx)) * s.y
            out[o + 7] = 0f
            out[o + 8] = (2 * (xz + wy)) * s.z
            out[o + 9] = (2 * (yz - wx)) * s.z
            out[o + 10] = (1 - 2 * (xx + yy)) * s.z
            out[o + 11] = 0f
            out[o + 12] = pose.position.x
            out[o + 13] = pose.position.y
            out[o + 14] = pose.position.z
            out[o + 15] = 1f
        }
    }
}
