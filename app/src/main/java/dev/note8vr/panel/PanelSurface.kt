package dev.note8vr.panel

import android.app.Presentation
import android.graphics.SurfaceTexture
import android.graphics.drawable.ColorDrawable
import android.hardware.display.VirtualDisplay
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import java.util.concurrent.atomic.AtomicBoolean

/**
 * An Android View hierarchy rendered into a GL texture:
 *   OES texture <- SurfaceTexture <- private VirtualDisplay <- Presentation(content view)
 * so ordinary widgets (buttons, switches, seek bars, scroll views) work on a
 * spatial panel. Pointer input is injected as touch / hover MotionEvents.
 *
 * Threads: [updateGl], [resize], [touch], [hover] are called on the GL thread;
 * everything that touches the display or views is posted to the main thread.
 */
class PanelSurface(
    val name: String,
    widthPx: Int,
    heightPx: Int,
    val densityDpi: Int,
    private val host: PanelHost,
    private val content: PanelContent,
) {
    @Volatile var widthPx = widthPx
        private set
    @Volatile var heightPx = heightPx
        private set
    /** Set by the owning entity; only visible panels are ticked. */
    @Volatile var isVisible = false

    // ---- GL thread state -------------------------------------------------------------
    var textureId = 0
        private set
    /** Texture coordinates of the quad corners BL, BR, TL, TR. */
    val uv = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
    var hasFrame = false
        private set
    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null
    private val frameAvailable = AtomicBoolean(false)
    private val matrix = FloatArray(16)
    @Volatile private var released = false

    // ---- main thread state -----------------------------------------------------------
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var downTime = 0L
    private var hovering = false

    /** Latches the newest panel frame; creates the GL objects on first use. Returns true if drawable. */
    fun updateGl(): Boolean {
        if (released) return false
        if (textureId == 0) createGl()
        val st = surfaceTexture ?: return false
        if (frameAvailable.getAndSet(false)) {
            try {
                st.updateTexImage()
                st.getTransformMatrix(matrix)
                val corners = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
                for (i in 0 until 4) {
                    val s = corners[i * 2]
                    val t = corners[i * 2 + 1]
                    uv[i * 2] = matrix[0] * s + matrix[4] * t + matrix[12]
                    uv[i * 2 + 1] = matrix[1] * s + matrix[5] * t + matrix[13]
                }
                hasFrame = true
            } catch (t: Throwable) {
                Log.w(TAG, "$name updateTexImage", t)
            }
        }
        return hasFrame
    }

    /** The GL context was recreated: the old texture is gone, rebuild on the next update. */
    fun onGlContextLost() {
        textureId = 0
        hasFrame = false
        surfaceTexture?.let { runCatching { it.release() } }
        surfaceTexture = null
    }

    private fun createGl() {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, ids[0])
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        textureId = ids[0]
        val st = SurfaceTexture(textureId)
        st.setDefaultBufferSize(widthPx, heightPx)
        st.setOnFrameAvailableListener({ frameAvailable.set(true) }, host.main)
        surfaceTexture = st
        val old = surface
        val s = Surface(st)
        surface = s
        host.main.post {
            attach(s)
            old?.release()
        }
    }

    /** Resizes the panel's display (content reflows). GL thread. */
    fun resize(w: Int, h: Int) {
        if (w == widthPx && h == heightPx) return
        widthPx = w
        heightPx = h
        surfaceTexture?.setDefaultBufferSize(w, h)
        host.main.post { display?.resize(w, h, densityDpi) }
    }

    /** Injects a touch event at panel uv (0..1, v up). GL thread. */
    fun touch(action: Int, u: Float, v: Float) {
        val x = u.coerceIn(0f, 1f) * widthPx
        val y = (1f - v.coerceIn(0f, 1f)) * heightPx
        host.main.post { dispatchTouch(action, x, y) }
    }

    /** Hover (mouse-like) at uv, or exit when [u] is NaN. GL thread. */
    fun hover(u: Float, v: Float) {
        val exit = u.isNaN() || v.isNaN()
        val x = if (exit) 0f else u.coerceIn(0f, 1f) * widthPx
        val y = if (exit) 0f else (1f - v.coerceIn(0f, 1f)) * heightPx
        host.main.post { dispatchHover(exit, x, y) }
    }

    /** Releases the GL objects (GL thread) and the display/presentation (main thread). */
    fun release() {
        released = true
        if (textureId != 0) GLES30.glDeleteTextures(1, intArrayOf(textureId), 0)
        textureId = 0
        surfaceTexture?.release()
        surfaceTexture = null
        host.main.post { releaseMain() }
    }

    // ---- main thread -----------------------------------------------------------------

    private fun attach(s: Surface) {
        if (released) return
        val d = display
        if (d != null) {
            d.surface = s
            return
        }
        val vd = host.createDisplay(name, widthPx, heightPx, densityDpi, s) ?: return
        display = vd
        try {
            val p = Presentation(host.activity, vd.display, android.R.style.Theme_Material_NoActionBar)
            val view = content.createView(p.context, this)
            // No focus highlights: input never comes from a keyboard here.
            (view as? ViewGroup)?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            p.setContentView(view)
            p.window?.setBackgroundDrawable(ColorDrawable(0xFF202124.toInt()))
            p.show()
            presentation = p
            host.register(this)
            Log.i(TAG, "$name: ${widthPx}x$heightPx @${densityDpi}dpi on display ${vd.display.displayId}")
        } catch (t: Throwable) {
            Log.e(TAG, "$name: presentation failed", t)
        }
    }

    internal fun tickContent() {
        try {
            content.onTick()
        } catch (t: Throwable) {
            Log.w(TAG, "$name tick", t)
        }
    }

    internal fun releaseMain() {
        host.unregister(this)
        runCatching { presentation?.dismiss() }
        presentation = null
        runCatching { display?.release() }
        display = null
        surface?.release()
        surface = null
    }

    private fun rootView(): View? = presentation?.window?.decorView

    private fun dispatchTouch(action: Int, x: Float, y: Float) {
        val root = rootView() ?: return
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTime = now
        val ev = MotionEvent.obtain(downTime, now, action, x, y, 0)
        ev.source = InputDevice.SOURCE_TOUCHSCREEN
        try {
            root.dispatchTouchEvent(ev)
        } finally {
            ev.recycle()
        }
    }

    private fun dispatchHover(exit: Boolean, x: Float, y: Float) {
        val root = rootView() ?: return
        if (exit && !hovering) return
        val action = when {
            exit -> MotionEvent.ACTION_HOVER_EXIT
            !hovering -> MotionEvent.ACTION_HOVER_ENTER
            else -> MotionEvent.ACTION_HOVER_MOVE
        }
        hovering = !exit
        val now = SystemClock.uptimeMillis()
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y })
        val ev = MotionEvent.obtain(now, now, action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        try {
            root.dispatchGenericMotionEvent(ev)
        } finally {
            ev.recycle()
        }
    }

    companion object {
        private const val TAG = "note8vr.Panel"
    }
}
