package dev.note8vr.content

import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Ray
import dev.note8vr.math.Vec3
import dev.note8vr.render.Color
import dev.note8vr.render.DrawFlags
import dev.note8vr.render.DrawKind
import dev.note8vr.render.DrawList
import dev.note8vr.render.MeshId
import dev.note8vr.xr.Collider
import dev.note8vr.xr.Entity
import dev.note8vr.xr.FrameContext
import dev.note8vr.xr.InputEvent
import dev.note8vr.xr.InteractableComponent
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

/**
 * Input test surface within arm's reach (stage 4):
 *  - upper strip: drag (pinch-hold, box button or finger) to scroll a row of tiles, with fling
 *  - lower area: draw dots with any pointer, including the index fingertip (direct touch)
 *  - bar under the pad: drag to move the pad (it turns to face you)
 *  - corner dot: drag to resize
 * Same interactions the View panels of stage 5 use.
 */
class TouchPad : Entity("touchPad") {
    private val width = 0.40f
    private val height = 0.26f

    private val surface = Entity("touchPad.surface")
    private val handle = Entity("touchPad.handle")
    private val corner = Entity("touchPad.corner")

    private class Dot(val x: Float, val y: Float, val born: Double, val color: Color)
    private val dots = ArrayDeque<Dot>()

    private var scrollX = 0f
    private var scrollVelocity = 0f
    private val tileCount = 12
    private val tileSize = 0.07f
    private val tileStep = 0.085f

    private class Drag(var mode: Int, var startU: Float, var startScroll: Float, var lastX: Float, var lastT: Double,
                       var lastDotX: Float = Float.NaN, var lastDotY: Float = Float.NaN)
    private val drags = HashMap<String, Drag>()

    private var handleHover = 0
    private var cornerHover = 0
    private var moveDistance = 0f
    private var moveOffset = Vec3.ZERO
    private var movingKey: String? = null
    private var resizeKey: String? = null
    private var resizeStartScale = 1f
    private var resizeStartDist = 1f
    private var time = 0.0
    private var headPos = Vec3.ZERO

    init {
        surface.collider = Collider.Quad(width, height)
        handle.collider = Collider.Quad(0.14f, 0.03f)
        handle.localPose = Pose(Vec3(0f, -height / 2f - 0.03f, 0f))
        corner.collider = Collider.Sphere(0.018f)
        corner.localPose = Pose(Vec3(width / 2f + 0.012f, -height / 2f - 0.012f, 0.002f))
        addChild(surface)
        addChild(handle)
        addChild(corner)
        surface.addComponent(InteractableComponent(acceptsDirectTouch = true) { _, ev -> onSurface(ev) })
        handle.addComponent(InteractableComponent(acceptsDirectTouch = true) { _, ev -> onHandle(ev) })
        corner.addComponent(InteractableComponent { _, ev -> onCorner(ev) })
    }

    /** Places the pad in front of and below the head, facing it. */
    fun placeInFront(head: Pose, eyeHeight: Float) {
        val yaw = Quat.fromYaw(head.rotation.yaw())
        val pos = Vec3(head.position.x, eyeHeight, head.position.z) + yaw.rotate(Vec3(-0.12f, -0.30f, -0.42f))
        val eye = Vec3(head.position.x, eyeHeight, head.position.z)
        localPose = Pose(pos, Quat.lookRotation(pos - eye))
        localScale = Vec3.ONE
    }

    private fun key(ev: InputEvent) = "${ev.source}.${ev.pointer}"

    private fun scale() = localScale.x

    /** Hit point on the pad plane in pad-local meters (unscaled pad units), even outside the pad. */
    private fun planePoint(ray: Ray): Pair<Float, Float>? {
        val s = scale()
        val hit = ray.intersectQuad(worldPose, width * s, height * s, margin = 10f) ?: return null
        return (hit.u - 0.5f) * width to (hit.v - 0.5f) * height
    }

