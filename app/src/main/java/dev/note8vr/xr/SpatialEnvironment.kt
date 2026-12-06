package dev.note8vr.xr

import dev.note8vr.math.Pose
import dev.note8vr.math.Vec3
import dev.note8vr.render.Color
import dev.note8vr.render.DrawFlags
import dev.note8vr.render.DrawKind
import dev.note8vr.render.DrawList
import dev.note8vr.render.MeshId

/**
 * What surrounds the user: passthrough camera feed and/or a virtual
 * environment (sky + floor grid). Mirrors SceneCore's SpatialEnvironment
 * (preferred passthrough opacity, skybox/geometry preference).
 */
class SpatialEnvironment {
    /** 0 = fully virtual, 1 = fully passthrough. Animated towards [preferredPassthroughOpacity]. */
    var currentPassthroughOpacity = 0f
        private set
    var preferredPassthroughOpacity = 0f
    var isSkyboxVisible = true
    var isFloorVisible = true
    /** Height of the virtual floor in world space (world origin is on the floor). */
    var floorY = 0f

    /** Set when a passthrough source can draw itself (stage 2+). */
    var passthroughDrawer: ((DrawList, FrameContext, Float) -> Boolean)? = null

    fun update(ctx: FrameContext) {
        val target = preferredPassthroughOpacity.coerceIn(0f, 1f)
        val step = ctx.dt * 3f
        currentPassthroughOpacity = when {
            currentPassthroughOpacity < target -> minOf(target, currentPassthroughOpacity + step)
            else -> maxOf(target, currentPassthroughOpacity - step)
        }
    }

    /** Background color the eye buffers are cleared to. */
    fun clearColor(out: FloatArray) {
        out[0] = 0f; out[1] = 0f; out[2] = 0f; out[3] = 1f
    }

    fun draw(list: DrawList, ctx: FrameContext) {
        val pt = currentPassthroughOpacity
        val drewPassthrough = pt > 0.01f && (passthroughDrawer?.invoke(list, ctx, pt) ?: false)
        val virtualAlpha = if (drewPassthrough) 1f - pt else 1f
        if (virtualAlpha <= 0.01f) return
        if (isSkyboxVisible && !drewPassthrough) {
            list.add(
                DrawKind.SKY, MeshId.CUBE, Pose(ctx.head.position), Vec3.uniform(200f), Color.WHITE,
                DrawFlags.NO_DEPTH_WRITE, p0 = 0.4f, p1 = 0.35f, p2 = -0.8f,
            )
        }
        if (isFloorVisible) {
            val center = ctx.head.position
            // Draw a large grid quad lying on the floor around the user.
            val floorPose = Pose(
                Vec3(center.x, floorY, center.z),
                dev.note8vr.math.Quat.axisAngle(Vec3.RIGHT, (-Math.PI / 2).toFloat()),
            )
            val flags = if (drewPassthrough) DrawFlags.TRANSPARENT else 0
            list.add(
                DrawKind.GRID, MeshId.QUAD, floorPose, Vec3(60f, 60f, 1f),
                Color(0.45f, 0.62f, 0.9f, virtualAlpha), flags, p2 = 25f,
            )
        }
    }
}
