package dev.note8vr.input

import dev.note8vr.hands.HandJoint
import dev.note8vr.hands.Handedness
import dev.note8vr.hands.TrackedHand
import dev.note8vr.math.Quat
import dev.note8vr.math.Vec3
import dev.note8vr.xr.FrameContext
import kotlin.math.acos

/**
 * Per-hand gesture recognition on the filtered 3D joints:
 *  - pinch (thumb tip to index tip) with hysteresis: enter < [pinchEnterM], release > [pinchExitM]
 *  - fist (index + middle and ring or pinky curled), suppresses pinch
 *  - palm up (palm normal towards the sky), with a dwell trigger
 *  - palm frame (center, normal, rotation) and velocity for grabbing/throwing
 *
 * Edge flags ([pinchDown], [pinchUp], [fistDown], [fistUp], [palmUpTriggered])
 * are true for exactly one frame.
 */
class HandGestures(val hand: TrackedHand) {
    val handedness: Handedness get() = hand.handedness

    var isTracked = false
        private set
    /** Frames since tracking (re)started. */
    var trackedFrames = 0
        private set

    // Pinch
    var pinchEnterM = 0.020f
    var pinchExitM = 0.035f
    var pinchDistance = Float.NaN
        private set
    /** 0 = open (at or above the release distance), 1 = closed (at or below the enter distance). */
    var pinchStrength = 0f
        private set
    var isPinching = false
        private set
    var pinchDown = false
        private set
    var pinchUp = false
        private set
    /** [FrameContext.time] of the last pinch state change (ray stabilization). */
    var lastPinchChange = -10.0
        private set
    var pinchPoint = Vec3.ZERO
        private set

    // Fist
    var isFist = false
        private set
    var fistDown = false
        private set
    var fistUp = false
        private set
    /**
     * Fingertip-to-MCP distance over palm length (wrist to middle MCP) per finger
     * (index, middle, ring, pinky): ~1.0 extended, ~0.7 index in a pinch, ~0.4 curled into a fist.
     */
    val curl = FloatArray(4)

    // Palm
    var palmCenter = Vec3.ZERO
        private set
    /** Unit normal out of the palm (the side the fingers close towards). */
    var palmNormal = Vec3.UP
        private set
    /** -Z along the fingers, +Y out of the palm. */
    var palmRotation = Quat.IDENTITY
        private set
    var isPalmUp = false
        private set
    var palmUpSeconds = 0f
        private set
    var palmUpTriggered = false
        private set
    private var palmUpFired = false
    var palmUpDwellS = 0.5f

    val indexTip: Vec3 get() = hand.joints[HandJoint.INDEX_TIP]
    val indexMcp: Vec3 get() = hand.joints[HandJoint.INDEX_MCP]
    val wrist: Vec3 get() = hand.joints[HandJoint.WRIST]

    // Short position/rotation history for release velocity.
    private val histT = DoubleArray(HISTORY)
    private val histP = Array(HISTORY) { Vec3.ZERO }
    private val histQ = Array(HISTORY) { Quat.IDENTITY }
    private var histCount = 0
    private var histNext = 0
    private val velT = DoubleArray(VEL_HISTORY)
    private val velV = Array(VEL_HISTORY) { Vec3.ZERO }
    private var velCount = 0
    private var velNext = 0

    fun update(ctx: FrameContext) {
        pinchDown = false; pinchUp = false
        fistDown = false; fistUp = false
        palmUpTriggered = false

        if (!hand.isTracked) {
            if (isTracked) onLost(ctx)
            return
        }
        isTracked = true
        trackedFrames++
        if (trackedFrames == 1) {
            histCount = 0
            velCount = 0
        }
        val j = hand.joints

        // Palm frame.
        val w = j[HandJoint.WRIST]
        val a = j[HandJoint.INDEX_MCP] - w
        val b = j[HandJoint.PINKY_MCP] - w
        // Right hand: (index - wrist) x (pinky - wrist) points out of the palm; mirrored for the left.
        val n = (if (handedness == Handedness.RIGHT) a cross b else b cross a).normalized()
        if (n != Vec3.ZERO) palmNormal = n
        palmCenter = (w + j[HandJoint.INDEX_MCP] + j[HandJoint.MIDDLE_MCP] * 2f + j[HandJoint.PINKY_MCP]) * 0.2f
        val fingers = (j[HandJoint.MIDDLE_MCP] - w).normalized()
        if (fingers != Vec3.ZERO) palmRotation = Quat.lookRotation(fingers, palmNormal)

        // Finger extension ratios.
        val palmLength = j[HandJoint.MIDDLE_MCP].distanceTo(w)
        for (f in 0 until 4) {
            curl[f] = if (palmLength > 1e-3f) j[TIPS[f]].distanceTo(j[MCPS[f]]) / palmLength else 1f
        }
        val wasFist = isFist
        isFist = if (!isFist) {
            curl[0] < FIST_ENTER && curl[1] < FIST_ENTER + 0.05f &&
                (curl[2] < FIST_ENTER + 0.1f || curl[3] < FIST_ENTER + 0.1f) && trackedFrames >= MIN_FRAMES
        } else {
            !(curl[0] > FIST_EXIT || curl[1] > FIST_EXIT + 0.05f)
        }
        if (isFist && !wasFist) fistDown = true
        if (!isFist && wasFist) fistUp = true

        // Pinch (hysteresis), never while making a fist.
        val thumb = j[HandJoint.THUMB_TIP]
        val index = j[HandJoint.INDEX_TIP]
        pinchDistance = thumb.distanceTo(index)
        pinchPoint = (thumb + index) * 0.5f
        pinchStrength = ((pinchExitM - pinchDistance) / (pinchExitM - pinchEnterM)).coerceIn(0f, 1f)
        val wasPinching = isPinching
        isPinching = when {
            isFist -> false
            isPinching -> pinchDistance < pinchExitM
            else -> pinchDistance < pinchEnterM && trackedFrames >= MIN_FRAMES
        }
        if (isPinching != wasPinching) {
            lastPinchChange = ctx.time
            if (isPinching) pinchDown = true else pinchUp = true
        }

        // Palm up: normal towards the sky, open hand, held for the dwell time.
        val up = palmNormal.y
        isPalmUp = if (!isPalmUp) up > 0.72f && !isFist && curl[1] > OPEN_MIN else up > 0.5f && !isFist
        if (isPalmUp) {
            palmUpSeconds += ctx.dt
            if (!palmUpFired && palmUpSeconds >= palmUpDwellS) {
                palmUpFired = true
                palmUpTriggered = true
            }
        } else {
            palmUpSeconds = 0f
            palmUpFired = false
        }

        histT[histNext] = ctx.time
        histP[histNext] = palmCenter
        histQ[histNext] = palmRotation
        histNext = (histNext + 1) % HISTORY
        if (histCount < HISTORY) histCount++

        velT[velNext] = ctx.time
        velV[velNext] = velocity(0.08)
        velNext = (velNext + 1) % VEL_HISTORY
        if (velCount < VEL_HISTORY) velCount++
    }

