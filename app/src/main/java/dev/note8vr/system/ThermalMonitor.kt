package dev.note8vr.system

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import java.io.File

/**
 * Samples the device temperature every 2 s and picks a thermal [Level] with
 * hysteresis. [onLevelChanged] applies the matching quality limits (hand
 * tracking rate/resolution, render scale, MSAA).
 *
 * Sources, the hottest wins:
 *  - battery temperature (ACTION_BATTERY_CHANGED), every Android version
 *  - SoC: PowerManager thermal headroom (API 30+, Android's own forecast,
 *    1.0 = severe throttling); without it the hottest CPU/GPU thermal zone
 *    (older phones such as the Note8; newer Android usually blocks apps from /sys/class/thermal)
 *  - PowerManager thermal status (API 29+): what the system itself reports
 */
class ThermalMonitor(private val context: Context) {
    enum class Level(
        /** Fraction of the device's hand tracking rate (DeviceProfile.handFpsMax): 30 fps -> 30/20/15/10. */
        val handFpsScale: Float,
        /** Process camera images for hands at half resolution. */
        val handHalfRes: Boolean,
        /** Upper bound for the render scale. */
        val renderScaleCap: Float,
        val msaaCap: Int,
    ) {
        NORMAL(1f, false, 1f, 4),
        WARM(0.67f, true, 1f, 4),
        HOT(0.5f, true, 0.75f, 2),
        CRITICAL(0.34f, true, 0.65f, 0),
    }

    @Volatile var level = Level.NORMAL
        private set
    @Volatile var batteryC = Float.NaN
        private set
    @Volatile var socC = Float.NaN
        private set
    @Volatile var socZone = "-"
        private set
    /** Thermal headroom forecast (1.0 = severe throttling), NaN when unavailable. */
    @Volatile var headroom = Float.NaN
        private set
    /** PowerManager.THERMAL_STATUS_*, -1 when unavailable (API < 29). */
    @Volatile var status = -1
        private set
    val statusName: String get() = STATUS_NAMES.getOrNull(status) ?: "-"
    var onLevelChanged: ((Level) -> Unit)? = null

    private val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var zones: List<Pair<String, File>>? = null

    private val poll = object : Runnable {
        override fun run() {
            sample()
            if (running) handler.postDelayed(this, POLL_MS)
        }
    }

    fun start() {
        if (running) return
        running = true
        handler.post(poll)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(poll)
    }

    private fun sample() {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val t = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        batteryC = if (t == Int.MIN_VALUE) Float.NaN else t / 10f
        status = if (Build.VERSION.SDK_INT >= 29) power.currentThermalStatus else -1
        headroom = if (Build.VERSION.SDK_INT >= 30) {
            // NaN when unsupported or called more than once a second.
            try { power.getThermalHeadroom(HEADROOM_FORECAST_S) } catch (_: Throwable) { Float.NaN }
        } else Float.NaN
        readSoc()

        // Per-core zones spike a lot on newer SoCs: when Android's headroom is there, the zones are only shown.
        val socLevel = if (!headroom.isNaN()) levelFor(headroom, HEADROOM_STEPS, level, HEADROOM_HYSTERESIS)
            else levelFor(socC, SOC_STEPS, level, HYSTERESIS_C)
        val statusLevel = when {
            status >= PowerManager.THERMAL_STATUS_SEVERE -> Level.CRITICAL
            status == PowerManager.THERMAL_STATUS_MODERATE -> Level.HOT
            status == PowerManager.THERMAL_STATUS_LIGHT -> Level.WARM
            else -> Level.NORMAL
        }
        val target = maxOf(levelFor(batteryC, BATTERY_STEPS, level, HYSTERESIS_C), socLevel, statusLevel)
        if (target != level) {
            Log.i(TAG, "thermal ${level.name} -> ${target.name} (battery %.1f°C, headroom %.2f, status %s, soc %.1f°C %s)"
                .format(batteryC, headroom, statusName, socC, socZone))
            level = target
            onLevelChanged?.invoke(target)
        }
    }

    /** Level for [temp] given ascending thresholds for WARM/HOT/CRITICAL, stepping down only below threshold - [hysteresis]. */
    private fun levelFor(temp: Float, steps: FloatArray, current: Level, hysteresis: Float): Level {
        if (temp.isNaN()) return Level.NORMAL
        var up = Level.NORMAL
        for (i in steps.indices) if (temp >= steps[i]) up = Level.entries[i + 1]
        if (up >= current) return up
        // Cooling down: leave a level only when clearly below its threshold.
        var down = current
        while (down > up && temp < steps[down.ordinal - 1] - hysteresis) down = Level.entries[down.ordinal - 1]
        return down
    }

    /** Hottest CPU/GPU thermal zone (readable without root on most Samsung kernels). */
    private fun readSoc() {
        val list = zones ?: discoverZones().also { zones = it }
        var best = Float.NaN
        var name = "-"
        for ((type, file) in list) {
            val raw = try { file.readText().trim().toFloat() } catch (_: Throwable) { continue }
            val c = if (raw > 1000f) raw / 1000f else raw
            if (c in 1f..150f && (best.isNaN() || c > best)) {
                best = c
                name = type
            }
        }
        socC = best
        socZone = name
    }

    private fun discoverZones(): List<Pair<String, File>> {
        val dirs = File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") } ?: return emptyList()
        return dirs.mapNotNull { d ->
            val type = try { File(d, "type").readText().trim() } catch (_: Throwable) { return@mapNotNull null }
            val t = type.lowercase()
            // Exynos: big/mid/little/g3d. Snapdragon: cpu-x-y-z, cpuss, gpuss ("socd" is a droop limiter, not a temperature).
            val relevant = listOf("big", "little", "cpu", "g3d", "gpu", "soc", "exynos", "mid").any { t.contains(it) } &&
                listOf("socd", "pm", "bcl", "batt", "usb", "charger", "limit").none { t.contains(it) }
            if (relevant && File(d, "temp").canRead()) type to File(d, "temp") else null
        }.also { Log.i(TAG, "thermal zones: ${it.joinToString { z -> z.first }}") }
    }

    companion object {
        private const val TAG = "note8vr.Thermal"
        private const val POLL_MS = 2000L
        private const val HYSTERESIS_C = 1.5f
        /** Battery temperature thresholds for WARM, HOT, CRITICAL (°C). */
        private val BATTERY_STEPS = floatArrayOf(40f, 43f, 46f)
        /** SoC (hottest CPU/GPU zone) thresholds for WARM, HOT, CRITICAL (°C). */
        private val SOC_STEPS = floatArrayOf(72f, 82f, 90f)
        /** Thermal headroom thresholds for WARM, HOT, CRITICAL (1.0 = the system starts severe throttling). */
        private val HEADROOM_STEPS = floatArrayOf(0.70f, 0.85f, 0.95f)
        private const val HEADROOM_HYSTERESIS = 0.05f
        private const val HEADROOM_FORECAST_S = 10
        private val STATUS_NAMES = arrayOf("none", "light", "moderate", "severe", "critical", "emergency", "shutdown")
    }
}
