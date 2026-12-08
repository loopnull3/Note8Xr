package dev.note8vr.hands

import dev.note8vr.math.Vec3
import kotlin.math.min

/**
 * Constant-velocity Kalman filter for a 3D point seen by a single camera.
 *
 * A monocular hand position is precise across the image (pixel noise) but
 * about ten times noisier along the camera ray (depth comes from the apparent
 * hand size). The measurement covariance is therefore anisotropic:
 *   R = σ_lat² (I − d dᵀ) + σ_depth² d dᵀ,  d = unit ray camera → point,
 * so depth jitter is smoothed hard while sideways motion stays responsive.
 * Process noise is white acceleration ([accelNoise], m²/s³); when a
 * measurement is far outside the predicted uncertainty (normalized
 * innovation above the χ² gate, 99.9 % by default) the step is re-predicted with inflated
 * process noise, so fast moves are followed instead of lagging.
 *
 * State: position p and velocity v (world frame), time in seconds.
 */
class RayKalman(
    var accelNoise: Double = 40.0,
    /** Normalized innovation above which a step counts as a maneuver (χ², 3 dof). */
    var nisGate: Double = 16.27,
    private val resetGapS: Double = 0.3,
) {
    private val x = DoubleArray(6)
    private val p = DoubleArray(36)
    private var time = 0.0
    var isInitialized = false
        private set
    /** Normalized innovation squared of the last update (diagnostics, tests). */
    var lastNis = 0.0
        private set

    val position: Vec3 get() = Vec3(x[0].toFloat(), x[1].toFloat(), x[2].toFloat())
    val velocity: Vec3 get() = Vec3(x[3].toFloat(), x[4].toFloat(), x[5].toFloat())
    val timeS: Double get() = time

    fun reset() {
        isInitialized = false
    }

    /**
     * @param z measured position (world)
     * @param ray unit direction from the camera to the point (world)
     * @param sigmaLat standard deviation across the ray (m)
     * @param sigmaDepth standard deviation along the ray (m)
     */
    fun update(z: Vec3, timeS: Double, ray: Vec3, sigmaLat: Double, sigmaDepth: Double) {
        val r = measurementCovariance(ray, sigmaLat, sigmaDepth)
        val dt = timeS - time
        if (!isInitialized || dt > resetGapS || dt < -resetGapS) {
            init(z, timeS, r)
            return
        }
        if (dt <= 1e-5) return
        val saved = p.copyOf()
        val savedX = x.copyOf()
        predictInPlace(dt, 1.0)
        var y = innovation(z)
        var s = add3(block(p, 0, 0), r)
        var sInv = inverse3(s) ?: run { init(z, timeS, r); return }
        var nis = quad(y, sInv)
        if (nis > nisGate) {
            // Maneuver: redo the prediction with more process noise.
            System.arraycopy(saved, 0, p, 0, 36)
            System.arraycopy(savedX, 0, x, 0, 6)
            predictInPlace(dt, min(nis / 3.0, MAX_INFLATION))
            y = innovation(z)
            s = add3(block(p, 0, 0), r)
            sInv = inverse3(s) ?: run { init(z, timeS, r); return }
            nis = quad(y, sInv)
        }
        lastNis = nis
        // K = P Hᵀ S⁻¹ (6x3); H = [I 0] so P Hᵀ = first three columns of P.
        val k = DoubleArray(18)
        for (i in 0 until 6) for (j in 0 until 3) {
            var acc = 0.0
            for (m in 0 until 3) acc += p[i * 6 + m] * sInv[m * 3 + j]
            k[i * 3 + j] = acc
        }
        for (i in 0 until 6) {
            x[i] += k[i * 3] * y[0] + k[i * 3 + 1] * y[1] + k[i * 3 + 2] * y[2]
        }
        // P = P − K H P = P − K * (first three rows of P).
        val np = DoubleArray(36)
        for (i in 0 until 6) for (j in 0 until 6) {
            var acc = 0.0
            for (m in 0 until 3) acc += k[i * 3 + m] * p[m * 6 + j]
            np[i * 6 + j] = p[i * 6 + j] - acc
        }
        // Keep it symmetric.
        for (i in 0 until 6) for (j in i + 1 until 6) {
            val a = 0.5 * (np[i * 6 + j] + np[j * 6 + i])
            np[i * 6 + j] = a
            np[j * 6 + i] = a
        }
        System.arraycopy(np, 0, p, 0, 36)
        time = timeS
    }

    /** Position extrapolated [aheadS] past the last update (no state change). */
    fun predict(aheadS: Double): Vec3 = Vec3(
        (x[0] + x[3] * aheadS).toFloat(), (x[1] + x[4] * aheadS).toFloat(), (x[2] + x[5] * aheadS).toFloat(),
    )

    private fun init(z: Vec3, timeS: Double, r: DoubleArray) {
        x[0] = z.x.toDouble(); x[1] = z.y.toDouble(); x[2] = z.z.toDouble()
        x[3] = 0.0; x[4] = 0.0; x[5] = 0.0
        p.fill(0.0)
        for (i in 0 until 3) for (j in 0 until 3) p[i * 6 + j] = r[i * 3 + j]
        for (i in 3 until 6) p[i * 6 + i] = INITIAL_VELOCITY_VAR
        time = timeS
        isInitialized = true
        lastNis = 0.0
    }

    private fun predictInPlace(dt: Double, qScale: Double) {
        // x = F x
        for (i in 0 until 3) x[i] += x[i + 3] * dt
        // P = F P Fᵀ with F = [[I, dt I], [0, I]]
        val f = DoubleArray(36)
        for (i in 0 until 6) f[i * 6 + i] = 1.0
        for (i in 0 until 3) f[i * 6 + i + 3] = dt
        val fp = mul6(f, p)
        val fpft = DoubleArray(36)
        for (i in 0 until 6) for (j in 0 until 6) {
            var acc = 0.0
            for (m in 0 until 6) acc += fp[i * 6 + m] * f[j * 6 + m]
            fpft[i * 6 + j] = acc
        }
        // Q for white acceleration noise q: [[dt³/3, dt²/2], [dt²/2, dt]] * q per axis.
        val q = accelNoise * qScale
        val qpp = q * dt * dt * dt / 3.0
        val qpv = q * dt * dt / 2.0
        val qvv = q * dt
        for (i in 0 until 3) {
            fpft[i * 6 + i] += qpp
            fpft[i * 6 + i + 3] += qpv
            fpft[(i + 3) * 6 + i] += qpv
            fpft[(i + 3) * 6 + i + 3] += qvv
        }
        System.arraycopy(fpft, 0, p, 0, 36)
    }

    private fun innovation(z: Vec3) = doubleArrayOf(z.x - x[0], z.y - x[1], z.z - x[2])

    companion object {
        private const val MAX_INFLATION = 40.0
        private const val INITIAL_VELOCITY_VAR = 0.25

        fun measurementCovariance(ray: Vec3, sigmaLat: Double, sigmaDepth: Double): DoubleArray {
            val l = ray.length().toDouble().coerceAtLeast(1e-9)
            val d = doubleArrayOf(ray.x / l, ray.y / l, ray.z / l)
            val a = sigmaLat * sigmaLat
            val b = sigmaDepth * sigmaDepth
            val r = DoubleArray(9)
            for (i in 0 until 3) for (j in 0 until 3) {
                r[i * 3 + j] = (if (i == j) a else 0.0) + (b - a) * d[i] * d[j]
            }
            return r
        }

        private fun block(m: DoubleArray, row: Int, col: Int): DoubleArray {
            val out = DoubleArray(9)
            for (i in 0 until 3) for (j in 0 until 3) out[i * 3 + j] = m[(row + i) * 6 + col + j]
            return out
        }

        private fun add3(a: DoubleArray, b: DoubleArray) = DoubleArray(9) { a[it] + b[it] }

        private fun quad(y: DoubleArray, m: DoubleArray): Double {
            var acc = 0.0
            for (i in 0 until 3) for (j in 0 until 3) acc += y[i] * m[i * 3 + j] * y[j]
            return acc
        }

        private fun mul6(a: DoubleArray, b: DoubleArray): DoubleArray {
            val out = DoubleArray(36)
            for (i in 0 until 6) for (j in 0 until 6) {
                var acc = 0.0
                for (m in 0 until 6) acc += a[i * 6 + m] * b[m * 6 + j]
                out[i * 6 + j] = acc
            }
            return out
        }

        fun inverse3(m: DoubleArray): DoubleArray? {
            val c00 = m[4] * m[8] - m[5] * m[7]
            val c01 = m[5] * m[6] - m[3] * m[8]
            val c02 = m[3] * m[7] - m[4] * m[6]
            val det = m[0] * c00 + m[1] * c01 + m[2] * c02
            if (kotlin.math.abs(det) < 1e-30) return null
            val inv = 1.0 / det
            return doubleArrayOf(
                c00 * inv, (m[2] * m[7] - m[1] * m[8]) * inv, (m[1] * m[5] - m[2] * m[4]) * inv,
                c01 * inv, (m[0] * m[8] - m[2] * m[6]) * inv, (m[2] * m[3] - m[0] * m[5]) * inv,
                c02 * inv, (m[1] * m[6] - m[0] * m[7]) * inv, (m[0] * m[4] - m[1] * m[3]) * inv,
            )
        }
    }
}
