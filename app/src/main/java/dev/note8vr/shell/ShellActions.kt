package dev.note8vr.shell

import dev.note8vr.AppSettings

/**
 * What the system panels can ask of the runtime. Called on the main thread;
 * implementations hand scene changes over to the GL thread.
 */
interface ShellActions {
    val settings: AppSettings

    val isFullSpace: Boolean
    val isPassthroughOn: Boolean
    val isInputPadVisible: Boolean

    fun openSettings()
    fun openDebug()
    fun toggleFullSpace()
    fun togglePassthrough()
    fun toggleInputPad()
    fun recenter()
    fun resetScene()
    fun scanViewer()
    fun closeLauncher()
    fun restartApp()
    fun exit()

    /** One-line status for the launcher header. */
    fun statusLine(): String

    /** Root availability and what is applied (settings panel). */
    fun rootStatus(): String

    /** Multi-line live diagnostics for the debug panel. */
    fun debugText(): String

    /** What this phone's cameras allow (ultra-wide, two cameras at once, depth sensor), for the settings panel. */
    fun deviceCheck(): String
}
