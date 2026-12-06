package dev.note8vr

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.PopupMenu
import dev.note8vr.render.NativeBridge
import dev.note8vr.render.VrRenderer

/**
 * Single full-screen landscape activity hosting the stereo GL view, plus a
 * Cardboard-style overlay (center divider + settings gear).
 */
class VrActivity : Activity() {
    private lateinit var settings: AppSettings
    private lateinit var runtime: XrRuntime
    private lateinit var glView: GLSurfaceView
    private var nativeApp = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (Build.VERSION.SDK_INT >= 24 && pm.isSustainedPerformanceModeSupported) {
            window.setSustainedPerformanceMode(true)
        }

        settings = AppSettings(this)
        preferSixtyHz()
        nativeApp = NativeBridge.nativeCreate(this)
        runtime = XrRuntime(this, nativeApp, settings)
        runtime.onExit = { finish() }
        runtime.onRestart = { recreateProcess() }

        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 0, 0)
            preserveEGLContextOnPause = true
            setRenderer(VrRenderer(runtime))
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setOnTouchListener { _, ev -> onScreenTouch(ev) }
        }

        val root = FrameLayout(this)
        root.addView(glView, FrameLayout.LayoutParams(-1, -1))
        root.addView(View(this).apply { setBackgroundColor(Color.argb(140, 255, 255, 255)) },
            FrameLayout.LayoutParams(dp(2), -1, Gravity.CENTER_HORIZONTAL))
        val gear = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_menu_preferences)
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { showMenu(it) }
            contentDescription = "Settings"
        }
        root.addView(gear, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM))
        setContentView(root)

        if (!settings.viewerPrompted) {
            // First run: scan the VR box QR code. If skipped, Cardboard v1 parameters are used.
            settings.viewerPrompted = true
            skipPermissionRequestOnce = true
            NativeBridge.nativeSwitchViewer(nativeApp)
        }
    }

    private var skipPermissionRequestOnce = false
    private var permissionRequested = false

    /** Asks for the camera once per launch (ARCore, passthrough and hands need it). */
    private fun ensureCameraPermission() {
        if (skipPermissionRequestOnce) {
            skipPermissionRequestOnce = false
            return
        }
        if (!permissionRequested && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permissionRequested = true
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
        }
    }

    private fun onScreenTouch(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> runtime.screenPressed = true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> runtime.screenPressed = false
        }
        return true
    }

    private fun showMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, "Scan viewer QR code")
        menu.menu.add(0, 2, 1, "Recenter")
        menu.menu.add(0, 3, 2, "Passthrough on/off")
        menu.menu.add(0, 5, 4, if (settings.handTracking) "Hand tracking off" else "Hand tracking on")
        menu.menu.add(0, 6, 5, if (settings.handOverlay2d) "Hide 2D hand landmarks" else "Show 2D hand landmarks")
        menu.menu.add(0, 10, 5, if (settings.handRays) "Hand rays off" else "Hand rays on")
        menu.menu.add(0, 7, 5, "Reset scene (cubes, pad)")
        menu.menu.add(0, 8, 5, "Launcher (palm-up)")
        menu.menu.add(0, 4, 6, if (settings.useArCore) "Disable ARCore (3DoF, restart)" else "Enable ARCore (6DoF, restart)")
        menu.menu.add(0, 9, 9, "Exit")
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> NativeBridge.nativeSwitchViewer(nativeApp)
                2 -> runtime.recenter()
                3 -> runtime.togglePassthrough()
                5 -> settings.handTracking = !settings.handTracking
                6 -> settings.handOverlay2d = !settings.handOverlay2d
                10 -> settings.handRays = !settings.handRays
                7 -> runtime.resetScene()
                8 -> runtime.toggleLauncher()
                4 -> {
                    settings.useArCore = !settings.useArCore
                    recreateProcess()
                }
                9 -> finish()
            }
            true
        }
        menu.show()
    }

    override fun onResume() {
        super.onResume()
        hideSystemUi()
        NativeBridge.nativeOnResume(nativeApp)
        glView.onResume()
        ensureCameraPermission()
        // Re-entered after the permission dialog / ARCore install too.
        runtime.tracking.resume(this)
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) runtime.hands.start()
        runtime.panelHost.start()
        runtime.root.startSession()
        runtime.thermal.start()
    }

    override fun onPause() {
        runtime.panelHost.stop()
        runtime.thermal.stop()
        runtime.root.endSession()
        glView.onPause()
        runtime.hands.stop()
        runtime.tracking.pause()
        NativeBridge.nativeOnPause(nativeApp)
        super.onPause()
    }

    /** Restarts the app so backend changes (ARCore on/off) take effect. */
    private fun recreateProcess() {
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        finish()
        Runtime.getRuntime().exit(0)
    }

    override fun onDestroy() {
        runtime.panelHost.releaseAll()
        runtime.tracking.destroy()
        super.onDestroy()
        if (nativeApp != 0L) {
            NativeBridge.nativeDestroy(nativeApp)
            nativeApp = 0L
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUi()
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUi() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** Asks for the display mode closest to 60 Hz at the current resolution (no root needed). */
    @Suppress("DEPRECATION")
    private fun preferSixtyHz() {
        val display = windowManager.defaultDisplay ?: return
        val current = display.mode
        val best = display.supportedModes.minByOrNull {
            kotlin.math.abs(it.refreshRate - 60f) +
                if (it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight) 0f else 1000f
        } ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }

    companion object {
        private const val REQUEST_CAMERA = 1
    }
}
