package dev.note8vr.tracking

import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp

/**
 * Fuses the low-latency Cardboard rotation with ARCore's position.
 *
 * Frames:
 *  - Cardboard world (C): render world, gravity aligned, yaw set by the
 *    Cardboard head tracker (and its recenter).
 *  - ARCore world (A): gravity aligned, arbitrary yaw/origin.
 *
 * Both share gravity, so C = Ry(yawOffset) * (A - origin). The yaw offset
 * is estimated from (Cardboard head yaw - ARCore head yaw) and tracked with
 * a slow low-pass filter (only while the head turns slowly, so the time skew
 * between the two sources does not leak in). Large disagreements (recenter,
 * relocalization) snap immediately.
 */
class HeadPoseFusion {
    /** Head center in the physical camera frame (camera GL axes: x right, y up, z towards the user). */
    @Volatile var cameraToHeadOffset = Vec3(0.069f, 0f, 0.09f)
    @Volatile var eyeHeight = 1.4f
    /** 0 disables linear prediction of the ARCore position. */
    @Volatile var predictionScale = 1f
    /** Assumed capture-to-arrival latency of ARCore frames. */
    var assumedLatencyNs = 35_000_000L

    var yawOffset = 0f
        private set
    var hasPosition = false
        private set

    private var yawInitialized = false
    private var origin: Vec3? = null
    /** Head position in A of the latest tracked frame. */
    private var lastHeadA: Vec3? = null
    private var lastFrameTimestamp = 0L
    private var lastArrivalNs = 0L
    private var velocityA = Vec3.ZERO
    /** Continuity correction added when ARCore jumps (relocalization). */
    private var jumpCorrection = Vec3.ZERO
    /** Last fused head position in C (held when tracking is lost). */
    private var lastHeadC: Vec3? = null
    private var yawQuat = Quat.IDENTITY

    private var recenterRequested = false

    fun requestRecenter() { recenterRequested = true }

    /** Physical camera pose (A) -> head pose (A). */
    fun headFromCamera(cameraA: Pose): Pose = Pose(cameraA.transformPoint(cameraToHeadOffset), cameraA.rotation)

    /**
     * Feed one new ARCore frame (GL thread).
     * @param cameraA physical camera pose in ARCore world
     * @param cardboardRotation current Cardboard head rotation (C)
     * @param angularSpeed head angular speed in rad/s (from Cardboard)
     */
    fun onArFrame(cameraA: Pose, frameTimestampNs: Long, arrivalNs: Long, cardboardRotation: Quat, angularSpeed: Float, dt: Float) {
        val headA = headFromCamera(cameraA)
        val measured = wrap(cardboardRotation.yaw() - headA.rotation.yaw())
        if (!yawInitialized || recenterRequested) {
            yawOffset = measured
            yawInitialized = true
        } else {
            val err = wrap(measured - yawOffset)
            if (abs(err) > SNAP_RAD) {
                yawOffset = measured
            } else if (angularSpeed < SLOW_TURN_RAD_S) {
                val alpha = 1f - exp(-dt / YAW_TIME_CONSTANT_S)
                yawOffset = wrap(yawOffset + err * alpha)
            }
        }
        yawQuat = Quat.fromYaw(yawOffset)

        if (origin == null || recenterRequested) {
            origin = headA.position
            jumpCorrection = Vec3.ZERO
            velocityA = Vec3.ZERO
            lastHeadA = null
        }
        recenterRequested = false

        val prev = lastHeadA
        if (prev != null && lastFrameTimestamp != 0L) {
            val frameDt = (frameTimestampNs - lastFrameTimestamp) / 1e9f
            val step = headA.position - prev
            if (step.length() > JUMP_METERS) {
                // Tracking jumped (relocalized): keep the user where they were.
                jumpCorrection = jumpCorrection - yawQuat.rotate(step)
                velocityA = Vec3.ZERO
            } else if (frameDt in 0.005f..0.2f) {
                val v = step / frameDt
                velocityA = Vec3.lerp(velocityA, v, 0.35f)
            }
        }
        lastHeadA = headA.position
        lastFrameTimestamp = frameTimestampNs
        lastArrivalNs = arrivalNs
        hasPosition = true
    }

    /** Tracking lost: the position is held until it comes back. */
    fun onTrackingLost() {
        hasPosition = false
        velocityA = Vec3.ZERO
    }

    /** Converts a point from ARCore world to render world. */
    fun arToRender(p: Vec3): Vec3 {
        val o = origin ?: return p + Vec3(0f, eyeHeight, 0f)
        return yawQuat.rotate(p - o) + jumpCorrection + Vec3(0f, eyeHeight, 0f)
    }

    fun arToRender(pose: Pose): Pose = Pose(arToRender(pose.position), (yawQuat * pose.rotation).normalized())

    /**
     * Final render head pose for a frame predicted at [predictedNs] (same
     * clock as the arrival timestamps). Rotation always comes from Cardboard.
     */
    fun headPose(cardboardHead: Pose, predictedNs: Long, sixDof: Boolean): Pose {
        if (!sixDof) {
            lastHeadC = null
            return Pose(cardboardHead.position + Vec3(0f, eyeHeight, 0f), cardboardHead.rotation)
        }
        val headA = lastHeadA
        val pos = if (hasPosition && headA != null) {
            val aheadS = ((predictedNs - lastArrivalNs + assumedLatencyNs) / 1e9f).coerceIn(0f, MAX_PREDICTION_S)
            val predicted = headA + velocityA * (aheadS * predictionScale)
            arToRender(predicted).also { lastHeadC = it }
        } else {
            lastHeadC ?: Vec3(0f, eyeHeight, 0f)
        }
        return Pose(pos, cardboardHead.rotation)
    }

    fun reset() {
        yawInitialized = false
        origin = null
        lastHeadA = null
        lastHeadC = null
        hasPosition = false
        velocityA = Vec3.ZERO
        jumpCorrection = Vec3.ZERO
    }

    companion object {
        private const val SNAP_RAD = (25.0 * PI / 180.0).toFloat()
        private const val SLOW_TURN_RAD_S = (25.0 * PI / 180.0).toFloat()
        private const val YAW_TIME_CONSTANT_S = 2.5f
        private const val JUMP_METERS = 0.3f
        private const val MAX_PREDICTION_S = 0.1f

        fun wrap(a: Float): Float {
            var x = a
            val twoPi = (2 * PI).toFloat()
            while (x > PI) x -= twoPi
            while (x < -PI) x += twoPi
            return x
        }
    }
}
