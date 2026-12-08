package dev.note8vr.shell

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.roundToInt

/** Small builder helpers for the panels' programmatic View layouts (dark, Android XR-like). */
object Ui {
    const val BG = 0xFF202124.toInt()
    const val SURFACE = 0xFF2D2E31.toInt()
    const val SURFACE_HOVER = 0xFF3C4043.toInt()
    const val SURFACE_PRESSED = 0xFF4A6FA5.toInt()
    const val ACCENT = 0xFF8AB4F8.toInt()
    const val TEXT = 0xFFE8EAED.toInt()
    const val TEXT2 = 0xFF9AA0A6.toInt()

    fun dp(ctx: Context, v: Float) = (v * ctx.resources.displayMetrics.density).roundToInt()

    fun rounded(color: Int, radius: Float) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radius
        setColor(color)
    }

    /** Background with hover and pressed states (hover comes from spatial pointers). */
    fun stateBackground(ctx: Context, radiusDp: Float = 16f, normal: Int = SURFACE): StateListDrawable {
        val r = dp(ctx, radiusDp).toFloat()
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), rounded(SURFACE_PRESSED, r))
            addState(intArrayOf(android.R.attr.state_hovered), rounded(SURFACE_HOVER, r))
            addState(intArrayOf(), rounded(normal, r))
        }
    }

    fun text(ctx: Context, s: String, sizeSp: Float = 16f, color: Int = TEXT, bold: Boolean = false) = TextView(ctx).apply {
        text = s
        textSize = sizeSp
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    fun vertical(ctx: Context, paddingDp: Float = 0f) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        val p = dp(ctx, paddingDp)
        setPadding(p, p, p, p)
    }

    fun horizontal(ctx: Context) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }

    fun matchWidth() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    /** Launcher tile: big symbol + label. Returns the tile; its label is the second child. */
    fun tile(ctx: Context, symbol: String, label: String, onClick: () -> Unit): LinearLayout {
        val t = vertical(ctx, 10f).apply {
            gravity = Gravity.CENTER
            background = stateBackground(ctx, 20f)
            isClickable = true
            setOnClickListener { onClick() }
        }
        t.addView(text(ctx, symbol, 30f, ACCENT).apply { gravity = Gravity.CENTER })
        t.addView(text(ctx, label, 15f).apply { gravity = Gravity.CENTER; maxLines = 1 })
        return t
    }

    fun tileLabel(tile: LinearLayout) = tile.getChildAt(1) as TextView
    fun tileSymbol(tile: LinearLayout) = tile.getChildAt(0) as TextView

    fun section(ctx: Context, title: String) = text(ctx, title.uppercase(), 13f, ACCENT, bold = true).apply {
        setPadding(dp(ctx, 4f), dp(ctx, 18f), 0, dp(ctx, 6f))
    }

    /** Label + switch row bound to a boolean setting. */
    fun switchRow(ctx: Context, label: String, hint: String? = null, get: () -> Boolean, set: (Boolean) -> Unit): View {
        val row = horizontal(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = stateBackground(ctx, 14f)
            setPadding(dp(ctx, 14f), dp(ctx, 10f), dp(ctx, 10f), dp(ctx, 10f))
        }
        val texts = vertical(ctx)
        texts.addView(text(ctx, label, 16f))
        if (hint != null) texts.addView(text(ctx, hint, 12f, TEXT2))
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = Switch(ctx).apply {
            isChecked = get()
            thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(ACCENT, TEXT2))
            setOnCheckedChangeListener { _, checked -> set(checked) }
        }
        row.addView(sw)
        row.isClickable = true
        row.setOnClickListener { sw.toggle() }
        return spaced(ctx, row)
    }

    /** Label + value + seek bar row bound to a float setting. [refresh] re-reads the setting into the row. */
    fun sliderRow(
        ctx: Context, label: String, min: Float, max: Float, step: Float,
        format: (Float) -> String, get: () -> Float, set: (Float) -> Unit,
    ): View {
        val box = vertical(ctx).apply {
            background = Ui.rounded(SURFACE, dp(ctx, 14f).toFloat())
            setPadding(dp(ctx, 14f), dp(ctx, 10f), dp(ctx, 14f), dp(ctx, 6f))
        }
        val header = horizontal(ctx)
        header.addView(text(ctx, label, 16f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val value = text(ctx, format(get()), 16f, ACCENT)
        header.addView(value)
        box.addView(header)
        val steps = ((max - min) / step).roundToInt()
        val bar = SeekBar(ctx).apply {
            this.max = steps
            progress = ((get().coerceIn(min, max) - min) / step).roundToInt()
            progressTintList = ColorStateList.valueOf(ACCENT)
            thumbTintList = ColorStateList.valueOf(ACCENT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    val v = min + p * step
                    value.text = format(v)
                    if (fromUser) set(v)
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        box.addView(bar, matchWidth().apply { topMargin = dp(ctx, 4f) })
        box.tag = Runnable {
            bar.progress = ((get().coerceIn(min, max) - min) / step).roundToInt()
            value.text = format(get())
        }
        return spaced(ctx, box)
    }

    /** Re-reads the setting of a [sliderRow]. */
    fun refresh(row: View) = (row.tag as? Runnable)?.run()

    /** Full-width button row. */
    fun button(ctx: Context, label: String, onClick: () -> Unit): View {
        val b = text(ctx, label, 16f).apply {
            gravity = Gravity.CENTER
            background = stateBackground(ctx, 14f)
            setPadding(dp(ctx, 14f), dp(ctx, 12f), dp(ctx, 14f), dp(ctx, 12f))
            isClickable = true
            setOnClickListener { onClick() }
        }
        return spaced(ctx, b)
    }

    private fun spaced(ctx: Context, v: View): View {
        v.layoutParams = matchWidth().apply { bottomMargin = dp(ctx, 6f) }
        return v
    }
}
