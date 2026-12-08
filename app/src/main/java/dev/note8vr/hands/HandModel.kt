package dev.note8vr.hands

import dev.note8vr.math.Vec3

/** MediaPipe hand landmark indices and topology. */
object HandJoint {
    const val WRIST = 0
    const val THUMB_CMC = 1
    const val THUMB_MCP = 2
    const val THUMB_IP = 3
    const val THUMB_TIP = 4
    const val INDEX_MCP = 5
    const val INDEX_PIP = 6
    const val INDEX_DIP = 7
    const val INDEX_TIP = 8
    const val MIDDLE_MCP = 9
    const val MIDDLE_PIP = 10
    const val MIDDLE_TIP = 12
    const val RING_MCP = 13
    const val RING_PIP = 14
    const val RING_TIP = 16
    const val PINKY_MCP = 17
    const val PINKY_PIP = 18
    const val PINKY_TIP = 20
    const val COUNT = 21

    /** Bone list (pairs of joint indices), same as MediaPipe HAND_CONNECTIONS. */
    val BONES = intArrayOf(
        0, 1, 1, 2, 2, 3, 3, 4,
        0, 5, 5, 6, 6, 7, 7, 8,
        5, 9, 9, 10, 10, 11, 11, 12,
        9, 13, 13, 14, 14, 15, 15, 16,
        13, 17, 0, 17, 17, 18, 18, 19, 19, 20,
    )

    val TIPS = intArrayOf(THUMB_TIP, INDEX_TIP, MIDDLE_TIP, RING_TIP, PINKY_TIP)

    /** Parent of each joint in the kinematic chain (wrist is the root). */
    val PARENT = intArrayOf(-1, 0, 1, 2, 3, 0, 5, 6, 7, 0, 9, 10, 11, 0, 13, 14, 15, 0, 17, 18, 19)
}

enum class Handedness { LEFT, RIGHT }

/**
 * One hand observation lifted to 3D, in the render world (meters).
 * [local] holds the scale-normalized shape (palm width = configured value)
 * relative to the wrist, already rotated into the world frame, which is far
 * less noisy than the absolute position (monocular depth).
 */
class HandObservation(
    /** MediaPipe's handedness (already un-mirrored for the rear camera), null when missing. */
    val label: Handedness?,
    val score: Float,
    /** Sensor timestamp of the camera image (key for the camera pose history). */
    val captureNs: Long,
    /** Capture time in CLOCK_BOOTTIME (same clock as render times). */
    val captureBootNs: Long,
    /** CLOCK_BOOTTIME when the result became available. */
    val arrivalNs: Long,
    /** Wrist position in world. */
    val root: Vec3,
    /** Joint positions relative to the wrist (world orientation). */
    val local: Array<Vec3>,
    /** Camera-frame rays (z = -1) through the 2D landmarks, for the debug overlay. */
    val rays2d: Array<Vec3>,
    /** Camera pose of the frame (for the 2D overlay and the depth direction). */
    val cameraPose: dev.note8vr.math.Pose,
    /** Palm center in the image, normalized 0..1 (x right, y down). */
    val imageX: Float,
    val imageY: Float,
)
