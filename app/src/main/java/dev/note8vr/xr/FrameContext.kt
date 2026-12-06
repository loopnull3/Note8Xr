package dev.note8vr.xr

import dev.note8vr.math.Pose

/** Per-frame state shared by everything that updates or draws on the GL thread. */
class FrameContext {
    /** Seconds since the runtime started. */
    var time = 0.0
    /** Seconds since the previous frame (clamped). */
    var dt = 0f
    var frameIndex = 0L
    /** world_from_head for this frame (render-time prediction). */
    var head: Pose = Pose.IDENTITY
    /** Prediction target time of this frame (CLOCK_BOOTTIME ns). */
    var predictedTimeNs = 0L
}
