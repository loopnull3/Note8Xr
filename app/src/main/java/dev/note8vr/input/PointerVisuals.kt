package dev.note8vr.input

import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Vec3
import dev.note8vr.render.Color
import dev.note8vr.render.DrawFlags
import dev.note8vr.render.DrawKind
import dev.note8vr.render.DrawList
import dev.note8vr.render.MeshId
import dev.note8vr.xr.FrameContext

/** Reticle and ray rendering for spatial pointers (Android XR style). */
object PointerVisuals {
    private val RETICLE = Color(1f, 1f, 1f, 0.9f)
    private val RETICLE_PRESSED = Color(0.55f, 0.75f, 1f, 1f)

    /** Ring cursor at the hit point (or floating at [idleDistance]). */
    fun drawReticle(list: DrawList, ctx: FrameContext, p: SpatialPointer, idleDistance: Float = 2f) {
        if (!p.isActive) return
        val hit = p.hover
        val dist = hit?.distance ?: idleDistance
        val pos = hit?.point ?: p.ray.at(idleDistance)
        val toEye = (ctx.head.position - pos).normalized()
        val rot = Quat.lookRotation(-toEye)
        // Constant angular size: ~0.6 deg, bigger when hovering something.
        val base = dist * (if (hit != null) 0.012f else 0.008f)
        val r = if (p.isPressed) base * 0.75f else base
        val color = if (p.isPressed) RETICLE_PRESSED else if (hit != null) RETICLE else RETICLE.withAlpha(0.45f)
        val pose = Pose(pos + toEye * 0.004f, rot)
        list.add(DrawKind.UNLIT, MeshId.RING, pose, Vec3(r, r, r), color, DrawFlags.OVERLAY)
        list.add(DrawKind.UNLIT, MeshId.SPHERE, pose, Vec3.uniform(r * 0.28f), color, DrawFlags.OVERLAY)
    }

    /** Thin fading ray from [p]'s origin towards its hit (hand rays). */
    fun drawRay(list: DrawList, p: SpatialPointer, maxLength: Float = 1.2f) {
        if (!p.isActive) return
        val len = (p.hover?.distance ?: maxLength).coerceAtMost(maxLength).coerceAtLeast(0.05f)
        val rot = Quat.fromTo(Vec3.UP, p.ray.direction)
        val color = if (p.isPressed) Color(0.55f, 0.75f, 1f, 0.9f) else Color(1f, 1f, 1f, 0.55f)
        list.add(
            DrawKind.UNLIT, MeshId.CYLINDER, Pose(p.ray.origin, rot), Vec3(0.0018f, len, 0.0018f),
            color, DrawFlags.TRANSPARENT, p0 = 0.9f,
        )
    }
}
