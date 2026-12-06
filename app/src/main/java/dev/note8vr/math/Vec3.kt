package dev.note8vr.math

import kotlin.math.sqrt

/** Immutable 3D vector (meters in world space). */
data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    operator fun div(s: Float) = Vec3(x / s, y / s, z / s)
    operator fun unaryMinus() = Vec3(-x, -y, -z)

    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)

    /** Component-wise product. */
    fun mul(o: Vec3) = Vec3(x * o.x, y * o.y, z * o.z)

    fun lengthSq() = x * x + y * y + z * z
    fun length() = sqrt(lengthSq())
    fun distanceTo(o: Vec3) = (this - o).length()

    fun normalized(): Vec3 {
        val l = length()
        return if (l > 1e-8f) Vec3(x / l, y / l, z / l) else ZERO
    }

    /** Same vector with y = 0. */
    fun flat() = Vec3(x, 0f, z)

    fun isFinite() = x.isFinite() && y.isFinite() && z.isFinite()

    override fun toString() = "(%.3f, %.3f, %.3f)".format(x, y, z)

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val ONE = Vec3(1f, 1f, 1f)
        val UP = Vec3(0f, 1f, 0f)
        val RIGHT = Vec3(1f, 0f, 0f)
        val FORWARD = Vec3(0f, 0f, -1f)

        fun lerp(a: Vec3, b: Vec3, t: Float) = Vec3(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t)
        fun of(a: FloatArray, offset: Int = 0) = Vec3(a[offset], a[offset + 1], a[offset + 2])
        fun uniform(s: Float) = Vec3(s, s, s)
    }
}
