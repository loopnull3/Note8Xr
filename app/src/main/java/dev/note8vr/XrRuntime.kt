package dev.note8vr

import android.app.Activity
import dev.note8vr.hands.HandRenderer
import dev.note8vr.hands.HandTracker
import dev.note8vr.hands.TrackingZoneHint
import dev.note8vr.input.HandInteraction
import dev.note8vr.input.InputSystem
import dev.note8vr.input.PointerVisuals
import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Vec3
import dev.note8vr.panel.PanelHost
import dev.note8vr.render.DrawList
import dev.note8vr.render.FpsCounter
import dev.note8vr.render.NativeBridge
import dev.note8vr.shell.Shell
import dev.note8vr.shell.ShellActions
import dev.note8vr.system.CameraProbe
import dev.note8vr.system.HingeMonitor
import dev.note8vr.system.RootController
import dev.note8vr.system.ThermalMonitor
import dev.note8vr.tracking.TrackingManager
import dev.note8vr.xr.FrameContext
import dev.note8vr.xr.XrScene

/**
 * The VR runtime. Owns the scene, input, tracking and the system shell, and
 * runs the frame loop on the GL thread:
 *   head pose -> hands -> input -> scene update -> draw list -> native stereo render.
 */
class XrRuntime(
    private val activity: Activity,
    private val nativeApp: Long,
    override val settings: AppSettings,
) : ShellActions {
    val scene = XrScene()
    val input = InputSystem(scene)
    val renderFps = FpsCounter()
    val tracking = TrackingManager(activity, settings)
    val hands = HandTracker(activity, settings, tracking)
    val handInput = HandInteraction(scene, input, settings, hands.hands)
    val panelHost = PanelHost(activity)
    val shell: Shell
    val root = RootController(activity, settings)
    val thermal = ThermalMonitor(activity)
    val hinge = HingeMonitor(activity)

    /** Set by the activity (main thread). */
    var onExit: (() -> Unit)? = null
    var onRestart: (() -> Unit)? = null

    private val drawList = DrawList()
    private val ctx = FrameContext()
    private val poseOut = FloatArray(7)
    private val headOut = FloatArray(7)
    private val clearColor = FloatArray(4)
    private val startNs = System.nanoTime()
    private var lastFrameNs = 0L
    private var lastCardboardRotation: Quat? = null
    private var firstFrame = true
    /** Frames left until the shell re-places its panels after a recenter. */
    private var recenterFrames = 0

    @Volatile private var optionsDirty = true
    /** Thermal limits on top of the user's render settings. */
    @Volatile private var renderScaleCap = 1f
    @Volatile private var msaaCap = 4
    private var lastRootRefresh = 0L
    private var lastThermalSetting = settings.thermalAutoDegrade
    @Volatile private var eyeHeight = settings.eyeHeight
    @Volatile private var headPosition = Vec3.ZERO
    @Volatile private var surfaceWidth = 0
    @Volatile private var surfaceHeight = 0
    /** Screen touch state (the VR box button presses the screen). */
    @Volatile var screenPressed = false

    // Camera check results (set by the probe thread started in init; declared before init so the
    // field initializers cannot overwrite them).
    @Volatile private var probe: CameraProbe.Result? = null
    @Volatile private var probeSavedTo: String? = null

    /** UI thread -> GL thread actions are posted here and run at the start of the next frame. */
    private val pending = java.util.concurrent.ConcurrentLinkedQueue<() -> Unit>()

    init {
        settings.addListener {
            optionsDirty = true
            eyeHeight = settings.eyeHeight
            if (settings.thermalAutoDegrade != lastThermalSetting) {
                lastThermalSetting = settings.thermalAutoDegrade
                applyThermal(thermal.level)
            }
        }
        thermal.onLevelChanged = { applyThermal(it) }
        applyThermal(thermal.level)
        Thread({
            val r = CameraProbe.run(activity, settings.profile.label)
            probe = r
            probeSavedTo = CameraProbe.save(activity, r.report)
        }, "camera-probe").start()
        shell = Shell(scene, panelHost, this, eyeHeight)
        handInput.onPalmUp = { shell.toggleLauncher(ctx.head) }
        scene.environment.passthroughDrawer = tracking::drawPassthrough
    }

    fun post(action: () -> Unit) {
        pending.add(action)
    }

    /** Applies the limits of a thermal level (or none when auto-degrade is off). */
    private fun applyThermal(level: ThermalMonitor.Level) {
        val l = if (settings.thermalAutoDegrade) level else ThermalMonitor.Level.NORMAL
        hands.maxFps = handFpsFor(l)
        hands.halfResolution = l.handHalfRes
        renderScaleCap = l.renderScaleCap
        msaaCap = l.msaaCap
        optionsDirty = true
    }

    private fun handFpsFor(l: ThermalMonitor.Level) = (settings.profile.handFpsMax * l.handFpsScale).coerceAtLeast(10f)

    // ---- ShellActions (main thread) ---------------------------------------------------

    override val isFullSpace: Boolean get() = shell.mode == Shell.Mode.FULL
    override val isPassthroughOn: Boolean get() = shell.isPassthroughOn
    override val isInputPadVisible: Boolean get() = shell.isInputPadVisible

    override fun openSettings() = post { shell.openSettings(ctx.head) }
    override fun openDebug() = post { shell.openDebug(ctx.head) }
    override fun toggleFullSpace() = post { shell.toggleSpace(ctx.head) }
    override fun togglePassthrough() = post { shell.togglePassthrough() }
    override fun toggleInputPad() = post { shell.toggleInputPad(ctx.head) }
    override fun closeLauncher() = post { shell.hideLauncher() }
    fun toggleLauncher() = post { shell.toggleLauncher(ctx.head) }

    override fun recenter() {
        NativeBridge.nativeRecenter(nativeApp)
        post {
            tracking.recenter()
            handInput.body.reset()
            recenterFrames = 3
        }
    }

    /** Cubes back to their slots, launcher (and test pad) back in front of the user. */
    override fun resetScene() = post {
        handInput.releaseAll(ctx)
        shell.resetScene(ctx.head, eyeHeight)
    }

    override fun scanViewer() = NativeBridge.nativeSwitchViewer(nativeApp)
    override fun restartApp() = activity.runOnUiThread { onRestart?.invoke() }
    override fun exit() = activity.runOnUiThread { onExit?.invoke() }

    override fun statusLine(): String {
        val space = if (isFullSpace) "Full Space" else "Home Space"
        val dof = if (tracking.isSixDof) "6DoF" else "3DoF"
        val fold = if (hinge.isFlat) "" else " · ⚠ unfold flat (%.0f°)".format(hinge.angleDeg)
        return "%s · %s · %.0f fps%s".format(space, dof, renderFps.fps, fold)
    }

    override fun debugText(): String {
        val sb = StringBuilder()
        sb.append("device   %s\n".format(settings.profile.label))
        sb.append("         %s\n".format(DeviceProfile.systemSummary))
        sb.append("display  %s\n".format(displayLine()))
        if (hinge.isAvailable) {
            sb.append("hinge    %.0f°%s\n".format(hinge.angleDeg, if (hinge.isFlat) " flat" else "  NOT FLAT: unfold fully"))
        }
        sb.append("render   %5.1f fps  scale %.2f  msaa %d\n".format(renderFps.fps, settings.renderScale, settings.msaa))
        sb.append("tracking %s\n".format(tracking.statusText))
        sb.append("camera   %5.1f/%d fps  (%s)\n".format(tracking.cameraFps, tracking.cameraFpsTarget, tracking.mode.name.lowercase()))
        val h = hands
        sb.append("hands    %5.1f/%.0f fps  %s  infer %.0f ms\n".format(h.fps, h.maxFps, h.delegateName, h.latencyMs))
        sb.append("         cam->result %.0f ms  cam->display %.0f ms%s\n".format(
            h.captureToResultMs, h.displayLatencyMs, if (h.clockAligned) "" else " (est.)"))
        sb.append("         detect %.0f%%  both %.0f%%  img %s%s\n".format(
            h.detectRate * 100f, h.twoHandRate * 100f, h.imageSize, " " + tracking.handCameraLabel))
        val l = if (h.left.isTracked) "L tracked" else "L -"
        val r = if (h.right.isTracked) "R tracked" else "R -"
        sb.append("         %s   %s   lost: edge %d / in view %d  swaps %d\n".format(l, r, h.lostAtEdge, h.lostInView, h.sideSwaps))
        h.lastError?.let { sb.append("         error: %s\n".format(it.take(60))) }
        val p = headPosition
        sb.append("head     x %+.2f  y %+.2f  z %+.2f m\n".format(p.x, p.y, p.z))
        sb.append("space    %s · passthrough %s\n".format(if (isFullSpace) "Full" else "Home", if (isPassthroughOn) "on" else "off"))
        val th = thermal
        sb.append("thermal  %s  batt %.1f°C  headroom %.2f  sys %s\n".format(
            th.level.name, th.batteryC, th.headroom, th.statusName))
        if (!th.socC.isNaN()) sb.append("         soc %.0f°C (%s)\n".format(th.socC, th.socZone))
        if (th.level != ThermalMonitor.Level.NORMAL && settings.thermalAutoDegrade) {
            sb.append("         limits: hands %.0f fps%s, scale ≤%.2f, msaa ≤%d\n".format(
                handFpsFor(th.level), if (th.level.handHalfRes) " half-res" else "", th.level.renderScaleCap, th.level.msaaCap))
        }
        sb.append("governor %s\n".format(root.governorSummary))
        sb.append("root     %s\n".format(rootStatus()))
        val rt = Runtime.getRuntime()
        sb.append("memory   %d / %d MB".format((rt.totalMemory() - rt.freeMemory()) shr 20, rt.maxMemory() shr 20))
        val now = System.nanoTime()
        if (now - lastRootRefresh > 3_000_000_000L) {
            lastRootRefresh = now
            root.refreshSummary()
        }
        return sb.toString()
    }

    /** GL surface vs the physical display (they must match for the lenses to line up) and refresh rate. */
    @Suppress("DEPRECATION")
    private fun displayLine(): String {
        val d = activity.windowManager.defaultDisplay ?: return "-"
        val real = android.graphics.Point().also { d.getRealSize(it) }
        val w = surfaceWidth
        val h = surfaceHeight
        val full = maxOf(w, h) == maxOf(real.x, real.y) && minOf(w, h) == minOf(real.x, real.y)
        return "%dx%d %.0f Hz, surface %dx%d%s".format(real.x, real.y, d.refreshRate, w, h, if (full) "" else "  NOT FULL SCREEN")
    }

    override fun deviceCheck(): String = buildString {
        val p = probe
        if (p == null) {
            append("checking cameras…")
            return@buildString
        }
        p.summary.forEach { append(it).append('\n') }
        append("ARCore: ").append(tracking.arCoreCapability ?: "starting…").append('\n')
        append("Full report: ").append(probeSavedTo ?: "logcat note8vr.Probe (could not save a file)")
    }

    override fun rootStatus(): String = when (root.state) {
        RootController.State.UNKNOWN -> "checking…"
        RootController.State.UNAVAILABLE -> "not available (root options disabled)"
        RootController.State.AVAILABLE -> buildString {
            append("available")
            append(if (root.applied) " · session tweaks applied" else " · nothing applied")
            root.lastError?.let { append(" · error: ").append(it.take(40)) }
        }
    }

    // ---- GL thread ----------------------------------------------------------

    fun onSurfaceCreated() {
        NativeBridge.nativeOnSurfaceCreated(nativeApp)
        tracking.onGlSurfaceCreated()
        shell.onGlContextLost()
        optionsDirty = true
    }

    fun onSurfaceChanged(width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
        NativeBridge.nativeOnSurfaceChanged(nativeApp, width, height)
        tracking.onSurfaceChanged(width, height)
    }

    fun onDrawFrame() {
        while (true) (pending.poll() ?: break).invoke()
        if (optionsDirty) {
            optionsDirty = false
            NativeBridge.nativeSetRenderOptions(
                nativeApp, minOf(settings.renderScale, renderScaleCap), minOf(settings.msaa, msaaCap),
                (settings.predictionMs * 1e6f).toLong(),
            )
        }
        val predictedNs = NativeBridge.nativeBeginFrame(nativeApp, poseOut)
        if (predictedNs == 0L) return

        val now = System.nanoTime()
        ctx.dt = if (lastFrameNs == 0L) 1f / 60f else ((now - lastFrameNs) / 1e9f).coerceIn(0f, 0.1f)
        lastFrameNs = now
        ctx.time = (now - startNs) / 1e9
        ctx.frameIndex++
        ctx.predictedTimeNs = predictedNs

        // Cardboard: low-latency rotation (+ neck model). TrackingManager adds
        // the ARCore position (6DoF) or keeps 3DoF.
        val cardboard = Pose(Vec3.of(poseOut, 0), Quat.of(poseOut, 3))
        val prevRot = lastCardboardRotation
        val angularSpeed = if (prevRot != null && ctx.dt > 0f) prevRot.angleTo(cardboard.rotation) / ctx.dt else 0f
        lastCardboardRotation = cardboard.rotation
        ctx.head = tracking.update(ctx, cardboard, angularSpeed)

        headPosition = ctx.head.position
        if (firstFrame) {
            firstFrame = false
            shell.onFirstFrame(ctx.head)
        }
        if (recenterFrames > 0 && --recenterFrames == 0) shell.showLauncher(ctx.head)

        hands.update(ctx)
        handInput.update(ctx)

        input.gaze.isActive = true
        input.gaze.isPressed = screenPressed || handInput.gazePinched
        input.update(ctx)
        scene.update(ctx)

        drawList.clear()
        scene.draw(drawList, ctx)
        handInput.draw(drawList, ctx)
        if (settings.handTracking) TrackingZoneHint.draw(drawList, ctx, hands, tracking)
        if (settings.handOverlay2d) {
            for (h in hands.hands) HandRenderer.drawOverlay2d(drawList, h, settings.passthroughDepth)
        }
        PointerVisuals.drawReticle(drawList, ctx, input.gaze)

        writePose(ctx.head, headOut)
        scene.environment.clearColor(clearColor)
        NativeBridge.nativeDrawFrame(nativeApp, headOut, drawList.buffer, drawList.count, clearColor)
        renderFps.tick(now)
    }

    private fun writePose(p: Pose, out: FloatArray) {
        out[0] = p.position.x; out[1] = p.position.y; out[2] = p.position.z
        out[3] = p.rotation.x; out[4] = p.rotation.y; out[5] = p.rotation.z; out[6] = p.rotation.w
    }
}
