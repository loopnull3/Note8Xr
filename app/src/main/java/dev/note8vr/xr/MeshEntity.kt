package dev.note8vr.xr

import dev.note8vr.math.Vec3
import dev.note8vr.render.Color
import dev.note8vr.render.DrawFlags
import dev.note8vr.render.DrawKind
import dev.note8vr.render.DrawList
import dev.note8vr.render.MeshId

/** Draws one of the built-in meshes. Cubes/spheres get a matching collider. */
open class MeshEntity(
    name: String,
    val mesh: Int,
    var color: Color,
    var kind: Int = DrawKind.LIT,
    var flags: Int = 0,
) : Entity(name) {
    /** 0..1 highlight (hover feedback), blended over [color]. */
    var highlight = 0f

    init {
        collider = when (mesh) {
            MeshId.CUBE -> Collider.Box(Vec3(0.5f, 0.5f, 0.5f))
            MeshId.SPHERE -> Collider.Sphere(1f)
            MeshId.QUAD -> Collider.Quad(1f, 1f)
            else -> null
        }
    }

    override fun onDraw(list: DrawList, ctx: FrameContext) {
        val c = if (highlight > 0f) {
            val h = highlight.coerceIn(0f, 1f) * 0.35f
            Color(color.r + (1f - color.r) * h, color.g + (1f - color.g) * h, color.b + (1f - color.b) * h, color.a)
        } else color
        val f = if (c.a < 0.999f) flags or DrawFlags.TRANSPARENT else flags
        list.add(kind, mesh, worldPose, worldScale, c, f, p1 = if (mesh == MeshId.CUBE) 1f else 0f)
    }
}
