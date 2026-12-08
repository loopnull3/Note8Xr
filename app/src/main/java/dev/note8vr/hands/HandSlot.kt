package dev.note8vr.hands

import dev.note8vr.math.Vec3
import kotlin.math.exp

/** Hand state as seen by the GL thread for the current render frame. */
class TrackedHand(val handedness: Handedness) {
    var isTracked = false
        private set
    /** Joint positions in the render world (meters). */
    val joints = Array(HandJoint.COUNT) { Vec3.ZERO }
    var score = 0f
        private set
    /** Number of consecutive render frames this hand has been tracked. */
    var trackedFrames = 0
        private set
    /** Latest raw observation (debug overlay). */
    var observation: HandObservation? = null
        private set

    internal fun set(root: Vec3, local: Array<Vec3>, score: Float, obs: HandObservation?) {
        for (i in 0 until HandJoint.COUNT) joints[i] = root + local[i]
        this.score = score
        observation = obs
        isTracked = true
        trackedFrames++
    }

    internal fun setLost() {
        isTracked = false
        trackedFrames = 0
        observation = null
    }

    fun joint(i: Int) = joints[i]
}

/**
 * One hand track: filtering and render-time evaluation. Observations arrive
 * on the MediaPipe thread at the camera/inference rate; [evaluate] runs per
 * render frame.
 *
 *  - Wrist position: [RayKalman] (depth noise along the camera ray smoothed
 *    much harder than sideways noise), predicted from the capture time to the
 *    display time, so the whole camera + inference latency is compensated.
 *    The prediction is damped (time constant [evaluate]'s tau) and fades out
 *    at low speed so a still hand does not shake.
 *  - Shape: One Euro per joint, then constrained to this user's bone lengths
 *    (running average), so fingers do not stretch and shrink frame to frame.
 *  - A new track is shown only after [CONFIRM_HITS] observations (no
 *    single-frame ghost hands).
 */
class HandSlot {
    private val kalman = RayKalman(accelNoise = ACCEL_NOISE)
    private val localFilters = Array(HandJoint.COUNT) { OneEuroFilter3(minCutoff = 2.5f, beta = 12f) }
    private val boneLength = FloatArray(HandJoint.COUNT)
    private var boneSamples = 0
    private val filtered = Array(HandJoint.COUNT) { Vec3.ZERO }
    private val local = Array(HandJoint.COUNT) { Vec3.ZERO }

    private var arrivalNs = 0L
    private var captureBootNs = 0L
    private var score = 0f
    private var hasSample = false
    private var newSample = false
    private var lastObservation: HandObservation? = null
    /** Consecutive observations of this track. */
    var hits = 0
        private set
    /** > 0 when MediaPipe's labels agree with the side this track is on, < 0 when they disagree. */
    var labelEvidence = 0f
        private set

    private var correction = Vec3.ZERO
    private var lastDisplayedRoot: Vec3? = null

    /** Palm center in the image of the last observation (0..1). */
    @Volatile var imageX = 0.5f
        private set
    @Volatile var imageY = 0.5f
        private set
    /** Render time when the hand was last lost (0 = never), and whether it left through an image edge. */
    @Volatile var lostAtNs = 0L
        private set
    @Volatile var lostAtEdge = false
        private set
    /** Smoothed capture-to-display time of the shown hand (ms). */
    @Volatile var displayLatencyMs = 0f
        private set

    /** True while observations keep coming (the track can take the next one). */
    @Synchronized
    fun isActive(atBootNs: Long) = hasSample && atBootNs - captureBootNs in -RESET_GAP_NS..RESET_GAP_NS

    /** Wrist position extrapolated to [atBootNs] (association gate center). */
    @Synchronized
    fun predictedRoot(atBootNs: Long): Vec3 {
        val ahead = ((atBootNs - captureBootNs) / 1e9).coerceIn(0.0, 0.2)
        return kalman.predict(ahead)
    }

    @Synchronized
    fun push(obs: HandObservation, labelAgrees: Boolean?) {
        if (hasSample && (obs.captureBootNs - captureBootNs > RESET_GAP_NS || obs.captureBootNs < captureBootNs - RESET_GAP_NS)) {
            resetTrack()
        }
        val t = obs.captureBootNs / 1e9
        val ray = obs.root - obs.cameraPose.position
        val dist = ray.length().toDouble()
        kalman.update(obs.root, t, ray, SIGMA_LAT_0 + SIGMA_LAT_K * dist, SIGMA_DEPTH_0 + SIGMA_DEPTH_K * dist)

        // Bone lengths: running mean at first, then a slow average.
        val a = if (boneSamples < 20) 1f / (boneSamples + 1) else BONE_ALPHA
        for (j in 1 until HandJoint.COUNT) {
            val len = (obs.local[j] - obs.local[HandJoint.PARENT[j]]).length()
            boneLength[j] += (len - boneLength[j]) * a
        }
        boneSamples++

        for (i in 0 until HandJoint.COUNT) filtered[i] = localFilters[i].filter(obs.local[i], t)
        constrainBones(filtered, boneLength, local)

        if (labelAgrees != null) {
            val vote = if (labelAgrees) obs.score else -obs.score
            labelEvidence += (vote - labelEvidence) * LABEL_ALPHA
        }
        arrivalNs = obs.arrivalNs
        captureBootNs = obs.captureBootNs
        score = obs.score
        lastObservation = obs
        imageX = obs.imageX
        imageY = obs.imageY
        hasSample = true
        newSample = true
        hits++
    }

