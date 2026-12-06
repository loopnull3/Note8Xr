package dev.note8vr.xr

import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Vec3
import kotlin.math.abs
import kotlin.math.exp

/**
 * Marks an entity as something a hand can grab (fist) and throw.
 * [onGrabChanged] is called with true on grab and false on release.
 */
class GrabbableComponent(
    val onGrabChanged: ((Entity, Boolean) -> Unit)? = null,
) : Component {
    var isGrabbed = false
        private set

    fun setGrabbed(entity: Entity, grabbed: Boolean) {
        if (isGrabbed == grabbed) return
        isGrabbed = grabbed
        entity.getComponent<PhysicsBody>()?.let {
            it.isDynamic = false
            it.velocity = Vec3.ZERO
            it.angularVelocity = Vec3.ZERO
        }
        onGrabChanged?.invoke(entity, grabbed)
    }

    /** Bounding radius in world units (for near-grab tests). */
    fun boundingRadius(entity: Entity): Float {
        val s = entity.worldScale
        return when (val c = entity.collider) {
            is Collider.Box -> c.halfExtents.mul(s).length()
            is Collider.Sphere -> c.radius * maxOf(s.x, s.y, s.z)
            is Collider.Quad -> 0.5f * Vec3(c.width * s.x, c.height * s.y, 0f).length()
            null -> 0.05f
        }
    }
}

/**
 * Minimal rigid-body motion for thrown objects: gravity, a floor at
 * [floorY] with restitution/friction, air drag, spin, and settling flat
 * on the floor. Not dynamic until [isDynamic] is set (e.g. on release).
 */
class PhysicsBody : Component {
    var isDynamic = false
    var velocity = Vec3.ZERO
    /** World-space angular velocity (axis * rad/s). */
    var angularVelocity = Vec3.ZERO
    var floorY = 0f
    var restitution = 0.38f
    var friction = 3.5f
    var gravity = 9.81f
    var isResting = false
        private set

    override fun onUpdate(entity: Entity, ctx: FrameContext) {
        if (!isDynamic) {
            isResting = false
            return
        }
        val dt = ctx.dt.coerceIn(0f, 0.05f)
        if (dt <= 0f) return
        val pose = entity.worldPose
        var rot = pose.rotation
        var v = velocity + Vec3(0f, -gravity * dt, 0f)
        v = v * exp(-0.08f * dt)
        var p = pose.position + v * dt

        val w = angularVelocity
        val wl = w.length()
        if (wl > 1e-4f) rot = (Quat.axisAngle(w / wl, wl * dt) * rot).normalized()

        val half = halfHeight(entity, rot)
        var onFloor = false
        if (p.y < floorY + half) {
            p = Vec3(p.x, floorY + half, p.z)
            onFloor = true
            if (v.y < 0f) {
                val vy = if (-v.y * restitution < 0.35f) 0f else -v.y * restitution
                v = Vec3(v.x, vy, v.z)
            }
            // Sliding friction and spin damping while in contact.
            val k = exp(-friction * dt)
            v = Vec3(v.x * k, v.y, v.z * k)
            angularVelocity = angularVelocity * exp(-6f * dt)
            rot = settle(entity, rot, dt)
        } else {
            angularVelocity = angularVelocity * exp(-0.3f * dt)
        }
        // Keep things in a reasonable area: fall-through or far throws come back to rest at the floor.
        if (p.y < floorY - 1f || p.flat().length() > 12f) {
            p = Vec3(p.x.coerceIn(-12f, 12f), floorY + half, p.z.coerceIn(-12f, 12f))
            v = Vec3.ZERO
        }
        velocity = v
        isResting = onFloor && v.lengthSq() < 0.0025f && angularVelocity.lengthSq() < 0.01f
        if (isResting) {
            velocity = Vec3.ZERO
            angularVelocity = Vec3.ZERO
        }
        entity.setWorldPose(Pose(p, rot))
    }

    /** Half extent of the collider along world Y for orientation [rot]. */
    private fun halfHeight(entity: Entity, rot: Quat): Float {
        val s = entity.worldScale
        return when (val c = entity.collider) {
            is Collider.Box -> {
                val h = c.halfExtents.mul(s)
                abs(rot.right.y) * h.x + abs(rot.up.y) * h.y + abs(rot.forward.y) * h.z
            }
            is Collider.Sphere -> c.radius * maxOf(s.x, s.y, s.z)
            else -> 0.02f
        }
    }

    /** Boxes resting on the floor rotate towards the nearest face-down orientation. */
    private fun settle(entity: Entity, rot: Quat, dt: Float): Quat {
        if (entity.collider !is Collider.Box) return rot
        val axes = arrayOf(rot.right, rot.up, -rot.forward)
        var best = axes[0]
        for (a in axes) if (abs(a.y) > abs(best.y)) best = a
        val target = if (best.y >= 0f) Vec3.UP else -Vec3.UP
        val align = Quat.fromTo(best, target) * rot
        return Quat.slerp(rot, align, (dt * 5f).coerceAtMost(1f))
    }
}
