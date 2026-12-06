package dev.note8vr.panel

import android.app.Activity
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Main-thread side of the panels: owns the Activity used as the outer
 * context of every panel's Presentation, creates the private virtual
 * displays, and ticks visible panels.
 */
class PanelHost(val activity: Activity) {
    val main = Handler(Looper.getMainLooper())
    private val displayManager = activity.getSystemService(DisplayManager::class.java)
    private val surfaces = CopyOnWriteArrayList<PanelSurface>()
    private var ticking = false

    private val tick = object : Runnable {
        override fun run() {
            for (s in surfaces) if (s.isVisible) s.tickContent()
            if (ticking) main.postDelayed(this, TICK_MS)
        }
    }

    fun start() {
        if (ticking) return
        ticking = true
        main.post(tick)
    }

    fun stop() {
        ticking = false
        main.removeCallbacks(tick)
    }

    internal fun register(s: PanelSurface) { surfaces.addIfAbsent(s) }
    internal fun unregister(s: PanelSurface) { surfaces.remove(s) }

    /** Private display that only shows this app's own content (no permission needed). */
    internal fun createDisplay(name: String, w: Int, h: Int, dpi: Int, surface: Surface): VirtualDisplay? = try {
        displayManager.createVirtualDisplay(
            "note8vr-$name", w, h, dpi, surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
        )
    } catch (t: Throwable) {
        Log.e(TAG, "createVirtualDisplay($name) failed", t)
        null
    }

    /** Dismisses every panel (Activity destroy). */
    fun releaseAll() {
        stop()
        for (s in surfaces) s.releaseMain()
        surfaces.clear()
    }

    companion object {
        private const val TAG = "note8vr.Panel"
        private const val TICK_MS = 500L
    }
}