    private fun resetTrack() {
        kalman.reset()
        localFilters.forEach { it.reset() }
        boneSamples = 0
        boneLength.fill(0f)
        hits = 0
        labelEvidence = 0f
        hasSample = false
        lastDisplayedRoot = null
        correction = Vec3.ZERO
    }

    /**
     * @param tauS time constant of the damped prediction (0 = no prediction)
     */
    @Synchronized
    fun evaluate(renderNs: Long, tauS: Float, dt: Float, out: TrackedHand) {
        if (!hasSample || hits < CONFIRM_HITS || renderNs - arrivalNs > LOST_NS) {
            if (out.isTracked) {
                out.setLost()
                lostAtNs = renderNs
                lostAtEdge = edgeDistance(imageX, imageY) < EDGE_MARGIN
            }
            lastDisplayedRoot = null
            correction = Vec3.ZERO
            return
        }
        val ahead = ((renderNs - captureBootNs) / 1e9f).coerceIn(0f, MAX_AHEAD_S)
        displayLatencyMs += (ahead * 1000f - displayLatencyMs) * 0.05f
        val predicted = predictedPosition(kalman.position, kalman.velocity, ahead, tauS)
        if (newSample) {
            newSample = false
            val prev = lastDisplayedRoot
            correction = if (prev != null) {
                val c = prev - predicted
                if (c.length() < 0.12f) c else Vec3.ZERO
            } else Vec3.ZERO
        } else {
            correction = correction * exp(-dt / BLEND_TIME_S)
        }
        val displayed = predicted + correction
        lastDisplayedRoot = displayed
        out.set(displayed, local, score, lastObservation)
    }

    companion object {
        private const val LOST_NS = 220_000_000L
        private const val RESET_GAP_NS = 300_000_000L
        private const val MAX_AHEAD_S = 0.2f
        private const val BLEND_TIME_S = 0.045f
        const val CONFIRM_HITS = 2
        /** Palm center closer than this to an image edge counts as "left the camera view". */
        const val EDGE_MARGIN = 0.1f

        // Tuned on synthetic hand motion (see README Decisions): 30 Hz and 60 Hz cameras.
        private const val ACCEL_NOISE = 0.5
        private const val SIGMA_LAT_0 = 0.0025
        private const val SIGMA_LAT_K = 0.004
        private const val SIGMA_DEPTH_0 = 0.006
        private const val SIGMA_DEPTH_K = 0.04
        /** Below about this speed (m/s) the prediction fades out (no shaking when still). */
        const val PREDICTION_SPEED_REF = 0.25f
        private const val MAX_SPEED = 3f
        private const val BONE_ALPHA = 0.03f
        private const val LABEL_ALPHA = 0.15f

        /** Damped extrapolation: v * tau * (1 - e^(-ahead/tau)), scaled down at low speed. */
        fun predictedPosition(p: Vec3, velocity: Vec3, aheadS: Float, tauS: Float): Vec3 {
            if (tauS <= 0f) return p
            var v = velocity
            val speed = v.length()
            if (speed > MAX_SPEED) v = v * (MAX_SPEED / speed)
            val sp = speed / PREDICTION_SPEED_REF
            val gain = sp * sp / (1f + sp * sp)
            val disp = tauS * (1f - exp(-aheadS / tauS))
            return p + v * (gain * disp)
        }

        /** Rebuilds [out] from [shape] keeping each bone's direction and using [lengths] (0 = keep as is). */
        fun constrainBones(shape: Array<Vec3>, lengths: FloatArray, out: Array<Vec3>) {
            out[0] = shape[0]
            for (j in 1 until HandJoint.COUNT) {
                val parent = HandJoint.PARENT[j]
                val d = shape[j] - shape[parent]
                val len = d.length()
                out[j] = if (lengths[j] > 1e-4f && len > 1e-5f) out[parent] + d * (lengths[j] / len) else out[parent] + d
            }
        }

        fun edgeDistance(x: Float, y: Float) = minOf(x, 1f - x, y, 1f - y)
    }
}
