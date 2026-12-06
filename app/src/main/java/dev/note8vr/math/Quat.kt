package dev.note8vr.math

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Unit quaternion (x, y, z, w). Rotations follow the right-hand rule, -Z is forward. */
data class Quat(val x: Float, val y: Float, val z: Float, val w: Float) {

    operator fun times(b: Quat) = Quat(
        w * b.x + x * b.w + y * b.z - z * b.y,
        w * b.y - x * b.z + y * b.w + z * b.x,
        w * b.z + x * b.y - y * b.x + z * b.w,
        w * b.w - x * b.x - y * b.y - z * b.z,
    )

    fun conjugate() = Quat(-x, -y, -z, w)

    fun normalized(): Quat {
        val n = sqrt(x * x + y * y + z * z + w * w)
        return if (n < 1e-8f) IDENTITY else Quat(x / n, y / n, z / n, w / n)
    }

    fun rotate(v: Vec3): Vec3 {
        // t = 2 * (q x v); v' = v + w * t + q x t
        val tx = 2f * (y * v.z - z * v.y)
        val ty = 2f * (z * v.x - x * v.z)
        val tz = 2f * (x * v.y - y * v.x)
        return Vec3(
            v.x + w * tx + (y * tz - z * ty),
            v.y + w * ty + (z * tx - x * tz),
            v.z + w * tz + (x * ty - y * tx),
        )
    }

    val forward: Vec3 get() = rotate(Vec3.FORWARD)
    val up: Vec3 get() = rotate(Vec3.UP)
    val right: Vec3 get() = rotate(Vec3.RIGHT)

    /** Heading around +Y in radians (0 = looking down -Z, positive = turned left). */
    fun yaw(): Float {
        val f = forward
        val flatLen = sqrt(f.x * f.x + f.z * f.z)
        if (flatLen > 0.2f) return atan2(-f.x, -f.z)
        // Looking straight up/down: use the up vector (or its opposite) instead.
        val u = up
        return if (f.y < 0f) atan2(-u.x, -u.z) else atan2(u.x, u.z)
    }

    /** Only the yaw part of this rotation. */
    fun yawOnly() = fromYaw(yaw())

    fun angleTo(o: Quat): Float {
        val d = abs(x * o.x + y * o.y + z * o.z + w * o.w).coerceAtMost(1f)
        return 2f * acos(d)
    }

    fun isFinite() = x.isFinite() && y.isFinite() && z.isFinite() && w.isFinite()

    companion object {
        val IDENTITY = Quat(0f, 0f, 0f, 1f)

        fun axisAngle(axis: Vec3, angle: Float): Quat {
            val a = axis.normalized()
            val s = sin(angle * 0.5f)
            return Quat(a.x * s, a.y * s, a.z * s, cos(angle * 0.5f))
        }

        fun fromYaw(yaw: Float) = Quat(0f, sin(yaw * 0.5f), 0f, cos(yaw * 0.5f))

        fun of(a: FloatArray, offset: Int = 0) = Quat(a[offset], a[offset + 1], a[offset + 2], a[offset + 3])

        /** Rotation whose -Z axis points along [forward] and +Y is as close to [up] as possible. */
        fun lookRotation(forward: Vec3, up: Vec3 = Vec3.UP): Quat {
            val zAxis = (-forward).normalized()
            if (zAxis == Vec3.ZERO) return IDENTITY
            var xAxis = (up cross zAxis).normalized()
            if (xAxis == Vec3.ZERO) xAxis = (Vec3.FORWARD cross zAxis).normalized()
            if (xAxis == Vec3.ZERO) xAxis = Vec3.RIGHT
            val yAxis = zAxis cross xAxis
            return fromBasis(xAxis, yAxis, zAxis)
        }

        /** Quaternion from the columns of a rotation matrix. */
        fun fromBasis(xa: Vec3, ya: Vec3, za: Vec3): Quat {
            val m00 = xa.x; val m01 = ya.x; val m02 = za.x
            val m10 = xa.y; val m11 = ya.y; val m12 = za.y
            val m20 = xa.z; val m21 = ya.z; val m22 = za.z
            val trace = m00 + m11 + m22
            return if (trace > 0f) {
                val s = sqrt(trace + 1f) * 2f
                Quat((m21 - m12) / s, (m02 - m20) / s, (m10 - m01) / s, 0.25f * s)
            } else if (m00 > m11 && m00 > m22) {
                val s = sqrt(1f + m00 - m11 - m22) * 2f
                Quat(0.25f * s, (m01 + m10) / s, (m02 + m20) / s, (m21 - m12) / s)
            } else if (m11 > m22) {
                val s = sqrt(1f + m11 - m00 - m22) * 2f
                Quat((m01 + m10) / s, 0.25f * s, (m12 + m21) / s, (m02 - m20) / s)
            } else {
                val s = sqrt(1f + m22 - m00 - m11) * 2f
                Quat((m02 + m20) / s, (m12 + m21) / s, 0.25f * s, (m10 - m01) / s)
            }.normalized()
        }

        /** Shortest-arc rotation taking direction [from] to direction [to]. */
        fun fromTo(from: Vec3, to: Vec3): Quat {
            val a = from.normalized()
            val b = to.normalized()
            val d = a dot b
            if (d > 0.99999f) return IDENTITY
            if (d < -0.99999f) {
                var axis = Vec3.RIGHT cross a
                if (axis.lengthSq() < 1e-6f) axis = Vec3.UP cross a
                return axisAngle(axis, Math.PI.toFloat())
            }
            val c = a cross b
            return Quat(c.x, c.y, c.z, 1f + d).normalized()
        }

        fun slerp(a: Quat, b0: Quat, t: Float): Quat {
            var b = b0
            var d = a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w
            if (d < 0f) {
                b = Quat(-b.x, -b.y, -b.z, -b.w)
                d = -d
            }
            if (d > 0.9995f) {
                return Quat(
                    a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t,
                    a.z + (b.z - a.z) * t, a.w + (b.w - a.w) * t,
                ).normalized()
            }
            val theta = acos(d)
            val s = sin(theta)
            val wa = sin((1f - t) * theta) / s
            val wb = sin(t * theta) / s
            return Quat(a.x * wa + b.x * wb, a.y * wa + b.y * wb, a.z * wa + b.z * wb, a.w * wa + b.w * wb)
        }
    }
}
