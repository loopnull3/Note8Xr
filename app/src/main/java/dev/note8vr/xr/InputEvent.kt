package dev.note8vr.xr

import dev.note8vr.math.Ray
import dev.note8vr.math.Vec3

/**
 * Spatial input event delivered to entities with an [InteractableComponent].
 * Modeled after androidx.xr.scenecore.InputEvent (source / pointer type /
 * action / ray / hit info) so the code can later be moved onto SceneCore.
 */
data class InputEvent(
    val source: Source,
    val pointer: Pointer,
    val action: Action,
    val ray: Ray,
    /** Hit point on the target entity in world space, if any. */
    val hitPoint: Vec3?,
    val hitDistance: Float,
    /** Hit point in panel uv (0..1, v up) when the target is a quad/panel. */
    val u: Float = Float.NaN,
    val v: Float = Float.NaN,
    val timestampMs: Long = android.os.SystemClock.uptimeMillis(),
) {
    enum class Source { HEAD_GAZE, HAND_RAY, DIRECT_TOUCH, SCREEN }
    enum class Pointer { DEFAULT, LEFT, RIGHT }
    enum class Action { HOVER_ENTER, HOVER_MOVE, HOVER_EXIT, DOWN, MOVE, UP, CANCEL }
}