    /**
     * Fastest recent palm velocity within [windowS] before [now]: a throw is
     * released near peak speed, and when the hand leaves the camera view the
     * last samples are only the held prediction.
     */
    fun peakVelocity(now: Double, windowS: Double): Vec3 {
        var best = Vec3.ZERO
        for (i in 0 until velCount) {
            val idx = (velNext - 1 - i + VEL_HISTORY) % VEL_HISTORY
            if (now - velT[idx] > windowS) break
            if (velV[idx].lengthSq() > best.lengthSq()) best = velV[idx]
        }
        return best
    }

    private fun onLost(ctx: FrameContext) {
        isTracked = false
        trackedFrames = 0
        if (isPinching) {
            isPinching = false
            pinchUp = true
            lastPinchChange = ctx.time
        }
        if (isFist) {
            isFist = false
            fistUp = true
        }
        isPalmUp = false
        palmUpSeconds = 0f
        palmUpFired = false
    }

    /** Palm velocity (m/s) over roughly the last [windowS] seconds. */
    fun velocity(windowS: Double = 0.1): Vec3 {
        if (histCount < 2) return Vec3.ZERO
        val newest = (histNext - 1 + HISTORY) % HISTORY
        val tNow = histT[newest]
        var oldest = newest
        for (i in 1 until histCount) {
            val idx = (newest - i + HISTORY) % HISTORY
            oldest = idx
            if (tNow - histT[idx] >= windowS) break
        }
        val dt = (tNow - histT[oldest]).toFloat()
        return if (dt > 1e-3f) (histP[newest] - histP[oldest]) / dt else Vec3.ZERO
    }

    /** Palm angular velocity (world axis * rad/s) over roughly the last [windowS] seconds. */
    fun angularVelocity(windowS: Double = 0.1): Vec3 {
        if (histCount < 2) return Vec3.ZERO
        val newest = (histNext - 1 + HISTORY) % HISTORY
        val tNow = histT[newest]
        var oldest = newest
        for (i in 1 until histCount) {
            val idx = (newest - i + HISTORY) % HISTORY
            oldest = idx
            if (tNow - histT[idx] >= windowS) break
        }
        val dt = (tNow - histT[oldest]).toFloat()
        if (dt <= 1e-3f) return Vec3.ZERO
        var d = (histQ[newest] * histQ[oldest].conjugate()).normalized()
        if (d.w < 0f) d = dev.note8vr.math.Quat(-d.x, -d.y, -d.z, -d.w)
        val angle = 2f * acos(d.w.coerceIn(-1f, 1f))
        val axis = Vec3(d.x, d.y, d.z).normalized()
        if (axis == Vec3.ZERO) return Vec3.ZERO
        return axis * (angle / dt)
    }

    companion object {
        private const val HISTORY = 16
        private const val VEL_HISTORY = 32
        private const val MIN_FRAMES = 3
        private const val FIST_ENTER = 0.5f
        private const val FIST_EXIT = 0.65f
        private const val OPEN_MIN = 0.75f
        private val MCPS = intArrayOf(HandJoint.INDEX_MCP, HandJoint.MIDDLE_MCP, HandJoint.RING_MCP, HandJoint.PINKY_MCP)
        private val TIPS = intArrayOf(HandJoint.INDEX_TIP, HandJoint.MIDDLE_TIP, HandJoint.RING_TIP, HandJoint.PINKY_TIP)
    }
}
