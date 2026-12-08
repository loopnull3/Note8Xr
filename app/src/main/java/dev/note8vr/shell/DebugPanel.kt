package dev.note8vr.shell

import android.content.Context
import android.graphics.Typeface
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import dev.note8vr.panel.PanelContent
import dev.note8vr.panel.PanelSurface

/** Live diagnostics (render/hand/camera rates, tracking state, ...), refreshed twice a second. */
class DebugPanel(private val a: ShellActions) : PanelContent {
    private var body: TextView? = null

    override fun createView(context: Context, surface: PanelSurface): View {
        val scroll = ScrollView(context).apply { setBackgroundColor(Ui.BG) }
        val root = Ui.vertical(context, 20f)
        scroll.addView(root)
        root.addView(Ui.text(context, "Debug", 22f, bold = true))
        body = Ui.text(context, a.debugText(), 14f).apply {
            typeface = Typeface.MONOSPACE
            setLineSpacing(0f, 1.15f)
            setPadding(0, Ui.dp(context, 10f), 0, 0)
        }
        root.addView(body)
        return scroll
    }

    override fun onTick() {
        body?.text = a.debugText()
    }
}
