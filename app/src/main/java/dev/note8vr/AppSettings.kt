package dev.note8vr

import android.content.Context
import android.content.SharedPreferences
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * Persistent user settings. Reads/writes are thread-safe (SharedPreferences);
 * listeners are notified on the thread that changed the value.
 * Defaults that depend on the phone come from [profile]; only values the user
 * changed are stored.
 */
class AppSettings(context: Context, val profile: DeviceProfile = DeviceProfile.detect()) {
    private val prefs: SharedPreferences = context.getSharedPreferences("note8vr", Context.MODE_PRIVATE)
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    private fun changed() { for (l in listeners) l() }

    /** True once the viewer QR scan has been offered (first run). */
    var viewerPrompted by bool("viewer_prompted", false)

    // Rendering
    var renderScale by float("render_scale", profile.renderScale)
    var msaa by int("msaa", 4)
    var predictionMs by float("prediction_ms", 50f)

    // Space / body
    var eyeHeight by float("eye_height", 1.4f)

    // Tracking
    /** Use ARCore for 6DoF (needs restart). Off = 3DoF with Camera2. */
    var useArCore by bool("use_arcore", true)
    var autoFocus by bool("auto_focus", true)
    var positionPrediction by bool("position_prediction", true)
    /** Head center (between the eyes) in the rear camera frame: x right, y up, z towards the user (m). */
    var camOffsetX by float(KEY_CAM_X, profile.camOffsetX)
    var camOffsetY by float(KEY_CAM_Y, profile.camOffsetY)
    var camOffsetZ by float(KEY_CAM_Z, profile.camOffsetZ)

    /** Back to the device profile's camera offset. */
    fun resetCameraOffset() {
        prefs.edit().remove(KEY_CAM_X).remove(KEY_CAM_Y).remove(KEY_CAM_Z).apply()
        changed()
    }

    // Hands
    var handTracking by bool("hand_tracking", true)
    /** Debug: draw the raw 2D landmarks on the passthrough plane. */
    var handOverlay2d by bool("hand_overlay_2d", false)
    /** Index MCP (5) to pinky MCP (17) distance used for monocular depth (m). */
    var palmWidth by float("palm_width", 0.075f)
    /**
     * Time constant of the hand motion prediction (ms; 0 = off). The prediction covers the whole
     * capture-to-display latency, damped by this constant (larger = more lead, more overshoot).
     */
    var handPredictionMs by float("hand_prediction_tau_ms", 100f)
    /**
     * Hands from the ultra-wide camera (much larger hand range) with Camera2: 3DoF only. Ignored (ARCore
     * 6DoF stays) when the phone does not expose an ultra-wide camera to apps. Needs restart.
     */
    var wideHandCamera by bool("wide_hand_camera", true)
    /** 60 fps camera when the device offers it (lower hand latency, less motion blur). Needs restart. */
    var camera60fps by bool("camera_60fps", true)

    // Input
    /** Thumb tip to index tip distance that starts a pinch (cm). */
    var pinchEnterCm by float("pinch_enter_cm", 2.0f)
    /** Distance that ends a pinch (cm); larger than enter = hysteresis. */
    var pinchExitCm by float("pinch_exit_cm", 3.5f)
    var handRays by bool("hand_rays", true)
    /** A pinch while the hand ray points at nothing selects what the head gaze points at. */
    var gazePinch by bool("gaze_pinch", true)
    var directTouch by bool("direct_touch", true)
    var fistGrab by bool("fist_grab", true)
    var palmUpLauncher by bool("palm_up_launcher", true)

    // System
    /** Root: CPU/GPU governors to performance during the session (restored on exit). */
    var rootPerformance by bool("root_performance", profile.rootPerformance)
    /** Root: screen timeout off, auto-brightness off, 60 Hz during the session (restored on exit). */
    var rootDisplay by bool("root_display", true)
    /** Lower hand tracking rate/resolution and render quality when the device gets hot. */
    var thermalAutoDegrade by bool("thermal_auto_degrade", true)

    // Passthrough
    /** Distance at which the camera image is placed (m). */
    var passthroughDepth by float("passthrough_depth", 2.5f)

    private companion object {
        const val KEY_CAM_X = "cam_offset_x"
        const val KEY_CAM_Y = "cam_offset_y"
        const val KEY_CAM_Z = "cam_offset_z"
    }

    private fun bool(key: String, def: Boolean) = object : ReadWriteProperty<Any, Boolean> {
        override fun getValue(thisRef: Any, property: KProperty<*>) = prefs.getBoolean(key, def)
        override fun setValue(thisRef: Any, property: KProperty<*>, value: Boolean) {
            prefs.edit().putBoolean(key, value).apply(); changed()
        }
    }

    private fun float(key: String, def: Float) = object : ReadWriteProperty<Any, Float> {
        override fun getValue(thisRef: Any, property: KProperty<*>) = prefs.getFloat(key, def)
        override fun setValue(thisRef: Any, property: KProperty<*>, value: Float) {
            prefs.edit().putFloat(key, value).apply(); changed()
        }
    }

    private fun int(key: String, def: Int) = object : ReadWriteProperty<Any, Int> {
        override fun getValue(thisRef: Any, property: KProperty<*>) = prefs.getInt(key, def)
        override fun setValue(thisRef: Any, property: KProperty<*>, value: Int) {
            prefs.edit().putInt(key, value).apply(); changed()
        }
    }
}
