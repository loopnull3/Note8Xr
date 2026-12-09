package dev.note8vr

import android.os.Build
import android.util.Log

/**
 * Per-phone defaults. Only the defaults change: anything the user sets in the
 * Settings panel is stored and wins over these.
 *
 * Camera offsets are the head center (between the eyes) in the rear camera's
 * GL frame (x right, y up, z towards the user, metres). The activity runs in
 * landscape with the phone's top on the left (ROTATION_90); rear sensors with
 * the usual 90° orientation then read out upright, so the camera frame matches
 * what the user sees on the screen.
 */
enum class DeviceProfile(
    val label: String,
    val camOffsetX: Float,
    val camOffsetY: Float,
    val camOffsetZ: Float,
    val renderScale: Float,
    /** Root CPU/GPU performance governors on by default. */
    val rootPerformance: Boolean,
    /** Foldable: the screen is only usable in VR when unfolded flat (hinge sensor). */
    val foldable: Boolean,
    /** Hand tracking rate the SoC sustains when cool (thermal levels scale it down). */
    val handFpsMax: Float,
) {
    /**
     * Galaxy Z Flip5 (SM-F731x, Snapdragon 8 Gen 2, 6.7" 2640x1080 120 Hz). Unfolded in landscape the
     * rear cameras sit on the top edge just left of the hinge (screen center): about 2 cm left of and
     * 2.3 cm above the screen center. Phone 6.9 mm thick.
     */
    GALAXY_Z_FLIP5("Galaxy Z Flip5", 0.020f, -0.023f, 0.088f, 1.0f, rootPerformance = true, foldable = true,
        handFpsMax = 60f),

    /**
     * Galaxy S26 series (2026). Bar phones: in landscape the rear main camera (middle lens of the column at the
     * back's top-left) sits left of and above the screen center. Offsets are estimated from the published body
     * size (S26 149.6x71.7, S26+ 158.4x75.8, Ultra 163.6x78.1 mm) and the usual Galaxy S lens layout, not
     * measured: fine-tune in Settings -> Camera to eyes offset. S26/S26+ use the Exynos 2600 in Korea and most
     * regions (Xclipse GPU; the hand tracker falls back to CPU if the GPU delegate fails), the Ultra Snapdragon.
     */
    GALAXY_S26("Galaxy S26", 0.048f, -0.022f, 0.09f, 1.0f, rootPerformance = true, foldable = false, handFpsMax = 60f),
    GALAXY_S26_PLUS("Galaxy S26+", 0.051f, -0.023f, 0.09f, 1.0f, rootPerformance = true, foldable = false, handFpsMax = 60f),
    GALAXY_S26_ULTRA("Galaxy S26 Ultra", 0.049f, -0.022f, 0.09f, 1.0f, rootPerformance = true, foldable = false, handFpsMax = 60f),

    /** Galaxy Note8 (SM-N950x, Exynos 8895): rear camera about 6.9 cm left of the screen center in landscape. */
    GALAXY_NOTE8("Galaxy Note8", 0.069f, 0f, 0.09f, 0.85f, rootPerformance = true, foldable = false,
        handFpsMax = 30f),

    /** Anything else: bar phone with the camera near the top end (Note8-like). */
    GENERIC("Generic phone", 0.069f, 0f, 0.09f, 0.85f, rootPerformance = true, foldable = false,
        handFpsMax = 30f);

    companion object {
        private const val TAG = "note8vr.Device"

        fun detect(model: String = Build.MODEL ?: "", device: String = Build.DEVICE ?: ""): DeviceProfile = when {
            model.startsWith("SM-F731") || device.startsWith("b5q") -> GALAXY_Z_FLIP5
            model.startsWith("SM-S942") -> GALAXY_S26
            model.startsWith("SM-S947") -> GALAXY_S26_PLUS
            model.startsWith("SM-S948") -> GALAXY_S26_ULTRA
            model.startsWith("SM-N950") || device.startsWith("greatlte") || device.startsWith("greatqlte") -> GALAXY_NOTE8
            else -> GENERIC
        }.also { Log.i(TAG, "profile ${it.name} for $model ($device), ${systemSummary}") }

        /** "SM-F731N · One UI 9.0 · Android 17 (SDK 37)". */
        val systemSummary: String by lazy {
            buildString {
                append(Build.MODEL)
                oneUiVersion()?.let { append(" · One UI ").append(it) }
                append(" · Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(')')
            }
        }

        /** Samsung One UI version ("9.0"), or null on other phones. */
        private fun oneUiVersion(): String? {
            // One UI 5+: ro.build.version.oneui = 90000 for 9.0, 60100 for 6.1.
            val prop = try {
                val p = ProcessBuilder("getprop", "ro.build.version.oneui").redirectErrorStream(true).start()
                p.inputStream.bufferedReader().readText().trim().also { p.waitFor() }
            } catch (_: Throwable) {
                ""
            }
            prop.toIntOrNull()?.takeIf { it > 0 }?.let { return "%d.%d".format(it / 10000, it % 10000 / 100) }
            // Older: Build.VERSION.SEM_PLATFORM_INT = 90000 + major * 10000 + minor * 100.
            return try {
                val v = Build.VERSION::class.java.getField("SEM_PLATFORM_INT").getInt(null) - 90000
                if (v > 0) "%d.%d".format(v / 10000, v % 10000 / 100) else null
            } catch (_: Throwable) {
                null
            }
        }
    }
}
