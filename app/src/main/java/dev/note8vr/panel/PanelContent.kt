package dev.note8vr.panel

import android.content.Context
import android.view.View

/** The Android View content of a panel. All methods run on the main thread. */
interface PanelContent {
    /** Builds the panel's view hierarchy (context = the panel's Presentation context). */
    fun createView(context: Context, surface: PanelSurface): View

    /** Called about twice a second while the panel is visible (refresh live values). */
    fun onTick() {}
}
