package dev.note8vr.hands

import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Vec3
import dev.note8vr.render.Color
import dev.note8vr.render.DrawFlags
import dev.note8vr.render.DrawKind
import dev.note8vr.render.DrawList
import dev.note8vr.render.MeshId

/** Draws tracked hands as joints + bones, and optionally the raw 2D landmarks. */
object HandRenderer {
    private val LEFT_COLOR = Color(0.45f, 0.7f, 1f)
    private val RIGHT_COLOR = Color(1f, 0.66f, 0.36f)
    private val OVERLAY_COLOR = Color(0.2f, 1f, 0.45f, 0.95f)

    fun draw(list: DrawList, hand: TrackedHand, highlight: Float = 0f) {
        if (!hand.isTracked) return
        val base = if (hand.handedness == Handedness.LEFT) LEFT_COLOR else RIGHT_COLOR
        val color = if (highlight > 0f) Color(
            base.r + (0.55f - base.r) * highlight, base.g + (0.75f - base.g) * highlight, base.b + (1f - base.b) * highlight,
        ) else base
        val j = hand.joints
        for (i in 0 until HandJoint.COUNT) {
            val r = when (i) {
                HandJoint.WRIST -> 0.011f
                in HandJoint.TIPS -> 0.0075f
                else -> 0.0085f
            }
            list.add(DrawKind.LIT, MeshId.SPHERE, Pose(j[i]), Vec3.uniform(r), color)
        }
        val bones = HandJoint.BONES
        var b = 0
        while (b < bones.size) {
            val a = j[bones[b]]
            val c = j[bones[b + 1]]
            val d = c - a
            val len = d.length()
            if (len > 1e-4f) {
                list.add(
                    DrawKind.LIT, MeshId.CYLINDER, Pose(a, Quat.fromTo(Vec3.UP, d)),
                    Vec3(0.0055f, len, 0.0055f), color.scaled(0.85f),
                )
            }
            b += 2
        }
    }

    /** Raw MediaPipe landmarks projected onto the passthrough plane (debug). */
    fun drawOverlay2d(list: DrawList, hand: TrackedHand, depth: Float) {
        val obs = hand.observation ?: return
        val d = depth * 0.98f
        for (ray in obs.rays2d) {
            val p = obs.cameraPose.transformPoint(ray * d)
            list.add(DrawKind.UNLIT, MeshId.SPHERE, Pose(p), Vec3.uniform(0.012f * d), OVERLAY_COLOR, DrawFlags.OVERLAY)
        }
    }
}
