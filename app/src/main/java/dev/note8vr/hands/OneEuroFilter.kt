package dev.note8vr.hands

import dev.note8vr.math.Vec3
import kotlin.math.PI

/**
 * One Euro filter (Casiez et al. 2012) for 3D points: a low-pass filter
 * whose cutoff rises with speed, so slow motion is smooth and fast motion
 * has little lag. Time in seconds, positions in meters.
 */
class OneEuroFilter3(
    var minCutoff: Float = 1.0f,
    var beta: Float = 8f,
    var dCutoff: Float = 1.0f,
) {
    private var prev: Vec3? = null
    private var prevDeriv = Vec3.ZERO
    private var prevTime = 0.0

    fun reset() {
        prev = null
        prevDeriv = Vec3.ZERO
    }

    fun filter(x: Vec3, timeS: Double): Vec3 {
        val p = prev
        if (p == null) {
            prev = x
            prevTime = timeS
            prevDeriv = Vec3.ZERO
            return x
        }
        val dt = (timeS - prevTime).toFloat()
        if (dt <= 1e-4f) return p
        prevTime = timeS
        val deriv = (x - p) / dt
        val ad = alpha(dCutoff, dt)
        val ed = Vec3.lerp(prevDeriv, deriv, ad)
        prevDeriv = ed
        val cutoff = minCutoff + beta * ed.length()
        val a = alpha(cutoff, dt)
        val out = Vec3.lerp(p, x, a)
        prev = out
        return out
    }

    /** Filtered velocity (m/s) of the last update. */
    val velocity: Vec3 get() = prevDeriv

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2f * PI.toFloat() * cutoff)
        return 1f / (1f + tau / dt)
    }
}
