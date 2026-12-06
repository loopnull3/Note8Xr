package dev.note8vr.shell

import android.util.Log
import dev.note8vr.content.DemoCubes
import dev.note8vr.content.TouchPad
import dev.note8vr.math.Pose
import dev.note8vr.math.Quat
import dev.note8vr.math.Vec3
import dev.note8vr.panel.PanelContent
import dev.note8vr.panel.PanelHost
import dev.note8vr.panel.PanelSurface
import dev.note8vr.xr.Entity
import dev.note8vr.xr.PanelEntity
import dev.note8vr.xr.XrScene

/**
 * The system UI in Android XR terms (GL thread):
 *  - Home Space: panels (settings, debug, ...) over passthrough
 *  - Full Space: virtual environment (sky + floor grid) and the grab-and-throw cubes
 *  - the launcher is a system panel available in both, opened with palm up
 *
 * Entities live under three roots: [systemSpace] (always on), [homeSpace],
 * [fullSpace] (enabled by the current [mode]).
 */
class Shell(
    private val scene: XrScene,
    private val host: PanelHost,
    private val actions: ShellActions,
    private var eyeHeight: Float,
) {
    enum class Mode { HOME, FULL }

    @Volatile var mode = Mode.HOME
        private set
    /** Passthrough preference per space (Home default on, Full default off). */
    @Volatile var homePassthrough = true
        private set
    @Volatile var fullPassthrough = false
        private set

    val systemSpace = Entity("systemSpace")
    val homeSpace = Entity("homeSpace")
    val fullSpace = Entity("fullSpace")

    val cubes = DemoCubes(eyeHeight)
    val touchPad = TouchPad()

    private val panels = LinkedHashMap<String, PanelEntity>()
    private var placedOnce = false

    init {
        scene.root.addChild(homeSpace)
        scene.root.addChild(fullSpace)
        scene.root.addChild(systemSpace)
        fullSpace.addChild(cubes)
        homeSpace.addChild(touchPad)
        touchPad.isEnabled = false
        fullSpace.isEnabled = false
        applyEnvironment()
    }

    val isInputPadVisible: Boolean get() = touchPad.isEnabled

    /** First frame: open the launcher in front of the user. */
    fun onFirstFrame(head: Pose) {
        if (placedOnce) return
        placedOnce = true
        showLauncher(head)
    }

    // ---- panels -------------------------------------------------------------------------

    private fun panel(id: String, parent: Entity, w: Int, h: Int, content: () -> PanelContent): PanelEntity {
        panels[id]?.let { return it }
        val surface = PanelSurface(id, w, h, DENSITY_DPI, host, content())
        val p = PanelEntity(id, surface)
        p.setVisible(false)
        parent.addChild(p)
        panels[id] = p
        return p
    }

    private val launcher get() = panel(LAUNCHER, systemSpace, 760, 540) { LauncherPanel(actions) }.also {
        it.onCloseRequested = { p -> p.setVisible(false) }
        it.isResizable = false
    }

    private fun settingsPanel() = panel(SETTINGS, homeSpace, 640, 760) { SettingsPanel(actions) }.also {
        it.onCloseRequested = { p -> p.setVisible(false) }
    }

    private fun debugPanel() = panel(DEBUG, homeSpace, 600, 520) { DebugPanel(actions) }.also {
        it.onCloseRequested = { p -> p.setVisible(false) }
    }

    fun toggleLauncher(head: Pose) {
        val l = launcher
        if (l.isEnabled) l.setVisible(false) else showLauncher(head)
    }

    fun showLauncher(head: Pose) {
        val l = launcher
        place(l, head, yaw = head.rotation.yaw(), angleDeg = 0f, distance = 1.1f, dy = -0.08f)
        l.setVisible(true)
    }

    fun hideLauncher() {
        panels[LAUNCHER]?.setVisible(false)
    }

    fun openSettings(head: Pose) = openBeside(settingsPanel(), head, LEFT_DEG)

    fun openDebug(head: Pose) = openBeside(debugPanel(), head, -LEFT_DEG)

    /** Opens a Home Space panel next to the launcher (or in front of the user), switching to Home Space. */
    private fun openBeside(p: PanelEntity, head: Pose, angleDeg: Float) {
        if (mode != Mode.HOME) requestHomeSpaceMode(head)
        if (p.isEnabled) {
            p.setVisible(false)
            return
        }
        val l = panels[LAUNCHER]
        val yaw = if (l != null && l.isEnabled) yawTowards(head.position, l.worldPose.position) else head.rotation.yaw()
        place(p, head, yaw, angleDeg, distance = 1.15f, dy = -0.04f)
        p.setVisible(true)
    }

    private fun yawTowards(from: Vec3, to: Vec3): Float {
        val d = to - from
        return Quat.lookRotation(Vec3(d.x, 0f, d.z)).yaw()
    }

    /** Puts [p] on a circle around the head at [angleDeg] from [yaw] (positive = left), facing the head. */
    private fun place(p: PanelEntity, head: Pose, yaw: Float, angleDeg: Float, distance: Float, dy: Float) {
        val a = yaw + Math.toRadians(angleDeg.toDouble()).toFloat()
        val pos = head.position + Quat.fromYaw(a).rotate(Vec3(0f, dy, -distance))
        p.placeFacing(pos, head.position)
    }

    // ---- spaces -------------------------------------------------------------------------

    /** Full Space: hides Home Space panels, shows the virtual environment and the cubes. */
    fun requestFullSpaceMode(head: Pose) {
        if (mode == Mode.FULL) return
        mode = Mode.FULL
        homeSpace.isEnabled = false
        fullSpace.isEnabled = true
        hideLauncher()
        // Cubes in front of where the user looks now.
        cubes.localPose = Pose(Vec3(head.position.x, 0f, head.position.z), head.rotation.yawOnly())
        cubes.reset(eyeHeight)
        applyEnvironment()
        Log.i(TAG, "Full Space")
    }

    fun requestHomeSpaceMode(head: Pose) {
        if (mode == Mode.HOME) return
        mode = Mode.HOME
        fullSpace.isEnabled = false
        homeSpace.isEnabled = true
        applyEnvironment()
        Log.i(TAG, "Home Space")
    }

    fun toggleSpace(head: Pose) = if (mode == Mode.HOME) requestFullSpaceMode(head) else requestHomeSpaceMode(head)

    fun togglePassthrough() {
        if (mode == Mode.HOME) homePassthrough = !homePassthrough else fullPassthrough = !fullPassthrough
        applyEnvironment()
    }

    val isPassthroughOn: Boolean get() = if (mode == Mode.HOME) homePassthrough else fullPassthrough

    private fun applyEnvironment() {
        scene.environment.preferredPassthroughOpacity = if (isPassthroughOn) 1f else 0f
        // Panels hidden by their space stop ticking (their own update no longer runs).
        for (p in panels.values) p.surface.isVisible = p.isActive
    }

    fun toggleInputPad(head: Pose) {
        if (touchPad.isEnabled) {
            touchPad.isEnabled = false
            return
        }
        if (mode != Mode.HOME) requestHomeSpaceMode(head)
        touchPad.placeInFront(head, eyeHeight)
        touchPad.isEnabled = true
    }

    fun resetScene(head: Pose, eyeHeight: Float) {
        this.eyeHeight = eyeHeight
        cubes.reset(eyeHeight)
        if (touchPad.isEnabled) touchPad.placeInFront(head, eyeHeight)
        showLauncher(head)
    }

    /** The GL context was recreated: panel textures must be rebuilt. */
    fun onGlContextLost() {
        for (p in panels.values) p.surface.onGlContextLost()
    }

    companion object {
        private const val TAG = "note8vr.Shell"
        const val LAUNCHER = "launcher"
        const val SETTINGS = "settings"
        const val DEBUG = "debug"
        private const val DENSITY_DPI = 200
        private const val LEFT_DEG = 40f
    }
}
