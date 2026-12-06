package dev.note8vr.input

import dev.note8vr.hands.Handedness
import dev.note8vr.math.Quat
import dev.note8vr.math.Ray
import dev.note8vr.math.Vec3
import dev.note8vr.xr.FrameContext
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.exp
import kotlin.math.max

/**
 * Estimated torso for hand rays: the torso yaw follows the head yaw outside a
 * dead zone (and slowly inside it), the shoulders hang below and behind the
 * head along that yaw. Head pitch/roll do not move the shoulders.
 */
class BodyModel {
    var yaw = 0f
        private set
    private var initialized = false

    /** Shoulder offsets from the head in the torso frame (x right, y up, z back), meters. */
    var shoulderWidth = 0.17f
    var shoulderDrop = 0.21f
    var shoulderBack = 0.06f

    fun update(ctx: FrameContext) {
        val headYaw = ctx.head.rotation.yaw()
        if (!initialized) {
            yaw = headYaw
            initialized = true
            return
        }
        var d = wrap(headYaw - yaw)
        if (d > DEAD_ZONE) yaw += d - DEAD_ZONE else if (d < -DEAD_ZONE) yaw += d + DEAD_ZONE
        d = wrap(headYaw - yaw)
        yaw = wrap(yaw + d * (1f - exp(-ctx.dt / FOLLOW_S)))
    }

    fun reset() {
        initialized = false
    }

    fun shoulder(ctx: FrameContext, side: Handedness): Vec3 {
        val x = if (side == Handedness.LEFT) -shoulderWidth else shoulderWidth
        return ctx.head.position + Quat.fromYaw(yaw).rotate(Vec3(x, -shoulderDrop, shoulderBack))
    }

    private fun wrap(a: Float): Float {
        var r = a
        while (r > PI) r -= (2 * PI).toFloat()
        while (r < -PI) r += (2 * PI).toFloat()
        return r
    }

    companion object {
        private val DEAD_ZONE = Math.toRadians(30.0).toFloat()
        private const val FOLLOW_S = 1.5f
    }
}

/**
 * Far-pointing ray of one hand: from the estimated shoulder through the index
 * MCP, starting at the hand. The direction is smoothed adaptively (heavier when
 * the hand is still, lighter when it moves) and held steadier right after a
 * pinch starts or ends, because pinching shifts the MCP slightly and would
 * otherwise kick the ray off the target.
 */
class HandRay {
    var ray = Ray(Vec3.ZERO, Vec3.FORWARD)
        private set
    var isValid = false
        private set
    private var dir: Vec3? = null

    fun update(ctx: FrameContext, g: HandGestures, shoulder: Vec3) {
        if (!g.isTracked) {
            isValid = false
            dir = null
            return
        }
        val anchor = g.indexMcp
        val raw = (anchor - shoulder).normalized()
        if (raw == Vec3.ZERO) return
        val prev = dir
        val d = if (prev == null || ctx.dt <= 0f) raw else {
            val angle = acos((prev dot raw).coerceIn(-1f, 1f))
            val speed = angle / ctx.dt
            var tau = SLOW_TAU + (FAST_TAU - SLOW_TAU) * (speed / FAST_SPEED).coerceIn(0f, 1f)
            if (ctx.time - g.lastPinchChange < PINCH_HOLD_S) tau = max(tau, PINCH_TAU)
            val a = 1f - exp(-ctx.dt / tau)
            (prev + (raw - prev) * a).normalized()
        }
        dir = d
        ray = Ray(anchor + d * 0.03f, d)
        isValid = true
    }

    companion object {
        private const val SLOW_TAU = 0.09f
        private const val FAST_TAU = 0.015f
        private const val FAST_SPEED = 1.5f // rad/s
        private const val PINCH_TAU = 0.25f
        private const val PINCH_HOLD_S = 0.18
    }
}
