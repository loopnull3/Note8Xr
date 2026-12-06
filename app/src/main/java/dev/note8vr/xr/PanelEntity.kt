package dev.note8vr.xr

import android.view.MotionEvent
import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Ray
import dev.note8vr.math.Vec3
import dev.note8vr.panel.PanelSurface
import dev.note8vr.render.Color
import dev.note8vr.render.DrawFlags
import dev.note8vr.render.DrawKind
import dev.note8vr.render.DrawList
import dev.note8vr.render.MeshId
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A spatial panel showing Android Views (SceneCore PanelEntity counterpart).
 * Physical size = pixel size / [pixelsPerMeter]. Chrome in Android XR style:
 * a move bar under the panel (drag to move; the panel turns to face you), a
 * close button next to it, and a resize corner (drag; the content reflows on
 * release).
 */
class PanelEntity(
    name: String,
    val surface: PanelSurface,
    private val pixelsPerMeter: Float = 1000f,
) : Entity(name) {
    var isMovable = true
    var isResizable = true
    var onCloseRequested: ((PanelEntity) -> Unit)? = null
    var minSizePx = 360
    var maxSizePx = 1400

    val widthM: Float get() = surface.widthPx / pixelsPerMeter
    val heightM: Float get() = surface.heightPx / pixelsPerMeter

    private val content = Entity("$name.content")
    private val moveBar = Entity("$name.move")
    private val closeButton = Entity("$name.close")
    private val resizeCorner = Entity("$name.resize")

    private var contentHover = 0
    private var barHover = 0
    private var closeHover = 0
    private var cornerHover = 0
    private var glow = 0f
    private var chromeAlpha = 0f
    private var headPos = Vec3.ZERO

    // Content touch (one pointer at a time).
    private var touchKey: String? = null
    private var downU = 0f
    private var downV = 0f
    private var lastU = 0f
    private var lastV = 0f
    private var slopExceeded = false

    // Move / resize drags.
    private var moveKey: String? = null
    private var moveDistance = 0f
    private var moveOffset = Vec3.ZERO
    private var resizeKey: String? = null
    private var resizeStartDist = 1f
    /** Visual scale while resizing; applied to the pixel size on release. */
    private var liveScale = 1f

    init {
        addChild(content)
        addChild(moveBar)
        addChild(closeButton)
        addChild(resizeCorner)
        content.addComponent(InteractableComponent(acceptsDirectTouch = true) { _, ev -> onContent(ev) })
        moveBar.addComponent(InteractableComponent(acceptsDirectTouch = true) { _, ev -> onMoveBar(ev) })
        closeButton.addComponent(InteractableComponent { _, ev -> onClose(ev) })
        resizeCorner.addComponent(InteractableComponent { _, ev -> onResize(ev) })
        layoutChrome()
    }

    /** Places the panel at [position] facing [viewer]. */
    fun placeFacing(position: Vec3, viewer: Vec3) {
        localPose = Pose(position, facing(position, viewer))
    }

    private fun facing(position: Vec3, viewer: Vec3): Quat {
        val dir = position - viewer
        // Mostly upright: limit the pitch so panels above/below tilt only a little.
        val flat = dir.flat()
        val pitched = if (flat.length() > 1e-3f) Vec3(dir.x, dir.y * 0.6f, dir.z) else dir
        return Quat.lookRotation(pitched)
    }

    private fun layoutChrome() {
        val w = widthM
        val h = heightM
        content.collider = Collider.Quad(w, h)
        moveBar.collider = Collider.Quad(0.2f, 0.045f)
        moveBar.localPose = Pose(Vec3(0f, -h / 2f - BAR_GAP, 0f))
        closeButton.collider = Collider.Sphere(0.02f)
        closeButton.localPose = Pose(Vec3(0.13f, -h / 2f - BAR_GAP, 0f))
        resizeCorner.collider = Collider.Sphere(0.024f)
        resizeCorner.localPose = Pose(Vec3(w / 2f + 0.012f, -h / 2f - 0.012f, 0.002f))
    }

    private fun key(ev: InputEvent) = "${ev.source}.${ev.pointer}"

    /** Pointer position on the panel plane in uv, even outside the panel (drags). */
    private fun planeUv(ray: Ray): Pair<Float, Float>? {
        val s = worldScale.x
        val hit = ray.intersectQuad(content.worldPose, widthM * s, heightM * s, margin = 10f) ?: return null
        return hit.u to hit.v
    }

    private fun onContent(ev: InputEvent) {
        val k = key(ev)
        when (ev.action) {
            InputEvent.Action.HOVER_ENTER -> { contentHover++; if (!ev.u.isNaN()) surface.hover(ev.u, ev.v) }
            InputEvent.Action.HOVER_MOVE -> if (!ev.u.isNaN() && touchKey == null) surface.hover(ev.u, ev.v)
            InputEvent.Action.HOVER_EXIT -> {
                contentHover = (contentHover - 1).coerceAtLeast(0)
                if (contentHover == 0) surface.hover(Float.NaN, Float.NaN)
            }
            InputEvent.Action.DOWN -> {
                if (touchKey != null) return
                val (u, v) = if (!ev.u.isNaN()) ev.u to ev.v else planeUv(ev.ray) ?: return
                touchKey = k
                downU = u; downV = v; lastU = u; lastV = v
                slopExceeded = false
                surface.touch(MotionEvent.ACTION_DOWN, u, v)
            }
            InputEvent.Action.MOVE -> {
                if (touchKey != k) return
                val (u, v) = planeUv(ev.ray) ?: return
                if (!slopExceeded) {
                    val dx = (u - downU) * surface.widthPx
                    val dy = (v - downV) * surface.heightPx
                    // Pointer jitter (hand ray / monocular depth) must not turn a tap into a scroll.
                    if (hypot(dx, dy) < TAP_SLOP_PX) return
                    slopExceeded = true
                }
                lastU = u; lastV = v
                surface.touch(MotionEvent.ACTION_MOVE, u, v)
            }
            InputEvent.Action.UP -> {
                if (touchKey != k) return
                touchKey = null
                surface.touch(MotionEvent.ACTION_UP, lastU, lastV)
            }
            InputEvent.Action.CANCEL -> {
                if (touchKey != k) return
                touchKey = null
                surface.touch(MotionEvent.ACTION_CANCEL, lastU, lastV)
            }
        }
    }

    private fun onMoveBar(ev: InputEvent) {
        val k = key(ev)
        when (ev.action) {
            InputEvent.Action.HOVER_ENTER -> barHover++
            InputEvent.Action.HOVER_EXIT -> barHover = (barHover - 1).coerceAtLeast(0)
            InputEvent.Action.DOWN -> {
                if (moveKey != null || !isMovable) return
                val hit = ev.hitPoint ?: return
                moveKey = k
                moveDistance = ev.hitDistance
                moveOffset = worldPose.position - hit
            }
            InputEvent.Action.MOVE -> {
                if (moveKey != k) return
                val p = ev.ray.at(moveDistance) + moveOffset
                val target = facing(p, headPos)
                setWorldPose(Pose(p, Quat.slerp(worldPose.rotation, target, 0.25f)))
            }
            InputEvent.Action.UP, InputEvent.Action.CANCEL -> if (moveKey == k) moveKey = null
            else -> Unit
        }
    }

    private fun onClose(ev: InputEvent) {
        when (ev.action) {
            InputEvent.Action.HOVER_ENTER -> closeHover++
            InputEvent.Action.HOVER_EXIT -> closeHover = (closeHover - 1).coerceAtLeast(0)
            InputEvent.Action.DOWN -> onCloseRequested?.invoke(this)
            else -> Unit
        }
    }

    private fun onResize(ev: InputEvent) {
        val k = key(ev)
        when (ev.action) {
            InputEvent.Action.HOVER_ENTER -> cornerHover++
            InputEvent.Action.HOVER_EXIT -> cornerHover = (cornerHover - 1).coerceAtLeast(0)
            InputEvent.Action.DOWN -> {
                if (resizeKey != null || !isResizable) return
                val (u, v) = planeUv(ev.ray) ?: return
                resizeKey = k
                resizeStartDist = cornerDistance(u, v).coerceAtLeast(0.05f)
                liveScale = 1f
            }
            InputEvent.Action.MOVE -> {
                if (resizeKey != k) return
                val (u, v) = planeUv(ev.ray) ?: return
                val minS = minSizePx.toFloat() / min(surface.widthPx, surface.heightPx)
                val maxS = maxSizePx.toFloat() / maxOf(surface.widthPx, surface.heightPx)
                liveScale = (cornerDistance(u, v) / resizeStartDist).coerceIn(minS, maxS)
            }
            InputEvent.Action.UP, InputEvent.Action.CANCEL -> {
                if (resizeKey != k) return
                resizeKey = null
                commitResize()
            }
            else -> Unit
        }
    }

    /** Distance from the panel center (meters, in the unscaled panel) for uv on its plane. */
    private fun cornerDistance(u: Float, v: Float): Float {
        val x = (u - 0.5f) * widthM
        val y = (v - 0.5f) * heightM
        return sqrt(x * x + y * y)
    }

    /** Keeps the physical size reached while dragging, as more pixels (content reflows) instead of a zoom. */
    private fun commitResize() {
        val s = liveScale
        liveScale = 1f
        if (abs(s - 1f) < 0.02f) return
        val w = (surface.widthPx * s).roundToInt().coerceIn(minSizePx, maxSizePx)
        val h = (surface.heightPx * s).roundToInt().coerceIn(minSizePx, maxSizePx)
        surface.resize(w, h)
        layoutChrome()
    }

    fun setVisible(visible: Boolean) {
        isEnabled = visible
        surface.isVisible = visible
    }

    override fun onUpdate(ctx: FrameContext) {
        headPos = ctx.head.position
        surface.isVisible = isActive
        val hovered = contentHover > 0 || barHover > 0 || cornerHover > 0 || closeHover > 0 ||
            moveKey != null || resizeKey != null || touchKey != null
        val k = 1f - exp(-ctx.dt / 0.12f)
        glow += ((if (hovered) 1f else 0f) - glow) * k
        chromeAlpha += ((if (hovered) 1f else 0.35f) - chromeAlpha) * k
        localScale = Vec3.uniform(liveScale)
        closeButton.isEnabled = onCloseRequested != null
        resizeCorner.isEnabled = isResizable
        moveBar.isEnabled = isMovable
        if (content.collider.let { it !is Collider.Quad || it.width != widthM || it.height != heightM }) layoutChrome()
    }

    override fun onDraw(list: DrawList, ctx: FrameContext) {
        val pose = content.worldPose
        val s = worldScale.x
        val w = widthM * s
        val h = heightM * s
        if (surface.updateGl()) {
            list.add(
                DrawKind.OES, MeshId.QUAD, pose, Vec3(w, h, 1f), Color.WHITE, DrawFlags.BLEND,
                surface.textureId, surface.uv, p0 = CORNER_RADIUS, p1 = w / h, p2 = glow * 0.9f,
            )
        } else {
            list.add(DrawKind.UNLIT, MeshId.QUAD, pose, Vec3(w, h, 1f), Color(0.13f, 0.13f, 0.14f, 0.9f), DrawFlags.TRANSPARENT)
        }
        val base = worldPose
        fun at(x: Float, y: Float) = base.transformPoint(Vec3(x * s, y * s, 0.002f))
        if (isMovable) {
            val a = if (moveKey != null) 1f else if (barHover > 0) 0.9f else 0.25f + 0.35f * chromeAlpha
            list.add(DrawKind.UNLIT, MeshId.QUAD, Pose(at(0f, -heightM / 2f - BAR_GAP), base.rotation),
                Vec3(0.12f * s, 0.011f * s, 1f), Color(1f, 1f, 1f, a), DrawFlags.TRANSPARENT)
        }
        if (onCloseRequested != null) {
            val a = if (closeHover > 0) 1f else 0.2f + 0.4f * chromeAlpha
            val p = Pose(at(0.13f, -heightM / 2f - BAR_GAP), base.rotation)
            list.add(DrawKind.UNLIT, MeshId.SPHERE, p, Vec3(0.013f * s, 0.013f * s, 0.001f),
                Color(0.25f, 0.25f, 0.27f, a), DrawFlags.TRANSPARENT)
            // "x" mark: two thin crossed bars.
            for (angle in floatArrayOf(0.785f, -0.785f)) {
                val r = base.rotation * Quat.axisAngle(Vec3(0f, 0f, 1f), angle)
                list.add(DrawKind.UNLIT, MeshId.QUAD, Pose(p.position + base.forward * -0.001f, r),
                    Vec3(0.012f * s, 0.0022f * s, 1f), Color(1f, 1f, 1f, min(1f, a + 0.3f)), DrawFlags.TRANSPARENT)
            }
        }
        if (isResizable && (chromeAlpha > 0.4f || resizeKey != null)) {
            val a = if (resizeKey != null || cornerHover > 0) 1f else chromeAlpha * 0.7f
            list.add(DrawKind.UNLIT, MeshId.RING, Pose(at(widthM / 2f + 0.012f, -heightM / 2f - 0.012f), base.rotation),
                Vec3.uniform(0.012f * s), Color(1f, 1f, 1f, a), DrawFlags.TRANSPARENT)
        }
    }

    /** Frees the display and texture (GL thread). */
    fun release() {
        surface.release()
    }

    companion object {
        private const val BAR_GAP = 0.035f
        private const val TAP_SLOP_PX = 14f
        private const val CORNER_RADIUS = 0.035f
    }
}
