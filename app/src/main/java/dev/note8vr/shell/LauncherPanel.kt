package dev.note8vr.shell

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import dev.note8vr.panel.PanelContent
import dev.note8vr.panel.PanelSurface

/** System launcher (opened with the palm-up gesture): apps/tools as tiles, space switch, quick toggles. */
class LauncherPanel(private val a: ShellActions) : PanelContent {
    private var status: TextView? = null
    private var spaceTile: LinearLayout? = null
    private var passthroughTile: LinearLayout? = null
    private var padTile: LinearLayout? = null

    override fun createView(context: Context, surface: PanelSurface): View {
        val root = Ui.vertical(context, 22f).apply { setBackgroundColor(Ui.BG) }
        val header = Ui.horizontal(context)
        header.addView(Ui.text(context, "note8vr", 24f, bold = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        status = Ui.text(context, a.statusLine(), 14f, Ui.TEXT2).also { header.addView(it) }
        root.addView(header)

        val rows = listOf(
            listOf(
                Ui.tile(context, "⚙", "Settings") { a.openSettings() },
                Ui.tile(context, "▤", "Debug") { a.openDebug() },
                Ui.tile(context, "⛶", "Full Space") { a.toggleFullSpace() }.also { spaceTile = it },
            ),
            listOf(
                Ui.tile(context, "◐", "Passthrough") { a.togglePassthrough() }.also { passthroughTile = it },
                Ui.tile(context, "⊕", "Recenter") { a.recenter() },
                Ui.tile(context, "↺", "Reset scene") { a.resetScene() },
            ),
            listOf(
                Ui.tile(context, "✎", "Input test") { a.toggleInputPad() }.also { padTile = it },
                Ui.tile(context, "⌗", "Viewer QR") { a.scanViewer() },
                Ui.tile(context, "✕", "Exit") { a.exit() },
            ),
        )
        for (row in rows) {
            val line = Ui.horizontal(context)
            for (t in row) {
                line.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    val m = Ui.dp(context, 6f)
                    setMargins(m, m, m, m)
                })
            }
            root.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        root.addView(Ui.text(context, "Palm up to open/close · pinch or tap to select", 13f, Ui.TEXT2).apply {
            setPadding(Ui.dp(context, 6f), Ui.dp(context, 8f), 0, 0)
        })
        onTick()
        return root
    }

    override fun onTick() {
        status?.text = a.statusLine()
        spaceTile?.let {
            Ui.tileLabel(it).text = if (a.isFullSpace) "Home Space" else "Full Space"
            Ui.tileSymbol(it).text = if (a.isFullSpace) "⌂" else "⛶"
        }
        passthroughTile?.let { Ui.tileLabel(it).text = if (a.isPassthroughOn) "Passthrough on" else "Passthrough off" }
        padTile?.let { Ui.tileLabel(it).text = if (a.isInputPadVisible) "Hide input test" else "Input test" }
    }
}
