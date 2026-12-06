package dev.note8vr.content

import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Vec3
import dev.note8vr.render.Color
import dev.note8vr.render.DrawFlags
import dev.note8vr.render.DrawKind
import dev.note8vr.render.DrawList
import dev.note8vr.render.MeshId
import dev.note8vr.xr.Entity
import dev.note8vr.xr.FrameContext
import dev.note8vr.xr.InputEvent
import dev.note8vr.xr.InteractableComponent
import dev.note8vr.xr.MeshEntity
import kotlin.math.min

/**
 * Row of action orbs opened by the palm-up gesture (stage 4 stand-in for the
 * launcher panel of stage 5). Appears in front of the user at arm's length;
 * select an orb with gaze/hand ray + pinch (or the box button).
 */
class QuickMenu : Entity("quickMenu") {
    class Item(val name: String, val color: Color, val icon: Int, val action: () -> Unit)

    private var appear = 0f

    init {
        isEnabled = false
    }

    private inner class Orb(val item: Item, private val baseRadius: Float) :
        MeshEntity("menu.${item.name}", MeshId.SPHERE, item.color) {
        var hovered = 0

        override fun onUpdate(ctx: FrameContext) {
            highlight += ((if (hovered > 0) 1f else 0f) - highlight) * min(1f, ctx.dt * 14f)
            localScale = Vec3.uniform(baseRadius * appear * (1f + 0.18f * highlight))
        }

        override fun onDraw(list: DrawList, ctx: FrameContext) {
            super.onDraw(list, ctx)
            val p = worldPose.position
            val r = worldScale.x
            val toEye = (ctx.head.position - p).normalized()
            val iconPose = Pose(p + toEye * (r * 1.02f), Quat.lookRotation(-toEye))
            val s = if (item.icon == MeshId.CYLINDER) Vec3(r * 0.12f, r * 0.9f, r * 0.12f) else Vec3.uniform(r * 0.55f)
            list.add(DrawKind.UNLIT, item.icon, iconPose, s, Color(1f, 1f, 1f, 0.95f), DrawFlags.TRANSPARENT)
        }
    }

    fun setItems(items: List<Item>) {
        for (c in children.toList()) removeChild(c)
        val spacing = 0.11f
        items.forEachIndexed { i, item ->
            val orb = Orb(item, 0.036f)
            orb.localPose = Pose(Vec3((i - (items.size - 1) / 2f) * spacing, 0f, 0f))
            orb.addComponent(InteractableComponent { e, ev ->
                val o = e as Orb
                when (ev.action) {
                    InputEvent.Action.HOVER_ENTER -> o.hovered++
                    InputEvent.Action.HOVER_EXIT -> o.hovered = (o.hovered - 1).coerceAtLeast(0)
                    InputEvent.Action.DOWN -> {
                        o.item.action()
                        close()
                    }
                    else -> Unit
                }
            })
            addChild(orb)
        }
    }

    fun open(head: Pose) {
        val yaw = Quat.fromYaw(head.rotation.yaw())
        val pos = head.position + yaw.rotate(Vec3(0f, -0.12f, -0.55f))
        localPose = Pose(pos, Quat.lookRotation(pos - head.position))
        for (c in children) (c as? Orb)?.hovered = 0
        appear = 0f
        isEnabled = true
    }

    fun close() {
        isEnabled = false
    }

    fun toggle(head: Pose) = if (isEnabled) close() else open(head)

    override fun onUpdate(ctx: FrameContext) {
        appear = min(1f, appear + ctx.dt / 0.15f)
    }
}
