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
 * Per-hand filtering and render-time evaluation. Observations arrive on the
 * MediaPipe thread at the camera/inference rate; [evaluate] runs per render
 * frame and extrapolates the filtered pose to the render time, blending out
 * the small jump when a new observation arrives.
 */
class HandSlot {
    // Absolute position (monocular depth) is noisy: filter it harder than the shape.
    private val rootFilter = OneEuroFilter3(minCutoff = 0.9f, beta = 4f)
    private val localFilters = Array(HandJoint.COUNT) { OneEuroFilter3(minCutoff = 2.5f, beta = 12f) }

    private var root = Vec3.ZERO
    private val local = Array(HandJoint.COUNT) { Vec3.ZERO }
    private var rootVelocity = Vec3.ZERO
    private var arrivalNs = 0L
    private var captureNs = 0L
    private var score = 0f
    private var hasSample = false
    private var newSample = false
    private var lastObservation: HandObservation? = null

    private var correction = Vec3.ZERO
    private var lastDisplayedRoot: Vec3? = null

    @Synchronized
    fun push(obs: HandObservation) {
        if (hasSample && obs.captureNs - captureNs > RESET_GAP_NS) {
            rootFilter.reset()
            localFilters.forEach { it.reset() }
        }
        val t = obs.captureNs / 1e9
        root = rootFilter.filter(obs.root, t)
        for (i in 0 until HandJoint.COUNT) local[i] = localFilters[i].filter(obs.local[i], t)
        rootVelocity = rootFilter.velocity
        // Velocity estimates from a monocular depth are unreliable when large.
        if (rootVelocity.length() > 3f) rootVelocity = rootVelocity.normalized() * 3f
        arrivalNs = obs.arrivalNs
        captureNs = obs.captureNs
        score = obs.score
        lastObservation = obs
        hasSample = true
        newSample = true
    }

    @Synchronized
    fun evaluate(renderNs: Long, leadNs: Long, dt: Float, out: TrackedHand) {
        if (!hasSample || renderNs - arrivalNs > LOST_NS) {
            if (out.isTracked) out.setLost()
            lastDisplayedRoot = null
            correction = Vec3.ZERO
            return
        }
        val ahead = ((renderNs - arrivalNs + leadNs) / 1e9f).coerceIn(0f, MAX_AHEAD_S)
        val predicted = root + rootVelocity * ahead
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
        private const val MAX_AHEAD_S = 0.08f
        private const val BLEND_TIME_S = 0.045f
    }
}
