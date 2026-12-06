package dev.note8vr.system

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File

/**
 * Watches the battery and SoC temperatures every 2 s and picks a thermal
 * [Level] with hysteresis. [onLevelChanged] applies the matching quality
 * limits (hand tracking rate/resolution, render scale, MSAA).
 */
class ThermalMonitor(private val context: Context) {
    enum class Level(
        /** Max hand tracking submissions per second. */
        val handFps: Float,
        /** Process camera images for hands at half resolution. */
        val handHalfRes: Boolean,
        /** Upper bound for the render scale. */
        val renderScaleCap: Float,
        val msaaCap: Int,
    ) {
        NORMAL(30f, false, 1f, 4),
        WARM(20f, true, 1f, 4),
        HOT(15f, true, 0.75f, 2),
        CRITICAL(10f, true, 0.65f, 0),
    }

    @Volatile var level = Level.NORMAL
        private set
    @Volatile var batteryC = Float.NaN
        private set
    @Volatile var socC = Float.NaN
        private set
    @Volatile var socZone = "-"
        private set
    var onLevelChanged: ((Level) -> Unit)? = null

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
        readSoc()

        val target = maxOf(levelFor(batteryC, BATTERY_STEPS, level), levelFor(socC, SOC_STEPS, level))
        if (target != level) {
            Log.i(TAG, "thermal ${level.name} -> ${target.name} (battery %.1f°C, soc %.1f°C %s)".format(batteryC, socC, socZone))
            level = target
            onLevelChanged?.invoke(target)
        }
    }

    /** Level for [temp] given ascending thresholds for WARM/HOT/CRITICAL, stepping down only below threshold - hysteresis. */
    private fun levelFor(temp: Float, steps: FloatArray, current: Level): Level {
        if (temp.isNaN()) return Level.NORMAL
        var up = Level.NORMAL
        for (i in steps.indices) if (temp >= steps[i]) up = Level.entries[i + 1]
        if (up >= current) return up
        // Cooling down: leave a level only when clearly below its threshold.
        var down = current
        while (down > up && temp < steps[down.ordinal - 1] - HYSTERESIS_C) down = Level.entries[down.ordinal - 1]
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
            val relevant = listOf("big", "little", "cpu", "g3d", "gpu", "soc", "exynos", "mid").any { t.contains(it) }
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
    }
}