    private fun onSurface(ev: InputEvent) {
        val k = key(ev)
        when (ev.action) {
            InputEvent.Action.DOWN -> {
                val (x, y) = planePoint(ev.ray) ?: return
                val scrollMode = y > 0f
                val d = Drag(if (scrollMode) MODE_SCROLL else MODE_DRAW, x, scrollX, x, time)
                drags[k] = d
                if (scrollMode) scrollVelocity = 0f else addDot(d, x, y, ev)
            }
            InputEvent.Action.MOVE -> {
                val d = drags[k] ?: return
                val (x, y) = planePoint(ev.ray) ?: return
                if (d.mode == MODE_SCROLL) {
                    scrollX = clampScroll(d.startScroll + (x - d.startU))
                    val dt = (time - d.lastT).toFloat()
                    if (dt > 1e-3f) scrollVelocity += ((x - d.lastX) / dt - scrollVelocity) * 0.5f
                    d.lastX = x
                    d.lastT = time
                } else if (abs(x) <= width / 2f && abs(y) <= height / 2f) {
                    addDot(d, x, y, ev)
                }
            }
            InputEvent.Action.UP, InputEvent.Action.CANCEL -> {
                val d = drags.remove(k)
                if (d?.mode != MODE_SCROLL) scrollVelocity = 0f
            }
            else -> Unit
        }
    }

    private fun addDot(d: Drag, x: Float, y: Float, ev: InputEvent) {
        if (!d.lastDotX.isNaN() && abs(x - d.lastDotX) + abs(y - d.lastDotY) < 0.006f) return
        d.lastDotX = x
        d.lastDotY = y
        val color = when (ev.source) {
            InputEvent.Source.DIRECT_TOUCH -> Color(0.55f, 0.85f, 1f)
            InputEvent.Source.HAND_RAY -> if (ev.pointer == InputEvent.Pointer.LEFT) Color(0.45f, 0.7f, 1f) else Color(1f, 0.66f, 0.36f)
            else -> Color(1f, 1f, 1f)
        }
        dots.addLast(Dot(x, y, time, color))
        while (dots.size > MAX_DOTS) dots.removeFirst()
    }

    private fun onHandle(ev: InputEvent) {
        val k = key(ev)
        when (ev.action) {
            InputEvent.Action.HOVER_ENTER -> handleHover++
            InputEvent.Action.HOVER_EXIT -> handleHover = (handleHover - 1).coerceAtLeast(0)
            InputEvent.Action.DOWN -> {
                val hit = ev.hitPoint ?: return
                movingKey = k
                moveDistance = ev.hitDistance
                moveOffset = worldPose.position - hit
            }
            InputEvent.Action.MOVE -> {
                if (movingKey != k) return
                val p = ev.ray.at(moveDistance) + moveOffset
                val target = Quat.lookRotation(p - headPos)
                localPose = Pose(p, Quat.slerp(localPose.rotation, target, 0.25f))
            }
            InputEvent.Action.UP, InputEvent.Action.CANCEL -> if (movingKey == k) movingKey = null
            else -> Unit
        }
    }

    private fun onCorner(ev: InputEvent) {
        val k = key(ev)
        when (ev.action) {
            InputEvent.Action.HOVER_ENTER -> cornerHover++
            InputEvent.Action.HOVER_EXIT -> cornerHover = (cornerHover - 1).coerceAtLeast(0)
            InputEvent.Action.DOWN -> {
                val (x, y) = planePoint(ev.ray) ?: return
                resizeKey = k
                resizeStartScale = scale()
                resizeStartDist = (x * x + y * y).let { kotlin.math.sqrt(it) * scale() }.coerceAtLeast(0.05f)
            }
            InputEvent.Action.MOVE -> {
                if (resizeKey != k) return
                val (x, y) = planePoint(ev.ray) ?: return
                val dist = kotlin.math.sqrt(x * x + y * y) * scale()
                localScale = Vec3.uniform((resizeStartScale * dist / resizeStartDist).coerceIn(0.5f, 2.5f))
            }
            InputEvent.Action.UP, InputEvent.Action.CANCEL -> if (resizeKey == k) resizeKey = null
            else -> Unit
        }
    }

    private fun clampScroll(x: Float): Float {
        val content = (tileCount - 1) * tileStep + tileSize + 0.04f
        val min = -(content - width).coerceAtLeast(0f)
        return x.coerceIn(min, 0f)
    }

