package dev.note8vr.hands

import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Vec3
import dev.note8vr.render.Color
import dev.note8vr.render.DrawFlags
import dev.note8vr.render.DrawKind
import dev.note8vr.render.DrawList
import dev.note8vr.render.MeshId
import dev.note8vr.tracking.TrackingManager
import dev.note8vr.xr.FrameContext

/**
 * One phone camera sees much less than a headset's tracking cameras, so the
 * user has to learn where hands are visible. When a hand nears the edge of
 * the camera image, or just left through it, the outline of the camera's
 * view is drawn at arm's length and the edge the hand is crossing lights up.
 * It fades out about 1.5 s after the hand is lost.
 */
object TrackingZoneHint {
    private const val DISTANCE = 0.45f
    private const val RADIUS = 0.0016f
    private val FRAME = Color(1f, 1f, 1f, 0.22f)
    private val EDGE = Color(0.54f, 0.71f, 0.97f, 0.9f)

    private val hints = ArrayList<FloatArray>()

    fun draw(list: DrawList, ctx: FrameContext, hands: HandTracker, tracking: TrackingManager) {
        hands.edgeHints(ctx.predictedTimeNs, hints)
        if (hints.isEmpty()) return
        val k = tracking.imageIntrinsics ?: return
        val cam = tracking.latestCameraPose ?: return
        fun corner(x: Float, y: Float) = cam.transformPoint(k.rayThroughPixel(x * k.width, y * k.height) * DISTANCE)
        val tl = corner(0f, 0f)
        val tr = corner(1f, 0f)
        val bl = corner(0f, 1f)
        val br = corner(1f, 1f)
        // Edges: left, right, top, bottom (image directions).
        val edges = arrayOf(tl to bl, tr to br, tl to tr, bl to br)
        val glow = FloatArray(4)
        var strength = 0f
        for (h in hints) {
            val x = h[0]
            val y = h[1]
            val s = h[2]
            strength = maxOf(strength, s)
            val d = floatArrayOf(x, 1f - x, y, 1f - y)
            val nearest = d.indices.minByOrNull { d[it] } ?: continue
            glow[nearest] = maxOf(glow[nearest], s)
        }
        for (i in edges.indices) {
            val (a, b) = edges[i]
            val g = glow[i]
            val c = if (g > 0f) Color(
                FRAME.r + (EDGE.r - FRAME.r) * g, FRAME.g + (EDGE.g - FRAME.g) * g, FRAME.b + (EDGE.b - FRAME.b) * g,
                (FRAME.a + (EDGE.a - FRAME.a) * g) * strength,
            ) else Color(FRAME.r, FRAME.g, FRAME.b, FRAME.a * strength)
            bar(list, a, b, if (g > 0f) RADIUS * 1.8f else RADIUS, c)
        }
    }

    private fun bar(list: DrawList, a: Vec3, b: Vec3, r: Float, color: Color) {
        val d = b - a
        val len = d.length()
        if (len < 1e-4f) return
        list.add(DrawKind.UNLIT, MeshId.CYLINDER, Pose(a, Quat.fromTo(Vec3.UP, d)), Vec3(r, len, r), color, DrawFlags.TRANSPARENT)
    }
}
