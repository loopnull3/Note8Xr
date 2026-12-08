package dev.note8vr.system

import android.content.Context
import android.util.Log
import com.topjohnwu.superuser.Shell
import dev.note8vr.AppSettings
import java.util.concurrent.Executors

/**
 * Root-only session tweaks (libsu), automatically disabled without root:
 *  - CPU (cpufreq policies) and GPU governors to performance while a VR session
 *    runs: Samsung /sys/kernel/gpu (Exynos Mali, also on Snapdragon), Adreno
 *    kgsl devfreq, other devfreq GPUs
 *  - screen timeout off, auto-brightness off, refresh rate pinned to 60 Hz
 *    (AOSP peak/min refresh rate, Samsung motion smoothness)
 *
 * Every original value is saved to SharedPreferences before it is changed and
 * written back at the end of the session, and also at the next start if the
 * app died before it could restore (crash, force stop).
 * All shell work runs on one background thread.
 */
class RootController(context: Context, private val settings: AppSettings) {
    enum class State { UNKNOWN, AVAILABLE, UNAVAILABLE }

    @Volatile var state = State.UNKNOWN
        private set
    @Volatile var governorSummary = "-"
        private set
    @Volatile var applied = false
        private set
    @Volatile var lastError: String? = null
        private set

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "Root").apply { isDaemon = true } }
    private val saved = context.getSharedPreferences("note8vr_root_restore", Context.MODE_PRIVATE)
    @Volatile private var inSession = false
    private var lastPerf = settings.rootPerformance
    private var lastDisplay = settings.rootDisplay

    init {
        settings.addListener {
            // Re-apply only when a root option itself changed (sliders fire this listener often).
            val p = settings.rootPerformance
            val d = settings.rootDisplay
            if (p != lastPerf || d != lastDisplay) {
                lastPerf = p
                lastDisplay = d
                if (inSession) executor.execute { restoreSaved(); applyOptions(); refreshSummaryNow() }
            }
        }
    }

    /** Activity resumed: restore leftovers, check root, apply the enabled options. */
    fun startSession() {
        inSession = true
        executor.execute {
            restoreSaved()
            if (checkRoot() && inSession) applyOptions()
            refreshSummaryNow()
        }
    }

    /** Activity paused: put everything back. */
    fun endSession() {
        inSession = false
        executor.execute {
            restoreSaved()
            refreshSummaryNow()
        }
    }

    /** Updates [governorSummary] (debug HUD). */
    fun refreshSummary() = executor.execute { refreshSummaryNow() }

    // ---- background thread -------------------------------------------------------------

    private fun checkRoot(): Boolean {
        if (state != State.UNKNOWN) return state == State.AVAILABLE
        val ok = try {
            Shell.getShell().isRoot
        } catch (t: Throwable) {
            Log.w(TAG, "root check failed", t)
            false
        }
        state = if (ok) State.AVAILABLE else State.UNAVAILABLE
        Log.i(TAG, "root ${if (ok) "available" else "not available: root options disabled"}")
        return ok
    }

    private fun applyOptions() {
        try {
            if (settings.rootPerformance) applyGovernors()
            if (settings.rootDisplay) applyDisplay()
            applied = settings.rootPerformance || settings.rootDisplay
            lastError = null
        } catch (t: Throwable) {
            Log.e(TAG, "apply failed", t)
            lastError = t.message
        }
    }

    private fun applyGovernors() {
        val writes = ArrayList<Pair<String, String>>()
        for (path in cpuGovernorPaths()) {
            val available = readFile(path.replaceAfterLast('/', "scaling_available_governors"))
            if (available != null && !available.split(' ').contains(PERFORMANCE)) continue
            writes.add(path to PERFORMANCE)
        }
        // Samsung /sys/kernel/gpu (Exynos Mali; Snapdragon models expose it too). Governor names differ from cpufreq.
        val gpuAvail = readFile("$SAMSUNG_GPU/gpu_available_governor")
        if (gpuAvail != null) {
            val names = gpuAvail.split(' ', '\n').filter { it.isNotBlank() }
            val choice = names.firstOrNull { it.equals(PERFORMANCE, true) }
                ?: names.firstOrNull { it.equals("Booster", true) }
            if (choice != null) writes.add("$SAMSUNG_GPU/gpu_governor" to choice)
            val max = readFile("$SAMSUNG_GPU/gpu_max_clock")?.trim()
            if (!max.isNullOrEmpty() && readFile("$SAMSUNG_GPU/gpu_min_clock") != null) writes.add("$SAMSUNG_GPU/gpu_min_clock" to max)
        }
        // devfreq GPUs: Adreno (…kgsl-3d0, default governor msm-adreno-tz), Mali. Not the GPU bus ("gpubw").
        for (dir in sh("ls -d /sys/class/devfreq/* 2>/dev/null")) {
            val name = dir.substringAfterLast('/').lowercase()
            if (listOf("kgsl", "mali", "gpu").none { name.contains(it) } || name.contains("bw")) continue
            val avail = readFile("$dir/available_governors") ?: continue
            if (avail.split(' ').contains(PERFORMANCE)) writes.add("$dir/governor" to PERFORMANCE)
        }
        setFiles(writes)
        Log.i(TAG, "governors set to performance: ${writes.joinToString { it.first }}")
    }

    private fun applyDisplay() {
        setSetting("system", "screen_off_timeout", Int.MAX_VALUE.toString())
        setSetting("system", "screen_brightness_mode", "0")
        setSetting("system", "peak_refresh_rate", "60.0")
        setSetting("system", "min_refresh_rate", "60.0")
        // Samsung motion smoothness (0 = standard 60 Hz, otherwise adaptive/high). Only where the key exists.
        val mode = sh("settings get secure $SAMSUNG_REFRESH_MODE").firstOrNull()?.trim()
        if (mode != null && mode != "null") setSetting("secure", SAMSUNG_REFRESH_MODE, "0")
        Log.i(TAG, "screen timeout off, auto-brightness off, 60 Hz")
    }

    private fun cpuGovernorPaths(): List<String> {
        val policies = sh("ls -d /sys/devices/system/cpu/cpufreq/policy* 2>/dev/null").map { "$it/scaling_governor" }
        if (policies.isNotEmpty()) return policies
        return sh("ls /sys/devices/system/cpu/cpu[0-9]*/cpufreq/scaling_governor 2>/dev/null")
    }

    /**
     * Writes sysfs files after saving their originals (once per session). Every original is read
     * before the first write: some nodes are aliases of others (Samsung /sys/kernel/gpu over the
     * kgsl devfreq governor), and reading one after writing the other would save our own value.
     */
    private fun setFiles(writes: List<Pair<String, String>>) {
        for ((path, _) in writes) {
            val key = "file:$path"
            if (saved.contains(key)) continue
            val original = readFile(path)?.trim() ?: continue
            saved.edit().putString(key, original).commit()
        }
        for ((path, value) in writes) {
            if (!saved.contains("file:$path")) continue
            val r = Shell.cmd("chmod 644 '$path' 2>/dev/null; echo '$value' > '$path'").exec()
            if (!r.isSuccess) Log.w(TAG, "write $path failed: ${r.err}")
        }
    }

    private fun setSetting(ns: String, key: String, value: String) {
        val k = "setting:$ns:$key"
        if (!saved.contains(k)) {
            val original = sh("settings get $ns $key").firstOrNull()?.trim() ?: "null"
            saved.edit().putString(k, original).commit()
        }
        Shell.cmd("settings put $ns $key $value").exec()
    }

    /** Writes back everything saved (this session or a crashed one). */
    private fun restoreSaved() {
        val all = saved.all
        if (all.isEmpty()) {
            applied = false
            return
        }
        if (!checkRoot()) return
        val cmds = ArrayList<String>()
        for ((k, v) in all) {
            val value = v as? String ?: continue
            when {
                k.startsWith("file:") -> cmds.add("echo '$value' > '${k.removePrefix("file:")}'")
                k.startsWith("setting:") -> {
                    val (ns, key) = k.removePrefix("setting:").split(':', limit = 2)
                    cmds.add(if (value == "null") "settings delete $ns $key" else "settings put $ns $key '$value'")
                }
            }
        }
        Shell.cmd(*cmds.toTypedArray()).exec()
        saved.edit().clear().commit()
        applied = false
        Log.i(TAG, "restored ${cmds.size} values")
    }

    private fun refreshSummaryNow() {
        val cpu = cpuGovernorPathsReadable().mapNotNull { readFile(it)?.trim() }.distinct()
        val gpu = (readFile("$SAMSUNG_GPU/gpu_governor") ?: readFile(KGSL_GOVERNOR))?.trim()
        governorSummary = buildString {
            append("cpu ").append(if (cpu.isEmpty()) "?" else cpu.joinToString("/"))
            if (gpu != null) append(" · gpu ").append(gpu)
        }
    }

    private fun cpuGovernorPathsReadable(): List<String> =
        if (state == State.AVAILABLE) cpuGovernorPaths()
        else (0..9).map { "/sys/devices/system/cpu/cpufreq/policy$it/scaling_governor" }.filter { java.io.File(it).exists() }

    /** Reads a file directly, or through the root shell when that fails. */
    private fun readFile(path: String): String? {
        try {
            val f = java.io.File(path)
            if (f.canRead()) return f.readText().trim()
        } catch (_: Throwable) {
        }
        if (state != State.AVAILABLE) return null
        val out = sh("cat '$path' 2>/dev/null")
        return if (out.isEmpty()) null else out.joinToString("\n").trim()
    }

    private fun sh(cmd: String): List<String> {
        if (state != State.AVAILABLE) return emptyList()
        return try {
            Shell.cmd(cmd).exec().out.filter { it.isNotBlank() }
        } catch (t: Throwable) {
            emptyList()
        }
    }

    companion object {
        private const val TAG = "note8vr.Root"
        private const val PERFORMANCE = "performance"
        private const val SAMSUNG_GPU = "/sys/kernel/gpu"
        private const val KGSL_GOVERNOR = "/sys/class/kgsl/kgsl-3d0/devfreq/governor"
        private const val SAMSUNG_REFRESH_MODE = "refresh_rate_mode"
    }
}
