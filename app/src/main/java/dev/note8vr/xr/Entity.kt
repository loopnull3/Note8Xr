package dev.note8vr.xr

import dev.note8vr.math.Pose
import dev.note8vr.math.Ray
import dev.note8vr.math.Vec3
import dev.note8vr.render.DrawList

/** Behaviour attached to an [Entity] (SceneCore-style components). */
interface Component {
    fun onAttach(entity: Entity) {}
    fun onDetach(entity: Entity) {}
    fun onUpdate(entity: Entity, ctx: FrameContext) {}
}

/** Shape used for ray/touch hit testing, expressed in the entity's local space (before scale). */
sealed class Collider {
    data class Box(val halfExtents: Vec3) : Collider()
    data class Sphere(val radius: Float) : Collider()
    /** Quad in the local XY plane facing +Z. */
    data class Quad(val width: Float, val height: Float) : Collider()
}

data class HitResult(val entity: Entity, val distance: Float, val point: Vec3, val u: Float = Float.NaN, val v: Float = Float.NaN)

/**
 * Node of the spatial scene graph. Poses are local to the parent; [worldPose]
 * composes them. Mirrors the shape of androidx.xr.scenecore.Entity.
 */
open class Entity(val name: String = "entity") {
    var localPose: Pose = Pose.IDENTITY
    var localScale: Vec3 = Vec3.ONE
    var isEnabled = true
    open var collider: Collider? = null

    var parent: Entity? = null
        private set
    private val childList = ArrayList<Entity>()
    val children: List<Entity> get() = childList
    private val componentList = ArrayList<Component>()
    val components: List<Component> get() = componentList

    val worldPose: Pose
        get() = parent?.let { it.worldPose * localPose } ?: localPose

    val worldScale: Vec3
        get() = parent?.let { it.worldScale.mul(localScale) } ?: localScale

    fun setWorldPose(pose: Pose) {
        localPose = parent?.worldPose?.inverse()?.times(pose) ?: pose
    }

    /** True if this entity and all its ancestors are enabled. */
    val isActive: Boolean
        get() = isEnabled && (parent?.isActive ?: true)

    fun <T : Entity> addChild(child: T): T {
        child.parent?.removeChild(child)
        child.parent = this
        childList.add(child)
        return child
    }

    fun removeChild(child: Entity) {
        if (childList.remove(child)) child.parent = null
    }

    fun addComponent(component: Component): Entity {
        componentList.add(component)
        component.onAttach(this)
        return this
    }

    fun removeComponent(component: Component) {
        if (componentList.remove(component)) component.onDetach(this)
    }

    inline fun <reified T : Component> getComponent(): T? = components.firstOrNull { it is T } as T?

    /** Per-frame logic for this entity only. */
    open fun onUpdate(ctx: FrameContext) {}

    /** Emits draw records for this entity only. */
    open fun onDraw(list: DrawList, ctx: FrameContext) {}

    fun updateTree(ctx: FrameContext) {
        if (!isEnabled) return
        for (c in componentList) c.onUpdate(this, ctx)
        onUpdate(ctx)
        // Copy: children may be added/removed while updating.
        for (child in childList.toTypedArray()) child.updateTree(ctx)
    }

    fun drawTree(list: DrawList, ctx: FrameContext) {
        if (!isEnabled) return
        onDraw(list, ctx)
        for (child in childList) child.drawTree(list, ctx)
    }

    /** Ray test against this entity's collider (not its children). */
    open fun hitTest(ray: Ray): HitResult? {
        val c = collider ?: return null
        val pose = worldPose
        val s = worldScale
        return when (c) {
            is Collider.Box -> ray.intersectBox(pose, c.halfExtents.mul(s))?.let { HitResult(this, it, ray.at(it)) }
            is Collider.Sphere -> ray.intersectSphere(pose.position, c.radius * maxOf(s.x, s.y, s.z))
                ?.let { HitResult(this, it, ray.at(it)) }
            is Collider.Quad -> ray.intersectQuad(pose, c.width * s.x, c.height * s.y)
                ?.let { HitResult(this, it.distance, ray.at(it.distance), it.u, it.v) }
        }
    }

    /** Closest hit among this subtree's active, interactable entities. */
    fun hitTestTree(ray: Ray, filter: (Entity) -> Boolean = { true }): HitResult? {
        if (!isEnabled) return null
        var best: HitResult? = if (filter(this)) hitTest(ray) else null
        for (child in childList) {
            val h = child.hitTestTree(ray, filter) ?: continue
            if (best == null || h.distance < best.distance) best = h
        }
        return best
    }

    /** Visits every entity of the subtree (enabled or not). */
    fun forEachInTree(action: (Entity) -> Unit) {
        action(this)
        for (child in childList.toTypedArray()) child.forEachInTree(action)
    }
}

/**
 * Receives [InputEvent]s targeted at its entity (SceneCore InteractableComponent).
 * [acceptsDirectTouch]: a [Collider.Quad] that can be poked with the index fingertip.
 */
class InteractableComponent(
    val acceptsDirectTouch: Boolean = false,
    private val listener: (Entity, InputEvent) -> Unit,
) : Component {
    fun dispatch(entity: Entity, event: InputEvent) = listener(entity, event)
}
