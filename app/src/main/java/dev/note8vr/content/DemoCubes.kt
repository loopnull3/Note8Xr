package dev.note8vr.content

import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Vec3
import dev.note8vr.render.Color
import dev.note8vr.render.MeshId
import dev.note8vr.xr.Entity
import dev.note8vr.xr.FrameContext
import dev.note8vr.xr.InputEvent
import dev.note8vr.xr.InteractableComponent
import dev.note8vr.xr.MeshEntity
import kotlin.math.cos
import kotlin.math.sin

/** Stage 1 test scene: a ring of spinning cubes that react to gaze + tap. */
class DemoCubes(eyeHeight: Float) : Entity("demoCubes") {
    private val palette = listOf(
        Color.rgb(0x8AB4F8), Color.rgb(0xF28B82), Color.rgb(0xFDD663),
        Color.rgb(0x81C995), Color.rgb(0xC58AF9), Color.rgb(0x78D9EC),
    )

    private inner class SpinCube(index: Int) : MeshEntity("cube$index", MeshId.CUBE, palette[index % palette.size]) {
        var colorIndex = index
        var spinSpeed = 0.4f + 0.15f * index
        var angle = index.toFloat()
        val axis = Vec3(0.3f * index, 1f, 0.2f).normalized()

        override fun onUpdate(ctx: FrameContext) {
            spinSpeed += (0.4f - spinSpeed) * (ctx.dt * 0.6f).coerceAtMost(1f)
            angle += spinSpeed * ctx.dt
            localPose = localPose.withRotation(Quat.axisAngle(axis, angle))
            highlight += ((if (hovered) 1f else 0f) - highlight) * (ctx.dt * 12f).coerceAtMost(1f)
        }

        var hovered = false
    }

    init {
        val count = 6
        for (i in 0 until count) {
            // Semicircle in front of the user (-Z), 1.6 m away.
            val a = (-60f + 120f * i / (count - 1)) * (Math.PI / 180.0).toFloat()
            val pos = Vec3(1.6f * sin(a), eyeHeight + 0.15f * cos(3f * a), -1.6f * cos(a))
            val cube = SpinCube(i)
            cube.localPose = Pose(pos)
            cube.localScale = Vec3.uniform(0.22f)
            cube.addComponent(InteractableComponent { e, ev ->
                val c = e as SpinCube
                when (ev.action) {
                    InputEvent.Action.HOVER_ENTER -> c.hovered = true
                    InputEvent.Action.HOVER_EXIT -> c.hovered = false
                    InputEvent.Action.DOWN -> {
                        c.colorIndex = (c.colorIndex + 1) % palette.size
                        c.color = palette[c.colorIndex]
                        c.spinSpeed = 6f
                    }
                    else -> Unit
                }
            })
            addChild(cube)
        }
    }
}
