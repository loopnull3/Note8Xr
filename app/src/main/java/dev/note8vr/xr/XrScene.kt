package dev.note8vr.xr

import dev.note8vr.math.Ray
import dev.note8vr.render.DrawList

/**
 * Root of everything spatial: the environment plus the entity tree.
 * (Stage 5 splits the content into Home Space / Full Space.)
 */
class XrScene {
    val environment = SpatialEnvironment()
    val root = Entity("root")

    fun update(ctx: FrameContext) {
        environment.update(ctx)
        root.updateTree(ctx)
    }

    fun draw(list: DrawList, ctx: FrameContext) {
        environment.draw(list, ctx)
        root.drawTree(list, ctx)
    }

    /** Closest interactable hit along [ray]. */
    fun hitTest(ray: Ray): HitResult? =
        root.hitTestTree(ray) { it.getComponent<InteractableComponent>() != null }
}
