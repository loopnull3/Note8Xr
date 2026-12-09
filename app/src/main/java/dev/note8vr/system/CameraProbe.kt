package dev.note8vr.system

import android.content.ContentValues
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.graphics.ImageFormat
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import dev.note8vr.DeviceProfile
import dev.note8vr.tracking.Camera2Tracker
import java.io.File

/**
 * Finds out on the phone itself what the camera stack allows, because none of it
 * is documented per model:
 *  - can apps reach the ultra-wide (own camera id, hidden physical camera of a
 *    logical camera, or zoom ratio below 1x)?
 *  - can two back cameras stream at once (ARCore 6DoF + ultra-wide hands)?
 *  - is there a depth (ToF) camera?
 *  - which cameras offer 60 fps?
 * The full report goes to logcat (note8vr.Probe) and Downloads/note8vr_camera_check.txt;
 * [Result.summary] is shown in the Settings panel.
 */
object CameraProbe {
    private const val TAG = "note8vr.Probe"
    const val FILE_NAME = "note8vr_camera_check.txt"
    /** A camera counts as the ultra-wide when it sees this much more than the main one. */
    private const val WIDER_DEG = 5f

    class Result(val report: String, val summary: List<String>)

    private class Cam(
        val id: String,
        val hidden: Boolean,
        val parent: String?,
        val facing: Int?,
        val fov: Float,
        val ch: CameraCharacteristics,
    )

    fun run(context: Context, profileLabel: String): Result {
        val sb = StringBuilder()
        val summary = ArrayList<String>()
        sb.append("note8vr camera check\n")
        sb.append(DeviceProfile.systemSummary).append(" · profile ").append(profileLabel).append('\n')
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val ids = try {
            manager.cameraIdList.toList()
        } catch (t: Throwable) {
            sb.append("camera list failed: ").append(t.message).append('\n')
            return Result(sb.toString(), listOf("Camera check failed: ${t.message}"))
        }

        // Cameras apps can list, plus hidden physical cameras behind logical ones (API 28+).
        val cams = ArrayList<Cam>()
        for (id in ids) {
            val ch = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: continue
            cams += Cam(id, false, null, ch.get(CameraCharacteristics.LENS_FACING), Camera2Tracker.horizontalFovDeg(ch), ch)
        }
        if (Build.VERSION.SDK_INT >= 28) {
            for (c in cams.toList()) {
                for (pid in c.ch.physicalCameraIds) {
                    if (ids.contains(pid) || cams.any { it.id == pid }) continue
                    val ch = runCatching { manager.getCameraCharacteristics(pid) }.getOrNull() ?: continue
                    cams += Cam(pid, true, c.id, ch.get(CameraCharacteristics.LENS_FACING) ?: c.facing, Camera2Tracker.horizontalFovDeg(ch), ch)
                }
            }
        }

        sb.append("listed camera ids: ").append(ids.joinToString()).append('\n')
        for (c in cams) describe(sb, c)

        val backs = cams.filter { it.facing == CameraMetadata.LENS_FACING_BACK }
        val main = backs.firstOrNull { !it.hidden }
        val mainFov = main?.fov ?: 0f

        // Ultra-wide reachability.
        val wideListed = backs.filter { !it.hidden && it.fov > mainFov + WIDER_DEG }.maxByOrNull { it.fov }
        val wideHidden = backs.filter { it.hidden && it.fov > mainFov + WIDER_DEG }.maxByOrNull { it.fov }
        val zoomMin = main?.let { zoomRange(it.ch)?.first }
        sb.append("\n--- result ---\n")
        val wideLine = when {
            wideListed != null -> "Ultra-wide: YES, own camera id ${wideListed.id} (%.0f°, main %.0f°)".format(wideListed.fov, mainFov)
            wideHidden != null -> "Ultra-wide: HIDDEN, physical camera ${wideHidden.id} of logical ${wideHidden.parent} (%.0f°)".format(wideHidden.fov)
            zoomMin != null && zoomMin < 0.95f -> "Ultra-wide: via zoom %.2fx on camera ${main?.id}".format(zoomMin)
            else -> "Ultra-wide: NOT available to apps (main %.0f°)".format(mainFov)
        }
        summary += wideLine

        // Two back cameras at the same time.
        val concurrentLine = if (Build.VERSION.SDK_INT >= 30) {
            val sets = runCatching { manager.concurrentCameraIds }.getOrDefault(emptySet())
            sb.append("concurrent camera sets: ")
                .append(if (sets.isEmpty()) "none" else sets.joinToString { it.sorted().joinToString("+", "[", "]") }).append('\n')
            val backIds = backs.filter { !it.hidden }.map { it.id }.toSet()
            val pair = sets.firstOrNull { s -> s.count { it in backIds } >= 2 }
            when {
                pair != null -> "Two back cameras at once: YES ${pair.sorted().joinToString("+")} (6DoF + ultra-wide hands may work)"
                wideHidden != null && main != null && isLogicalMulti(cams.first { it.id == wideHidden.parent }.ch) ->
                    "Two back cameras at once: MAYBE (physical streams of logical camera ${wideHidden.parent}; needs a test)"
                else -> "Two back cameras at once: NO (6DoF and ultra-wide hands can't run together)"
            }
        } else {
            "Two back cameras at once: unknown (needs Android 11+)"
        }
        summary += concurrentLine

        // Depth camera.
        val depth = cams.filter { hasCapability(it.ch, CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT) }
        summary += if (depth.isEmpty()) "Depth (ToF) camera: NO (hand depth stays estimated)"
        else "Depth (ToF) camera: YES id ${depth.joinToString { it.id }} (metric hand depth possible)"

        // 60 fps.
        val fast = backs.filter { has60(it.ch) }
        summary += if (fast.isEmpty()) "60 fps back camera: NO" else "60 fps back camera: ${fast.joinToString { it.id }}"

        for (line in summary) sb.append(line).append('\n')
        val report = sb.toString()
        report.lineSequence().forEach { Log.i(TAG, it) }
        return Result(report, summary)
    }

