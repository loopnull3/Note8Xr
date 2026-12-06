package dev.note8vr

import android.content.Context
import dev.note8vr.content.DemoCubes
import dev.note8vr.content.QuickMenu
import dev.note8vr.content.TouchPad
import dev.note8vr.hands.HandRenderer
import dev.note8vr.hands.HandTracker
import dev.note8vr.input.HandInteraction
import dev.note8vr.input.InputSystem
import dev.note8vr.input.PointerVisuals
import dev.note8vr.render.Color
import dev.note8vr.render.MeshId
import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Vec3
import dev.note8vr.render.DrawList
import dev.note8vr.render.FpsCounter
import dev.note8vr.render.NativeBridge
import dev.note8vr.tracking.TrackingManager
import dev.note8vr.xr.FrameContext
import dev.note8vr.xr.XrScene

/**
 * The VR runtime. Owns the scene, input and tracking, and runs the frame
 * loop on the GL thread:
 *   head pose -> input -> scene update -> draw list -> native stereo render.
 */
class XrRuntime(context: Context, private val nativeApp: Long, val settings: AppSettings) {
    val scene = XrScene()
    val input = InputSystem(scene)
    val renderFps = FpsCounter()
    val tracking = TrackingManager(context, settings)
    val hands = HandTracker(context, settings, tracking)
    val handInput = HandInteraction(scene, input, settings, hands.hands)

    private val cubes: DemoCubes
    private val touchPad = TouchPad()
    private val quickMenu = QuickMenu()
    private var contentPlaced = false

    private val drawList = DrawList()
    private val ctx = FrameContext()
    private val poseOut = FloatArray(7)
    private val headOut = FloatArray(7)
    private val clearColor = FloatArray(4)
    private val startNs = System.nanoTime()
    private var lastFrameNs = 0L
    private var lastCardboardRotation: Quat? = null

    @Volatile private var optionsDirty = true
    @Volatile private var eyeHeight = settings.eyeHeight
    /** Screen touch state (the VR box button presses the screen). */
    @Volatile var screenPressed = false

    init {
        settings.addListener {
            optionsDirty = true
            eyeHeight = settings.eyeHeight
        }
        cubes = scene.root.addChild(DemoCubes(eyeHeight))
        scene.root.addChild(touchPad)
        scene.root.addChild(quickMenu)
        quickMenu.setItems(listOf(
            QuickMenu.Item("recenter", Color.rgb(0x5F6368), MeshId.RING) { recenter() },
            QuickMenu.Item("passthrough", Color.rgb(0x1A73E8), MeshId.QUAD) { togglePassthrough() },
            QuickMenu.Item("reset", Color.rgb(0xE8710A), MeshId.CUBE) { resetScene() },
            QuickMenu.Item("rays", Color.rgb(0x188038), MeshId.CYLINDER) { settings.handRays = !settings.handRays },
        ))
        handInput.onPalmUp = { quickMenu.toggle(ctx.head) }
        scene.environment.passthroughDrawer = tracking::drawPassthrough
        // Home Space default: passthrough on.
        scene.environment.preferredPassthroughOpacity = 1f
    }

    /** UI thread -> GL thread actions are posted here and run at the start of the next frame. */
    private val pending = java.util.concurrent.ConcurrentLinkedQueue<() -> Unit>()

    fun post(action: () -> Unit) {
        pending.add(action)
    }

    fun recenter() {
        NativeBridge.nativeRecenter(nativeApp)
        post { tracking.recenter() }
    }

    fun togglePassthrough() = post {
        val env = scene.environment
        env.preferredPassthroughOpacity = if (env.preferredPassthroughOpacity > 0.5f) 0f else 1f
    }

    /** Cubes back to their slots, test pad back in front of the user. */
    fun resetScene() = post {
        handInput.releaseAll(ctx)
        cubes.reset(eyeHeight)
        touchPad.placeInFront(ctx.head, eyeHeight)
    }

    fun toggleQuickMenu() = post { quickMenu.toggle(ctx.head) }

    // ---- GL thread ----------------------------------------------------------

    fun onSurfaceCreated() {
        NativeBridge.nativeOnSurfaceCreated(nativeApp)
        tracking.onGlSurfaceCreated()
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

        if (!contentPlaced) {
            contentPlaced = true
            touchPad.placeInFront(ctx.head, eyeHeight)
        }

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
