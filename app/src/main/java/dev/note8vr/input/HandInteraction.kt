package dev.note8vr.input

import android.util.Log
import dev.note8vr.AppSettings
import dev.note8vr.hands.HandRenderer
import dev.note8vr.hands.Handedness
import dev.note8vr.hands.TrackedHand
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
import dev.note8vr.xr.GrabbableComponent
import dev.note8vr.xr.InputEvent
import dev.note8vr.xr.PhysicsBody
import dev.note8vr.xr.XrScene
import kotlin.math.exp

/**
 * Turns tracked hands into input (Android XR style):
 *  - hand ray (shoulder -> index MCP) + pinch: far select; hold to drag/scroll
 *  - gaze + pinch: a pinch that starts while the hand ray points at nothing
 *    goes to the head-gaze pointer
 *  - index fingertip: direct touch on near panels (hides that hand's ray)
 *  - fist: grab a 3D object (near: hand-attached; far: ray-attached), throw on release
 *  - palm up (dwell): [onPalmUp] (opens the launcher)
 *
 * Runs on the GL thread before [InputSystem.update].
 */
class HandInteraction(
    private val scene: XrScene,
    private val input: InputSystem,
    private val settings: AppSettings,
    trackedHands: List<TrackedHand>,
) {
    val body = BodyModel()

    inner class HandState(val hand: TrackedHand) {
        val side: Handedness get() = hand.handedness
        val gestures = HandGestures(hand)
        val ray = HandRay()
        val touch = DirectTouch()
        private val pointerId = if (hand.handedness == Handedness.LEFT) InputEvent.Pointer.LEFT else InputEvent.Pointer.RIGHT
        val rayPointer = SpatialPointer(InputEvent.Source.HAND_RAY, pointerId)
        val touchPointer = SpatialPointer(InputEvent.Source.DIRECT_TOUCH, pointerId)
        /** The current pinch was routed to the gaze pointer. */
        var pinchToGaze = false
            internal set
        /** The current pinch started while this hand's ray was active. */
        internal var rayPinchArmed = false
        var grab: Grab? = null
            internal set
        internal var lastRayHover: Entity? = null
        internal var lastRayHoverTime = -10.0
        internal var lastRayHoverDistance = 0f
        internal var lastRayHoverPoint = Vec3.ZERO
    }

    /** An entity held by a fist. */
    class Grab(
        val entity: Entity,
        val grabbable: GrabbableComponent,
        val isFar: Boolean,
        /** Near: object pose relative to the palm pose. */
        val handFromObject: Pose,
        /** Far: distance along the ray, offset from the ray point to the object, palm position at grab. */
        val farDistance: Float,
        val farOffset: Vec3,
        val handStart: Vec3,
    )

    val hands: List<HandState> = trackedHands.map { HandState(it) }
    var gazePinched = false
        private set
    var onPalmUp: ((HandState) -> Unit)? = null

    init {
        for (h in hands) {
            input.addPointer(h.rayPointer)
            input.addPointer(h.touchPointer)
        }
    }

    fun update(ctx: FrameContext) {
        body.update(ctx)
        val enter = settings.pinchEnterCm / 100f
        val exit = (settings.pinchExitCm / 100f).coerceAtLeast(enter + 0.003f)
        for (h in hands) {
            val g = h.gestures
            g.pinchEnterM = enter
            g.pinchExitM = exit
            g.update(ctx)
            logEdges(h)

            // Remember what the ray pointed at (last frame's hover) for far grabs.
            val hv = h.rayPointer.hover
            if (h.rayPointer.isActive && hv != null) {
                h.lastRayHover = hv.entity
                h.lastRayHoverTime = ctx.time
                h.lastRayHoverDistance = hv.distance
                h.lastRayHoverPoint = hv.point
            }

            h.ray.update(ctx, g, body.shoulder(ctx, h.side))

            // Direct touch with the index fingertip.
            val tipUsable = g.isTracked && g.trackedFrames >= 3 && !g.isFist && h.grab == null
            h.touch.update(scene, if (tipUsable) g.indexTip else null, settings.directTouch, h.touchPointer)

            // Grab / release.
            if (settings.fistGrab) updateGrab(ctx, h) else h.grab?.let { release(ctx, h, it, throwIt = false) }

            // Hand ray visibility: hand raised away from the face, palm not towards the user.
            val head = ctx.head.position
            val toHand = (g.palmCenter - head).normalized()
            val palmAway = (g.palmNormal dot toHand) > -0.35f
            val farEnough = g.palmCenter.distanceTo(head) > 0.2f
            val wantRay = settings.handRays && h.ray.isValid && g.trackedFrames >= 3 && !g.isFist &&
                !g.isPalmUp && palmAway && farEnough && !h.touch.isNear && h.grab == null
            val dragging = h.rayPointer.captured != null && g.isPinching && g.isTracked
            h.rayPointer.isActive = wantRay || dragging
            h.rayPointer.ray = h.ray.ray

            // Pinch routing, decided when the pinch starts.
            if (g.pinchDown) {
                val rayHasTarget = h.rayPointer.isActive && h.rayPointer.hover != null
                h.pinchToGaze = settings.gazePinch && !rayHasTarget && !h.touch.isNear && h.grab == null
                h.rayPinchArmed = h.rayPointer.isActive && !h.pinchToGaze
            }
            if (!g.isPinching) {
                h.pinchToGaze = false
                h.rayPinchArmed = false
            }
            h.rayPointer.isPressed = g.isPinching && h.rayPinchArmed

            if (g.palmUpTriggered && settings.palmUpLauncher) onPalmUp?.invoke(h)
        }
        gazePinched = hands.any { it.pinchToGaze }
    }

    // ---- grab -------------------------------------------------------------------

    private fun updateGrab(ctx: FrameContext, h: HandState) {
        val g = h.gestures
        val current = h.grab
        if (current != null) {
            if (!current.grabbable.isGrabbed) {
                // Released from outside (scene reset or the other hand took it).
                h.grab = null
                return
            }
            if (!g.isFist || !current.entity.isActive) {
                release(ctx, h, current, throwIt = g.fistUp)
                return
            }
            hold(ctx, h, current)
            return
        }
        if (!g.fistDown) return
        val target = findNearGrabbable(g.palmCenter)
        if (target != null) {
            startGrab(h, target.first, target.second, far = false)
            return
        }
        val recent = h.lastRayHover
        if (recent != null && ctx.time - h.lastRayHoverTime < 0.35 && recent.isActive) {
            val gc = recent.getComponent<GrabbableComponent>()
            if (gc != null) startGrab(h, recent, gc, far = true)
        }
    }

    private fun findNearGrabbable(p: Vec3): Pair<Entity, GrabbableComponent>? {
        var best: Pair<Entity, GrabbableComponent>? = null
        var bestD = Float.MAX_VALUE
        scene.root.forEachInTree { e ->
            val gc = e.getComponent<GrabbableComponent>() ?: return@forEachInTree
            if (!e.isActive) return@forEachInTree
            val d = e.worldPose.position.distanceTo(p) - gc.boundingRadius(e)
            if (d < NEAR_GRAB_M && d < bestD) {
                bestD = d
                best = e to gc
            }
        }
        return best
    }

    private fun startGrab(h: HandState, e: Entity, gc: GrabbableComponent, far: Boolean) {
        // Steal it from the other hand if needed.
        for (o in hands) if (o !== h && o.grab?.entity === e) o.grab = null
        val g = h.gestures
        val objPose = e.worldPose
        val handPose = Pose(g.palmCenter, g.palmRotation)
        val ray = h.ray.ray
        val farDist = if (far) h.lastRayHoverDistance else 0f
        val rayPoint = ray.at(farDist)
        h.grab = Grab(
            entity = e, grabbable = gc, isFar = far,
            handFromObject = handPose.inverse() * objPose,
            farDistance = farDist, farOffset = objPose.position - rayPoint, handStart = g.palmCenter,
        )
        gc.setGrabbed(e, true)
        Log.i(TAG, "${h.side} grab ${e.name} (${if (far) "far %.2fm".format(farDist) else "near"})")
    }

    private fun hold(ctx: FrameContext, h: HandState, grab: Grab) {
        val g = h.gestures
        val e = grab.entity
        val cur = e.worldPose
        val target = if (!grab.isFar) {
            Pose(g.palmCenter, g.palmRotation) * grab.handFromObject
        } else {
            // Ray-attached; pushing/pulling the hand along the ray moves the object 3x.
            val ray = h.ray.ray
            val push = (g.palmCenter - grab.handStart) dot ray.direction
            val dist = (grab.farDistance + push * 3f).coerceIn(0.25f, 6f)
            Pose(ray.at(dist) + grab.farOffset, cur.rotation)
        }
        val a = 1f - exp(-ctx.dt / 0.03f)
        val b = 1f - exp(-ctx.dt / 0.06f)
        e.setWorldPose(Pose(Vec3.lerp(cur.position, target.position, a), Quat.slerp(cur.rotation, target.rotation, b)))
    }

    private fun release(ctx: FrameContext, h: HandState, grab: Grab, throwIt: Boolean) {
        h.grab = null
        val g = h.gestures
        grab.grabbable.setGrabbed(grab.entity, false)
        val body = grab.entity.getComponent<PhysicsBody>()
        if (body != null) {
            // Released by opening the hand: peak speed of the last ~120 ms. Lost tracking: last ~350 ms.
            val window = if (throwIt && g.isTracked) 0.12 else 0.35
            var v = g.peakVelocity(ctx.time, window)
            if (grab.isFar) v = v * 2f
            if (v.length() > MAX_THROW) v = v.normalized() * MAX_THROW
            var w = g.angularVelocity(0.1)
            if (w.length() > 15f) w = w.normalized() * 15f
            body.velocity = v
            body.angularVelocity = w
            body.isDynamic = true
            Log.i(TAG, "${h.side} release ${grab.entity.name} v=%.2f m/s".format(v.length()))
        }
    }

    /** Drops everything (e.g. when the scene is reset). */
    fun releaseAll(ctx: FrameContext) {
        for (h in hands) h.grab?.let { release(ctx, h, it, throwIt = false) }
    }

    // ---- visuals ----------------------------------------------------------------

    fun draw(list: DrawList, ctx: FrameContext) {
        for (h in hands) {
            val g = h.gestures
            val highlight = when {
                h.grab != null || g.isFist -> 1f
                else -> g.pinchStrength * 0.8f
            }
            HandRenderer.draw(list, h.hand, highlight)
            if (h.rayPointer.isActive) {
                PointerVisuals.drawRay(list, h.rayPointer)
                if (h.rayPointer.hover != null) PointerVisuals.drawReticle(list, ctx, h.rayPointer)
            }
            if (h.touch.isNear) drawTouchCursor(list, h.touch)
            if (g.isPalmUp && settings.palmUpLauncher) drawPalmUpProgress(list, ctx, g)
        }
    }

    private fun drawTouchCursor(list: DrawList, t: DirectTouch) {
        val d = t.distance.coerceIn(0f, t.nearM)
        val r = 0.005f + d * 0.12f
        val color = if (t.isTouching) TOUCH_COLOR else Color(1f, 1f, 1f, 0.35f + 0.55f * (1f - d / t.nearM))
        val pose = Pose(t.surfacePoint + t.surfaceNormal * 0.002f, Quat.lookRotation(-t.surfaceNormal))
        list.add(DrawKind.UNLIT, MeshId.RING, pose, Vec3.uniform(r), color, DrawFlags.TRANSPARENT)
        if (t.isTouching) list.add(DrawKind.UNLIT, MeshId.SPHERE, pose, Vec3(r * 0.45f, r * 0.45f, 0.001f), color, DrawFlags.TRANSPARENT)
    }

    /** Ring above the palm that fills while the palm-up dwell runs. */
    private fun drawPalmUpProgress(list: DrawList, ctx: FrameContext, g: HandGestures) {
        val p = g.palmCenter + g.palmNormal * 0.06f
        val toEye = (ctx.head.position - p).normalized()
        val k = (g.palmUpSeconds / g.palmUpDwellS).coerceIn(0f, 1f)
        val pose = Pose(p, Quat.lookRotation(-toEye))
        list.add(DrawKind.UNLIT, MeshId.RING, pose, Vec3.uniform(0.022f), Color(1f, 1f, 1f, 0.35f), DrawFlags.OVERLAY)
        list.add(DrawKind.UNLIT, MeshId.SPHERE, pose, Vec3.uniform(0.004f + 0.012f * k), TOUCH_COLOR, DrawFlags.OVERLAY)
    }

    private fun logEdges(h: HandState) {
        val g = h.gestures
        if (g.pinchDown) Log.i(TAG, "${h.side} pinch down %.1f cm".format(g.pinchDistance * 100f))
        if (g.pinchUp) Log.i(TAG, "${h.side} pinch up %.1f cm".format(g.pinchDistance * 100f))
        if (g.fistDown) Log.i(TAG, "${h.side} fist (curl %.2f %.2f %.2f %.2f)".format(g.curl[0], g.curl[1], g.curl[2], g.curl[3]))
        if (g.fistUp) Log.i(TAG, "${h.side} fist released")
        if (g.palmUpTriggered) Log.i(TAG, "${h.side} palm up")
    }

    companion object {
        private const val TAG = "note8vr.Input"
        private const val NEAR_GRAB_M = 0.07f
        private const val MAX_THROW = 7f
        private val TOUCH_COLOR = Color(0.55f, 0.75f, 1f, 0.95f)
    }
}
