package dev.note8vr.input

import dev.note8vr.math.Ray
import dev.note8vr.math.Vec3
import dev.note8vr.xr.Entity
import dev.note8vr.xr.FrameContext
import dev.note8vr.xr.HitResult
import dev.note8vr.xr.InputEvent
import dev.note8vr.xr.InteractableComponent
import dev.note8vr.xr.XrScene

/** One spatial pointer (gaze, a hand ray, ...) and its hover/press state. */
class SpatialPointer(val source: InputEvent.Source, val pointer: InputEvent.Pointer) {
    /** False when the pointer is not available this frame (e.g. hand not tracked). */
    var isActive = false
    var ray = Ray(Vec3.ZERO, Vec3.FORWARD)
    var isPressed = false
    /** When set, only this entity is hit-tested (direct touch pins the pointer to one panel). */
    var targetOverride: Entity? = null
    var hover: HitResult? = null
        internal set
    /** Entity that received DOWN and keeps receiving MOVE until UP. */
    var captured: Entity? = null
        internal set
    internal var wasPressed = false
    internal var hoverEntity: Entity? = null
}

/**
 * Routes pointers to entities with an [InteractableComponent]: hover
 * enter/move/exit, and down/move/up with capture (drag) semantics.
 */
class InputSystem(private val scene: XrScene) {
    val gaze = SpatialPointer(InputEvent.Source.HEAD_GAZE, InputEvent.Pointer.DEFAULT)
    private val pointers = ArrayList<SpatialPointer>().apply { add(gaze) }
    val allPointers: List<SpatialPointer> get() = pointers

    fun addPointer(p: SpatialPointer) { pointers.add(p) }

    /** True if any pointer currently holds [entity] captured (pressed on it). */
    fun isCaptured(entity: Entity) = pointers.any { it.captured === entity }

    fun update(ctx: FrameContext) {
        // Head gaze always follows the head.
        gaze.ray = Ray(ctx.head.position, ctx.head.forward)
        for (p in pointers) process(p)
    }

    private fun process(p: SpatialPointer) {
        if (!p.isActive) {
            // Release everything this pointer held.
            p.captured?.let { send(it, p, InputEvent.Action.CANCEL, null) }
            p.captured = null
            p.hoverEntity?.let { send(it, p, InputEvent.Action.HOVER_EXIT, null) }
            p.hoverEntity = null
            p.hover = null
            p.wasPressed = false
            return
        }

        val captured = p.captured
        val override = p.targetOverride
        val hit = when {
            captured != null -> captured.hitTest(p.ray) ?: projectOnto(captured, p.ray)
            override != null -> override.hitTest(p.ray)
            else -> scene.hitTest(p.ray)
        }
        p.hover = hit

        // Hover transitions (frozen while captured).
        if (captured == null) {
            val newHover = hit?.entity
            if (newHover !== p.hoverEntity) {
                p.hoverEntity?.let { send(it, p, InputEvent.Action.HOVER_EXIT, null) }
                newHover?.let { send(it, p, InputEvent.Action.HOVER_ENTER, hit) }
                p.hoverEntity = newHover
            } else if (newHover != null) {
                send(newHover, p, InputEvent.Action.HOVER_MOVE, hit)
            }
        }

        // Press transitions.
        if (p.isPressed && !p.wasPressed) {
            val target = hit?.entity
            if (target != null) {
                p.captured = target
                send(target, p, InputEvent.Action.DOWN, hit)
            }
        } else if (p.isPressed && captured != null) {
            send(captured, p, InputEvent.Action.MOVE, hit)
        } else if (!p.isPressed && p.wasPressed) {
            captured?.let { send(it, p, InputEvent.Action.UP, hit) }
            p.captured = null
        }
        p.wasPressed = p.isPressed
    }

    /** While dragging, keep reporting a point at the original distance even if the ray left the entity. */
    private fun projectOnto(entity: Entity, ray: Ray): HitResult {
        val d = ray.origin.distanceTo(entity.worldPose.position)
        return HitResult(entity, d, ray.at(d))
    }

    private fun send(target: Entity, p: SpatialPointer, action: InputEvent.Action, hit: HitResult?) {
        val handler = target.getComponent<InteractableComponent>() ?: return
        handler.dispatch(
            target,
            InputEvent(
                source = p.source, pointer = p.pointer, action = action, ray = p.ray,
                hitPoint = hit?.point, hitDistance = hit?.distance ?: Float.NaN,
                u = hit?.u ?: Float.NaN, v = hit?.v ?: Float.NaN,
            ),
        )
    }
}
