package dev.note8vr

import android.app.Activity
import dev.note8vr.hands.HandRenderer
import dev.note8vr.hands.HandTracker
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
    @Volatile private var eyeHeight = settings.eyeHeight
    @Volatile private var headPosition = Vec3.ZERO
    /** Screen touch state (the VR box button presses the screen). */
    @Volatile var screenPressed = false

    /** UI thread -> GL thread actions are posted here and run at the start of the next frame. */
    private val pending = java.util.concurrent.ConcurrentLinkedQueue<() -> Unit>()

    init {
        settings.addListener {
            optionsDirty = true
            eyeHeight = settings.eyeHeight
        }
        shell = Shell(scene, panelHost, this, eyeHeight)
        handInput.onPalmUp = { shell.toggleLauncher(ctx.head) }
        scene.environment.passthroughDrawer = tracking::drawPassthrough
    }

    fun post(action: () -> Unit) {
        pending.add(action)
    }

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
        return "%s · %s · %.0f fps".format(space, dof, renderFps.fps)
    }

    override fun debugText(): String {
        val sb = StringBuilder()
        sb.append("render   %5.1f fps  scale %.2f  msaa %d\n".format(renderFps.fps, settings.renderScale, settings.msaa))
        sb.append("tracking %s\n".format(tracking.statusText))
        sb.append("camera   %5.1f fps  (%s)\n".format(tracking.cameraFps, tracking.mode.name.lowercase()))
        val h = hands
        sb.append("hands    %5.1f fps  %s  latency %.0f ms\n".format(h.fps, h.delegateName, h.latencyMs))
        val l = if (h.left.isTracked) "L tracked" else "L -"
        val r = if (h.right.isTracked) "R tracked" else "R -"
        sb.append("         %s   %s\n".format(l, r))
        h.lastError?.let { sb.append("         error: %s\n".format(it.take(60))) }
        val p = headPosition
        sb.append("head     x %+.2f  y %+.2f  z %+.2f m\n".format(p.x, p.y, p.z))
        sb.append("space    %s · passthrough %s\n".format(if (isFullSpace) "Full" else "Home", if (isPassthroughOn) "on" else "off"))
        val rt = Runtime.getRuntime()
        sb.append("memory   %d / %d MB".format((rt.totalMemory() - rt.freeMemory()) shr 20, rt.maxMemory() shr 20))
        return sb.toString()
    }

    // ---- GL thread ----------------------------------------------------------

    fun onSurfaceCreated() {
        NativeBridge.nativeOnSurfaceCreated(nativeApp)
        tracking.onGlSurfaceCreated()
        shell.onGlContextLost()
        optionsDirty = true
    }

    fun onSurfaceChanged(width: Int, height: Int) {
        NativeBridge.nativeOnSurfaceChanged(nativeApp, width, height)
        tracking.onSurfaceChanged(width, height)
    }

    fun onDrawFrame() {
        while (true) (pending.poll() ?: break).invoke()
        if (optionsDirty) {
            optionsDirty = false
            NativeBridge.nativeSetRenderOptions(
                nativeApp, settings.renderScale, settings.msaa, (settings.predictionMs * 1e6f).toLong(),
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
