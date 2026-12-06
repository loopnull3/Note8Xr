package dev.note8vr.content

import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Vec3
import dev.note8vr.render.Color
import dev.note8vr.render.MeshId
import dev.note8vr.xr.Entity
import dev.note8vr.xr.FrameContext
import dev.note8vr.xr.GrabbableComponent
import dev.note8vr.xr.InputEvent
import dev.note8vr.xr.InteractableComponent
import dev.note8vr.xr.MeshEntity
import dev.note8vr.xr.PhysicsBody
import kotlin.math.cos
import kotlin.math.sin

/**
 * Test scene: a ring of spinning cubes that react to pointers (hover/press)
 * and can be grabbed with a fist and thrown (they then fall and bounce on the
 * floor until [reset]).
 */
class DemoCubes(private var eyeHeight: Float) : Entity("demoCubes") {
    private val palette = listOf(
        Color.rgb(0x8AB4F8), Color.rgb(0xF28B82), Color.rgb(0xFDD663),
        Color.rgb(0x81C995), Color.rgb(0xC58AF9), Color.rgb(0x78D9EC),
    )
    private val cubes = ArrayList<SpinCube>()

    private inner class SpinCube(val index: Int) : MeshEntity("cube$index", MeshId.CUBE, palette[index % palette.size]) {
        var colorIndex = index
        var spinSpeed = 0.4f + 0.15f * index
        var angle = index.toFloat()
        val axis = Vec3(0.3f * index, 1f, 0.2f).normalized()
        var hovered = 0
        val body = PhysicsBody()
        /** Floating and spinning in its home slot until grabbed (then it falls when let go, until [reset]). */
        var floating = true
        val grab = GrabbableComponent { _, grabbed -> if (grabbed) floating = false }

        override fun onUpdate(ctx: FrameContext) {
            if (floating && !grab.isGrabbed) {
                spinSpeed += (0.4f - spinSpeed) * (ctx.dt * 0.6f).coerceAtMost(1f)
                angle += spinSpeed * ctx.dt
                localPose = localPose.withRotation(Quat.axisAngle(axis, angle))
            }
            val target = if (grab.isGrabbed) 1f else if (hovered > 0) 1f else 0f
            highlight += (target - highlight) * (ctx.dt * 12f).coerceAtMost(1f)
        }
    }

    init {
        val count = 6
        for (i in 0 until count) {
            val cube = SpinCube(i)
            cube.localScale = Vec3.uniform(0.22f)
            cube.addComponent(cube.body)
            cube.addComponent(cube.grab)
            cube.addComponent(InteractableComponent { e, ev ->
                val c = e as SpinCube
                when (ev.action) {
                    InputEvent.Action.HOVER_ENTER -> c.hovered++
                    InputEvent.Action.HOVER_EXIT -> c.hovered = (c.hovered - 1).coerceAtLeast(0)
                    InputEvent.Action.DOWN -> {
                        c.colorIndex = (c.colorIndex + 1) % palette.size
                        c.color = palette[c.colorIndex]
                        c.spinSpeed = 6f
                    }
                    else -> Unit
                }
            })
            cubes.add(cube)
            addChild(cube)
        }
        reset()
    }

    private fun homePose(i: Int): Pose {
        // Semicircle in front of the user (-Z), 1.6 m away.
        val a = (-60f + 120f * i / (cubes.size - 1)) * (Math.PI / 180.0).toFloat()
        return Pose(Vec3(1.6f * sin(a), eyeHeight + 0.15f * cos(3f * a), -1.6f * cos(a)))
    }

    /** Puts every cube back in its floating slot. */
    fun reset(eyeHeight: Float = this.eyeHeight) {
        this.eyeHeight = eyeHeight
        for (c in cubes) {
            if (c.grab.isGrabbed) c.grab.setGrabbed(c, false)
            c.body.isDynamic = false
            c.body.velocity = Vec3.ZERO
            c.body.angularVelocity = Vec3.ZERO
            c.floating = true
            c.localPose = homePose(c.index)
        }
    }
}
