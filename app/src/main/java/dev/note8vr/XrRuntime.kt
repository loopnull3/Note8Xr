package dev.note8vr

import dev.note8vr.content.DemoCubes
import dev.note8vr.input.InputSystem
import dev.note8vr.input.PointerVisuals
import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Vec3
import dev.note8vr.render.DrawList
import dev.note8vr.render.FpsCounter
import dev.note8vr.render.NativeBridge
import dev.note8vr.xr.FrameContext
import dev.note8vr.xr.XrScene

/**
 * The VR runtime. Owns the scene, input and tracking, and runs the frame
 * loop on the GL thread:
 *   head pose -> input -> scene update -> draw list -> native stereo render.
 */
class XrRuntime(private val nativeApp: Long, val settings: AppSettings) {
    val scene = XrScene()
    val input = InputSystem(scene)
    val renderFps = FpsCounter()

    private val drawList = DrawList()
    private val ctx = FrameContext()
    private val poseOut = FloatArray(7)
    private val headOut = FloatArray(7)
    private val clearColor = FloatArray(4)
    private val startNs = System.nanoTime()
    private var lastFrameNs = 0L

    @Volatile private var optionsDirty = true
    @Volatile private var eyeHeight = settings.eyeHeight
    /** Screen touch state (the VR box button presses the screen). */
    @Volatile var screenPressed = false

    init {
        settings.addListener {
            optionsDirty = true
            eyeHeight = settings.eyeHeight
        }
        scene.root.addChild(DemoCubes(eyeHeight))
    }

    // ---- GL thread ----------------------------------------------------------

    fun onSurfaceCreated() {
        NativeBridge.nativeOnSurfaceCreated(nativeApp)
        optionsDirty = true
    }

    fun onSurfaceChanged(width: Int, height: Int) {
        NativeBridge.nativeOnSurfaceChanged(nativeApp, width, height)
    }

    fun onDrawFrame() {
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

        // 3DoF: Cardboard rotation (+ its neck model offset), standing on the floor origin.
        val cardboard = Pose(Vec3.of(poseOut, 0), Quat.of(poseOut, 3))
        ctx.head = Pose(cardboard.position + Vec3(0f, eyeHeight, 0f), cardboard.rotation)

        input.gaze.isActive = true
        input.gaze.isPressed = screenPressed
        input.update(ctx)
        scene.update(ctx)

        drawList.clear()
        scene.draw(drawList, ctx)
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
