package dev.note8vr.input

import dev.note8vr.math.Ray
import dev.note8vr.math.Vec3
import dev.note8vr.xr.Collider
import dev.note8vr.xr.Entity
import dev.note8vr.xr.InteractableComponent
import dev.note8vr.xr.XrScene

/**
 * Index-fingertip poking of near panels (entities whose [InteractableComponent]
 * accepts direct touch and whose collider is a quad). Drives a
 * DIRECT_TOUCH [SpatialPointer]: a ray perpendicular to the panel through the
 * fingertip, pressed while the fingertip is at or behind the surface.
 *
 * Touch starts when the tip crosses [touchM] coming from the front (so a
 * fingertip that appears behind a panel does not press it) and ends when it
 * retreats past [releaseM].
 */
class DirectTouch {
    var nearM = 0.10f
    var touchM = 0.012f
    var releaseM = 0.028f
    /** Behind-surface depth still treated as touching (noisy monocular depth). */
    var behindM = 0.06f

    var target: Entity? = null
        private set
    /** Signed fingertip distance to the target plane (+ in front). */
    var distance = Float.NaN
        private set
    var isTouching = false
        private set
    /** True when a touchable surface is close: the hand ray is hidden then. */
    val isNear: Boolean get() = target != null
    /** Fingertip projected onto the target plane. */
    var surfacePoint = Vec3.ZERO
        private set
    var surfaceNormal = Vec3.ZERO
        private set
    private var armed = false

    fun update(scene: XrScene, tip: Vec3?, enabled: Boolean, pointer: SpatialPointer) {
        if (tip == null || !enabled) {
            clear(pointer)
            return
        }
        var best: Entity? = null
        var bestD = Float.MAX_VALUE
        val current = target
        if (isTouching && current != null && current.isActive) {
            val d = measure(current, tip, BOUNDS_MARGIN_TOUCHING)
            if (d != null && d > -behindM) {
                best = current
                bestD = d
            }
        } else {
            scene.root.forEachInTree { e ->
                val ic = e.getComponent<InteractableComponent>()
                if (ic != null && ic.acceptsDirectTouch && e.collider is Collider.Quad && e.isActive) {
                    val d = measure(e, tip, BOUNDS_MARGIN)
                    if (d != null && d > -behindM && d < nearM && kotlin.math.abs(d) < kotlin.math.abs(bestD)) {
                        best = e
                        bestD = d
                    }
                }
            }
        }
        val t = best
        if (t == null) {
            clear(pointer)
            return
        }
        if (t !== target) {
            isTouching = false
            armed = bestD > touchM
        }
        target = t
        distance = bestD
        if (!isTouching) {
            if (bestD > touchM + 0.004f) armed = true
            if (armed && bestD <= touchM) {
                isTouching = true
                armed = false
            }
        } else if (bestD > releaseM) {
            isTouching = false
        }

        val pose = t.worldPose
        val n = pose.rotation.rotate(Vec3(0f, 0f, 1f))
        surfaceNormal = n
        surfacePoint = tip - n * bestD
        pointer.isActive = true
        pointer.targetOverride = t
        pointer.ray = Ray(surfacePoint + n * RAY_BACKOFF, -n)
        pointer.isPressed = isTouching
    }

    private fun clear(pointer: SpatialPointer) {
        target = null
        distance = Float.NaN
        isTouching = false
        armed = false
        pointer.isActive = false
        pointer.isPressed = false
        pointer.targetOverride = null
    }

    /** Signed distance of [tip] to the quad plane, or null if outside its bounds (+ margin). */
    private fun measure(e: Entity, tip: Vec3, margin: Float): Float? {
        val q = e.collider as? Collider.Quad ?: return null
        val s = e.worldScale
        val local = e.worldPose.inverse().transformPoint(tip)
        val hw = q.width * s.x * 0.5f + margin
        val hh = q.height * s.y * 0.5f + margin
        if (local.x < -hw || local.x > hw || local.y < -hh || local.y > hh) return null
        return local.z
    }

    companion object {
        private const val BOUNDS_MARGIN = 0.01f
        private const val BOUNDS_MARGIN_TOUCHING = 0.04f
        private const val RAY_BACKOFF = 0.15f
    }
}
