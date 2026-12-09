package dev.note8vr.shell

import android.content.Context
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import dev.note8vr.panel.PanelContent
import dev.note8vr.panel.PanelSurface

/** All user settings as ordinary Android widgets (switches, seek bars) in a scroll view. */
class SettingsPanel(private val a: ShellActions) : PanelContent {
    private var rootStatus: TextView? = null
    private var deviceCheck: TextView? = null

    override fun onTick() {
        rootStatus?.text = a.rootStatus()
        val check = a.deviceCheck()
        deviceCheck?.let { if (it.text.toString() != check) it.text = check }
    }

    override fun createView(context: Context, surface: PanelSurface): View {
        val s = a.settings
        val scroll = ScrollView(context).apply {
            setBackgroundColor(Ui.BG)
            isVerticalScrollBarEnabled = true
        }
        val col = Ui.vertical(context, 20f)
        scroll.addView(col)
        col.addView(Ui.text(context, "Settings", 22f, bold = true))
        col.addView(Ui.text(context, "${s.profile.label} · ${dev.note8vr.DeviceProfile.systemSummary}", 13f, Ui.TEXT2))

        col.addView(Ui.section(context, "Device check"))
        deviceCheck = Ui.text(context, a.deviceCheck(), 14f, Ui.TEXT2).apply {
            setPadding(Ui.dp(context, 4f), 0, 0, Ui.dp(context, 6f))
        }
        col.addView(deviceCheck)

        col.addView(Ui.section(context, "Input"))
        col.addView(Ui.switchRow(context, "Hand rays", "Point with the hand, pinch to select", { s.handRays }, { s.handRays = it }))
        col.addView(Ui.switchRow(context, "Gaze + pinch", "Pinch while the hand ray hits nothing", { s.gazePinch }, { s.gazePinch = it }))
        col.addView(Ui.switchRow(context, "Direct touch", "Poke near panels with the index finger", { s.directTouch }, { s.directTouch = it }))
        col.addView(Ui.switchRow(context, "Fist grab", "Grab and throw 3D objects", { s.fistGrab }, { s.fistGrab = it }))
        col.addView(Ui.switchRow(context, "Palm up opens launcher", null, { s.palmUpLauncher }, { s.palmUpLauncher = it }))
        col.addView(Ui.sliderRow(context, "Pinch start", 1.0f, 3.0f, 0.1f, { "%.1f cm".format(it) }, { s.pinchEnterCm }, { s.pinchEnterCm = it }))
        col.addView(Ui.sliderRow(context, "Pinch release", 2.0f, 5.0f, 0.1f, { "%.1f cm".format(it) }, { s.pinchExitCm }, { s.pinchExitCm = it }))

        col.addView(Ui.section(context, "Hands"))
        col.addView(Ui.switchRow(context, "Hand tracking", null, { s.handTracking }, { s.handTracking = it }))
        col.addView(Ui.switchRow(context, "Show 2D landmarks", "Raw MediaPipe points on the passthrough", { s.handOverlay2d }, { s.handOverlay2d = it }))
        col.addView(Ui.sliderRow(context, "Palm width", 6.0f, 9.5f, 0.1f, { "%.1f cm".format(it) }, { s.palmWidth * 100f }, { s.palmWidth = it / 100f }))
        col.addView(Ui.sliderRow(context, "Hand prediction", 0f, 200f, 10f, { if (it < 1f) "off" else "%.0f ms".format(it) }, { s.handPredictionMs }, { s.handPredictionMs = it }))
        col.addView(Ui.switchRow(context, "Ultra-wide hand camera", "Much larger hand range but 3DoF; off = ARCore 6DoF (restarts)", { s.wideHandCamera }, {
            s.wideHandCamera = it
            a.restartApp()
        }))
        col.addView(Ui.switchRow(context, "Camera 60 fps", "If the phone offers it: lower hand latency (restarts)", { s.camera60fps }, {
            s.camera60fps = it
            a.restartApp()
        }))

        col.addView(Ui.section(context, "Camera to eyes offset"))
        val offsetRows = listOf(
            Ui.sliderRow(context, "X (right)", -15f, 15f, 0.5f, { "%.1f cm".format(it) }, { s.camOffsetX * 100f }, { s.camOffsetX = it / 100f }),
            Ui.sliderRow(context, "Y (up)", -15f, 15f, 0.5f, { "%.1f cm".format(it) }, { s.camOffsetY * 100f }, { s.camOffsetY = it / 100f }),
            Ui.sliderRow(context, "Z (towards you)", -5f, 20f, 0.5f, { "%.1f cm".format(it) }, { s.camOffsetZ * 100f }, { s.camOffsetZ = it / 100f }),
        )
        offsetRows.forEach { col.addView(it) }
        col.addView(Ui.button(context, "Reset to ${s.profile.label} default") {
            s.resetCameraOffset()
            offsetRows.forEach { Ui.refresh(it) }
        })

        col.addView(Ui.section(context, "Tracking"))
        col.addView(Ui.sliderRow(context, "Eye height", 1.0f, 1.9f, 0.01f, { "%.2f m".format(it) }, { s.eyeHeight }, { s.eyeHeight = it }))
        col.addView(Ui.sliderRow(context, "Head prediction", 20f, 80f, 5f, { "%.0f ms".format(it) }, { s.predictionMs }, { s.predictionMs = it }))
        col.addView(Ui.switchRow(context, "Position prediction", null, { s.positionPrediction }, { s.positionPrediction = it }))
        col.addView(Ui.switchRow(context, "ARCore 6DoF", "Restarts the app", { s.useArCore }, {
            s.useArCore = it
            a.restartApp()
        }))

        col.addView(Ui.section(context, "System (root)"))
        rootStatus = Ui.text(context, a.rootStatus(), 14f, Ui.TEXT2).apply {
            setPadding(Ui.dp(context, 4f), 0, 0, Ui.dp(context, 6f))
        }
        col.addView(rootStatus)
        col.addView(Ui.switchRow(context, "Performance governors", "CPU/GPU to performance while in VR, restored on exit",
            { s.rootPerformance }, { s.rootPerformance = it }))
        col.addView(Ui.switchRow(context, "Screen: no timeout, manual brightness, 60 Hz", "Also Samsung motion smoothness; restored on exit",
            { s.rootDisplay }, { s.rootDisplay = it }))
        col.addView(Ui.switchRow(context, "Thermal auto-degrade", "Lower hand rate/resolution and render quality when hot",
            { s.thermalAutoDegrade }, { s.thermalAutoDegrade = it }))

        col.addView(Ui.section(context, "Display"))
        col.addView(Ui.sliderRow(context, "Render scale", 0.6f, 1.0f, 0.05f, { "%.2f".format(it) }, { s.renderScale }, { s.renderScale = it }))
        col.addView(Ui.sliderRow(context, "MSAA", 0f, 4f, 2f, { if (it < 1f) "off" else "%.0fx".format(it) }, { s.msaa.toFloat() }, { s.msaa = it.toInt() }))
        col.addView(Ui.sliderRow(context, "Passthrough distance", 1.0f, 5.0f, 0.1f, { "%.1f m".format(it) }, { s.passthroughDepth }, { s.passthroughDepth = it }))
        return scroll
    }
}