    override fun onUpdate(ctx: FrameContext) {
        time = ctx.time
        headPos = ctx.head.position
        if (drags.values.none { it.mode == MODE_SCROLL } && abs(scrollVelocity) > 1e-3f) {
            val before = scrollX
            scrollX = clampScroll(scrollX + scrollVelocity * ctx.dt)
            if (scrollX == before) scrollVelocity = 0f
            scrollVelocity *= exp(-ctx.dt / 0.35f)
        }
        while (dots.isNotEmpty() && time - dots.first().born > DOT_LIFE_S) dots.removeFirst()
    }

    override fun onDraw(list: DrawList, ctx: FrameContext) {
        val pose = worldPose
        val s = scale()
        fun at(x: Float, y: Float, z: Float) = pose.transformPoint(Vec3(x * s, y * s, z * s))

        list.add(DrawKind.UNLIT, MeshId.QUAD, pose, Vec3(width * s, height * s, 1f), BACKGROUND, DrawFlags.TRANSPARENT)
        // Divider between the scroll strip and the drawing area.
        list.add(DrawKind.UNLIT, MeshId.QUAD, Pose(at(0f, 0f, 0.001f), pose.rotation), Vec3(width * s * 0.94f, 0.002f * s, 1f),
            Color(1f, 1f, 1f, 0.15f), DrawFlags.TRANSPARENT)

        // Scrollable tiles (hidden past the edges).
        val y = height * 0.25f
        val left = -width / 2f + 0.02f + tileSize / 2f
        for (i in 0 until tileCount) {
            val x = left + i * tileStep + scrollX
            val edge = width / 2f - tileSize / 2f - 0.01f
            if (abs(x) > edge + tileSize * 0.5f) continue
            val fade = (1f - (abs(x) - edge).coerceAtLeast(0f) / (tileSize * 0.5f)).coerceIn(0f, 1f)
            val c = TILE_COLORS[i % TILE_COLORS.size]
            list.add(DrawKind.UNLIT, MeshId.QUAD, Pose(at(x, y, 0.002f), pose.rotation), Vec3.uniform(tileSize * s * fade.coerceAtLeast(0.3f)),
                c.withAlpha(0.95f * fade), DrawFlags.TRANSPARENT)
        }

        // Drawn dots fade out.
        for (d in dots) {
            val a = (1f - ((time - d.born) / DOT_LIFE_S).toFloat()).coerceIn(0f, 1f)
            list.add(DrawKind.UNLIT, MeshId.SPHERE, Pose(at(d.x, d.y, 0.003f), pose.rotation), Vec3(0.005f * s, 0.005f * s, 0.0005f),
                d.color.withAlpha(a), DrawFlags.TRANSPARENT)
        }

        // Move bar and resize corner.
        val hBright = if (movingKey != null) 0.95f else if (handleHover > 0) 0.8f else 0.45f
        list.add(DrawKind.UNLIT, MeshId.QUAD, Pose(at(0f, -height / 2f - 0.03f, 0.001f), pose.rotation),
            Vec3(0.12f * s, 0.012f * s, 1f), Color(1f, 1f, 1f, hBright), DrawFlags.TRANSPARENT)
        val cBright = if (resizeKey != null) 0.95f else if (cornerHover > 0) 0.8f else 0.45f
        list.add(DrawKind.UNLIT, MeshId.SPHERE, Pose(at(width / 2f + 0.012f, -height / 2f - 0.012f, 0.002f), pose.rotation),
            Vec3(0.008f * s, 0.008f * s, 0.001f), Color(1f, 1f, 1f, cBright), DrawFlags.TRANSPARENT)
    }

    companion object {
        private const val MODE_SCROLL = 1
        private const val MODE_DRAW = 2
        private const val MAX_DOTS = 160
        private const val DOT_LIFE_S = 6.0
        private val BACKGROUND = Color(0.08f, 0.10f, 0.14f, 0.82f)
        private val TILE_COLORS = listOf(
            Color.rgb(0x8AB4F8), Color.rgb(0xF28B82), Color.rgb(0xFDD663),
            Color.rgb(0x81C995), Color.rgb(0xC58AF9), Color.rgb(0x78D9EC),
        )
    }
}
