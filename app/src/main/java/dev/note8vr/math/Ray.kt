package dev.note8vr.math

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A ray with a normalized direction. */
data class Ray(val origin: Vec3, val direction: Vec3) {

    fun at(t: Float) = origin + direction * t

    /** Distance along the ray to the plane, or null if parallel/behind. */
    fun intersectPlane(point: Vec3, normal: Vec3): Float? {
        val denom = normal dot direction
        if (abs(denom) < 1e-6f) return null
        val t = ((point - origin) dot normal) / denom
        return if (t >= 0f) t else null
    }

    fun intersectSphere(center: Vec3, radius: Float): Float? {
        val oc = origin - center
        val b = oc dot direction
        val c = oc.lengthSq() - radius * radius
        val disc = b * b - c
        if (disc < 0f) return null
        val s = sqrt(disc)
        val t0 = -b - s
        val t1 = -b + s
        return when {
            t0 >= 0f -> t0
            t1 >= 0f -> 0f // origin inside the sphere
            else -> null
        }
    }

    /** Oriented box given by [pose] and half extents (local axes). */
    fun intersectBox(pose: Pose, halfExtents: Vec3): Float? {
        val inv = pose.inverse()
        val o = inv.transformPoint(origin)
        val d = inv.transformVector(direction)
        var tMin = Float.NEGATIVE_INFINITY
        var tMax = Float.POSITIVE_INFINITY
        val os = floatArrayOf(o.x, o.y, o.z)
        val ds = floatArrayOf(d.x, d.y, d.z)
        val hs = floatArrayOf(halfExtents.x, halfExtents.y, halfExtents.z)
        for (i in 0 until 3) {
            if (abs(ds[i]) < 1e-8f) {
                if (os[i] < -hs[i] || os[i] > hs[i]) return null
            } else {
                var t1 = (-hs[i] - os[i]) / ds[i]
                var t2 = (hs[i] - os[i]) / ds[i]
                if (t1 > t2) { val tmp = t1; t1 = t2; t2 = tmp }
                tMin = max(tMin, t1)
                tMax = min(tMax, t2)
                if (tMin > tMax) return null
            }
        }
        if (tMax < 0f) return null
        return max(tMin, 0f)
    }

    /**
     * Intersects a quad lying in the local XY plane of [pose] with the given
     * size. Returns the distance and the hit point in quad uv (0..1, v up).
     */
    fun intersectQuad(pose: Pose, width: Float, height: Float, margin: Float = 0f): QuadHit? {
        val n = pose.rotation.rotate(Vec3(0f, 0f, 1f))
        val t = intersectPlane(pose.position, n) ?: return null
        val local = pose.inverse().transformPoint(at(t))
        val u = local.x / width + 0.5f
        val v = local.y / height + 0.5f
        val mu = margin / width
        val mv = margin / height
        if (u < -mu || u > 1f + mu || v < -mv || v > 1f + mv) return null
        return QuadHit(t, u, v)
    }

    data class QuadHit(val distance: Float, val u: Float, val v: Float)
}