    private fun describe(sb: StringBuilder, c: Cam) {
        val ch = c.ch
        val facing = when (c.facing) {
            CameraMetadata.LENS_FACING_BACK -> "back"
            CameraMetadata.LENS_FACING_FRONT -> "front"
            CameraMetadata.LENS_FACING_EXTERNAL -> "external"
            else -> "?"
        }
        val level = when (ch.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
            else -> "?"
        }
        val focals = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString { "%.2f".format(it) } ?: "-"
        sb.append("\n[").append(c.id).append("] ").append(facing)
        if (c.hidden) sb.append(" (hidden, physical of ").append(c.parent).append(')')
        sb.append("  ").append(level).append("  fov %.0f°  focal %s mm".format(c.fov, focals)).append('\n')
        if (Build.VERSION.SDK_INT >= 28 && isLogicalMulti(ch)) {
            sb.append("    logical multi-camera: physical ").append(ch.physicalCameraIds.joinToString()).append('\n')
        }
        zoomRange(ch)?.let { sb.append("    zoom ratio %.2f-%.1fx".format(it.first, it.second)).append('\n') }
        val ranges = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
        sb.append("    fps ranges ").append(ranges?.joinToString { "[${it.lower},${it.upper}]" } ?: "-").append('\n')
        if (hasCapability(ch, CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT)) {
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val sizes = runCatching { map?.getOutputSizes(ImageFormat.DEPTH16)?.joinToString() }.getOrNull()
            sb.append("    DEPTH output: DEPTH16 ").append(sizes ?: "-").append('\n')
        }
        val caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.joinToString() ?: "-"
        sb.append("    capabilities ").append(caps).append('\n')
    }

    private fun hasCapability(ch: CameraCharacteristics, cap: Int) =
        ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.contains(cap) == true

    private fun isLogicalMulti(ch: CameraCharacteristics) =
        Build.VERSION.SDK_INT >= 28 && hasCapability(ch, CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)

    private fun zoomRange(ch: CameraCharacteristics): Pair<Float, Float>? {
        if (Build.VERSION.SDK_INT < 30) return null
        val r = ch.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) ?: return null
        return r.lower to r.upper
    }

    private fun has60(ch: CameraCharacteristics) =
        ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.any { it.lower == 60 && it.upper == 60 } == true

    /** Writes [text] to Downloads (replacing the previous report). Returns where it went, or null. */
    fun save(context: Context, text: String): String? = try {
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = context.contentResolver
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            runCatching { resolver.delete(collection, "${MediaStore.Downloads.DISPLAY_NAME}=?", arrayOf(FILE_NAME)) }
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, FILE_NAME)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            }
            val uri = resolver.insert(collection, values) ?: throw IllegalStateException("insert failed")
            resolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } ?: throw IllegalStateException("no stream")
            "${Environment.DIRECTORY_DOWNLOADS}/$FILE_NAME"
        } else {
            val f = File(context.getExternalFilesDir(null), FILE_NAME)
            f.writeText(text)
            f.absolutePath
        }
    } catch (t: Throwable) {
        Log.w(TAG, "save failed", t)
        null
    }
}
