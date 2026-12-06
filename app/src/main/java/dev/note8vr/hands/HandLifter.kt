package dev.note8vr.hands

import dev.note8vr.math.Vec3
import dev.note8vr.tracking.CameraIntrinsics
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Lifts MediaPipe 2D landmarks + metric world landmarks to 3D camera space.
 *
 * MediaPipe's world landmarks give the hand shape in meters around the hand
 * center (camera-aligned axes: x right, y down, z away). We rescale that
 * shape so the palm width (index MCP 5 to pinky MCP 17) equals the
 * configured value, then solve the 3D translation t that best reprojects the
 * shape onto the 2D landmarks with the camera intrinsics (linear least
 * squares, 3 unknowns):
 *   fx*tx + (cx-u)*tz = (u-cx)*Wz - fx*Wx
 *   fy*ty + (cy-v)*tz = (v-cy)*Wz - fy*Wy
 */
object HandLifter {
    private val WEIGHTS = FloatArray(HandJoint.COUNT) { i ->
        when (i) {
            HandJoint.WRIST, HandJoint.INDEX_MCP, HandJoint.MIDDLE_MCP, HandJoint.RING_MCP, HandJoint.PINKY_MCP -> 1f
            HandJoint.THUMB_CMC -> 0.7f
            else -> 0.25f
        }
    }

    /**
     * @param norm normalized landmarks, 21 x (x, y) in 0..1 of the processed image
     * @param world world landmarks, 21 x (x, y, z) in meters
     * @param k intrinsics of the processed image
     * @param out receives 21 points in the camera GL frame (x right, y up, -z forward)
     * @return false if the solve is degenerate or implausible
     */
    fun lift(norm: FloatArray, world: FloatArray, k: CameraIntrinsics, palmWidth: Float, out: Array<Vec3>): Boolean {
        val dx = world[5 * 3] - world[17 * 3]
        val dy = world[5 * 3 + 1] - world[17 * 3 + 1]
        val dz = world[5 * 3 + 2] - world[17 * 3 + 2]
        val modelPalm = sqrt(dx * dx + dy * dy + dz * dz)
        if (modelPalm < 1e-3f) return false
        val s = palmWidth / modelPalm

        // Accumulate the normal equations A^T A t = A^T b.
        var a00 = 0.0; var a02 = 0.0; var a11 = 0.0; var a12 = 0.0; var a22 = 0.0
        var b0 = 0.0; var b1 = 0.0; var b2 = 0.0
        for (i in 0 until HandJoint.COUNT) {
            val w = WEIGHTS[i].toDouble()
            val u = norm[i * 2] * k.width
            val v = norm[i * 2 + 1] * k.height
            val wx = world[i * 3] * s
            val wy = world[i * 3 + 1] * s
            val wz = world[i * 3 + 2] * s
            // u row: [fx, 0, cx-u] t = (u-cx)*wz - fx*wx
            val cu = (k.cx - u).toDouble()
            val ru = ((u - k.cx) * wz - k.fx * wx).toDouble()
            a00 += w * k.fx * k.fx
            a02 += w * k.fx * cu
            a22 += w * cu * cu
            b0 += w * k.fx * ru
            b2 += w * cu * ru
            // v row: [0, fy, cy-v] t = (v-cy)*wz - fy*wy
            val cv = (k.cy - v).toDouble()
            val rv = ((v - k.cy) * wz - k.fy * wy).toDouble()
            a11 += w * k.fy * k.fy
            a12 += w * k.fy * cv
            a22 += w * cv * cv
            b1 += w * k.fy * rv
            b2 += w * cv * rv
        }
        // Solve the symmetric 3x3 system [[a00,0,a02],[0,a11,a12],[a02,a12,a22]] t = b (Cramer).
        val det = det3(a00, 0.0, a02, 0.0, a11, a12, a02, a12, a22)
        if (abs(det) < 1e-9) return false
        val tx = det3(b0, 0.0, a02, b1, a11, a12, b2, a12, a22) / det
        val ty = det3(a00, b0, a02, 0.0, b1, a12, a02, b2, a22) / det
        val tz = det3(a00, 0.0, b0, 0.0, a11, b1, a02, a12, b2) / det
        if (!(tz > 0.08 && tz < 2.5)) return false

        for (i in 0 until HandJoint.COUNT) {
            val x = world[i * 3] * s + tx.toFloat()
            val y = world[i * 3 + 1] * s + ty.toFloat()
            val z = world[i * 3 + 2] * s + tz.toFloat()
            // CV camera (x right, y down, z forward) -> GL camera (x right, y up, z back)
            out[i] = Vec3(x, -y, -z)
        }
        return true
    }

    /** Determinant of the row-major 3x3 matrix [[a,b,c],[d,e,f],[g,h,i]]. */
    private fun det3(
        a: Double, b: Double, c: Double,
        d: Double, e: Double, f: Double,
        g: Double, h: Double, i: Double,
    ) = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
}
