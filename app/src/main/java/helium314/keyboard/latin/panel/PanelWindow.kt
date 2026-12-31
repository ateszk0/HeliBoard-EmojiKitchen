// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.panel

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * The content of a window of a panel: [panel] at the bottom of the screen, over the dimmed app below, needs
 * a translucent activity theme. A tap outside of the panel calls [onOutside].
 *
 * With [fill] the panel is as high as possible, else as high as its content.
 */
class PanelSheet(activity: ComponentActivity, ui: PanelUi, fill: Boolean = false, onOutside: () -> Unit) {
    val root: FrameLayout = object : FrameLayout(activity) {
        override fun onConfigurationChanged(newConfig: Configuration?) {
            super.onConfigurationChanged(newConfig)
            // the screen may have become low, or not anymore, without any change of the insets
            ViewCompat.requestApplyInsets(this)
        }
    }
    val panel: LinearLayout = ui.column()

    init {
        val colors = ui.colors
        // the dimmed app below is behind the status bar, the panel behind the navigation bar
        activity.enableEdgeToEdge(
            SystemBarStyle.dark(Color.TRANSPARENT),
            if (colors.dark) SystemBarStyle.dark(Color.TRANSPARENT)
            else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        root.setBackgroundColor(0x99000000.toInt())
        root.setOnClickListener { onOutside() }
        root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val radius = ui.dp(28).toFloat()
        panel.background = GradientDrawable().apply {
            setColor(colors.sheet)
            cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
        }
        panel.isClickable = true // taps between the views don't reach the outside
        val handle = View(activity).apply { background = ui.shape(colors.high, 2) }
        panel.addView(handle, LinearLayout.LayoutParams(ui.dp(36), ui.dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = ui.dp(8)
            bottomMargin = ui.dp(8)
        })
        root.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, if (fill) MATCH_PARENT else WRAP_CONTENT, Gravity.BOTTOM))
        // margins of the panel, not padding of the root: other views on the root may fill the screen
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            // the handle and the gap above the panel are left out where the screen is low
            val short = ui.shortScreen
            handle.visibility = if (short) View.GONE else View.VISIBLE
            (panel.layoutParams as FrameLayout.LayoutParams)
                .setMargins(bars.left, bars.top + ui.dp(if (short) 4 else 24), bars.right, keyboard)
            panel.setPadding(ui.dp(16), ui.dp(if (short) 4 else 0), ui.dp(16),
                ui.dp(if (short) 8 else 12) + if (keyboard > 0) 0 else bars.bottom)
            panel.requestLayout()
            insets
        }
        panel.setPadding(ui.dp(16), 0, ui.dp(16), ui.dp(12))
    }

    /** adds a view as wide as the panel, [below] the previous one by that many dp */
    fun add(view: View, below: Int = 12, height: Int = WRAP_CONTENT, weight: Float = 0f) {
        val density = view.resources.displayMetrics.density
        panel.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, height, weight).apply {
            topMargin = if (panel.childCount > 1) (below * density).toInt() else 0
        })
    }
}
