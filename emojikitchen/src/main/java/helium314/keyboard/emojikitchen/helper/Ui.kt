// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.app.Activity
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * The look of the screens, the same as of the windows of the keyboard: its theme colors if it opened the
 * screen, else those of the system.
 */
class Ui(private val activity: Activity) {
    class Colors(val background: Int, val surface: Int, val high: Int, val text: Int, val accent: Int, val onAccent: Int)

    val colors = fromKeyboard() ?: fromSystem()
    private val muted = blend(colors.background, colors.text, 0.72f)

    fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()

    private fun fromKeyboard(): Colors? {
        val stored = activity.intent.getIntArrayExtra("panel_colors") ?: return null
        if (stored.size != 6) return null
        return Colors(stored[0], stored[1], stored[2], stored[3], stored[4], stored[5])
    }

    private fun fromSystem(): Colors {
        val night = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            fun color(id: Int) = activity.getColor(id)
            return if (night) Colors(color(android.R.color.system_neutral1_900), color(android.R.color.system_neutral1_800),
                    color(android.R.color.system_neutral2_700), color(android.R.color.system_neutral1_50),
                    color(android.R.color.system_accent1_100), color(android.R.color.system_accent1_900))
                else Colors(color(android.R.color.system_neutral1_50), color(android.R.color.system_neutral2_100),
                    color(android.R.color.system_neutral2_200), color(android.R.color.system_neutral1_900),
                    color(android.R.color.system_accent1_600), Color.WHITE)
        }
        return if (night) Colors(0xff1d1c15.toInt(), 0xff323029.toInt(), 0xff545045.toInt(), 0xfff3eedd.toInt(),
                0xffefe4a4.toInt(), 0xff1d1c15.toInt())
            else Colors(0xfffdf9ec.toInt(), 0xffefead8.toInt(), 0xffe2dcc4.toInt(), 0xff1d1c15.toInt(),
                0xff6a5f10.toInt(), Color.WHITE)
    }

    /** puts [content] on the screen, with system bars in the same colors */
    @Suppress("DEPRECATION") // the newer ways don't work on the older versions
    fun show(content: View) {
        val window = activity.window
        window.decorView.setBackgroundColor(colors.background)
        window.statusBarColor = colors.background
        window.navigationBarColor = colors.background
        val light = Color.red(colors.background) + Color.green(colors.background) + Color.blue(colors.background) > 384
        var flags = 0
        if (light && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        if (light && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.decorView.systemUiVisibility = flags
        content.fitsSystemWindows = true
        activity.setContentView(content)
    }

    private fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun pressable(color: Int, radius: Int) = RippleDrawable(
        ColorStateList.valueOf(colors.text and 0xffffff or 0x40000000), shape(color, radius), shape(Color.WHITE, radius))

    fun column(gap: Int) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        dividerDrawable = shape(Color.TRANSPARENT, 0).apply { setSize(dp(gap), dp(gap)) }
    }

    /** a group of things which belong together */
    fun card() = column(10).apply {
        background = shape(colors.surface, 20)
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }

    fun text(value: CharSequence, size: Float = 14f, secondary: Boolean = false) = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(if (secondary) muted else colors.text)
        setLineSpacing(0f, 1.15f)
    }

    fun title(value: CharSequence, size: Float = 17f) = text(value, size).apply {
        typeface = Typeface.DEFAULT_BOLD
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
    }

    fun button(label: CharSequence, primary: Boolean = false, onClick: (Button) -> Unit) = object : Button(activity) {
        override fun setEnabled(enabled: Boolean) {
            super.setEnabled(enabled)
            alpha = if (enabled) 1f else 0.38f
        }
    }.apply {
        text = label
        isAllCaps = false
        stateListAnimator = null
        letterSpacing = 0f
        textSize = 15f
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(if (primary) colors.onAccent else colors.text)
        background = pressable(if (primary) colors.accent else colors.high, 26)
        minHeight = dp(52)
        minimumHeight = dp(52)
        setPadding(dp(18), dp(8), dp(18), dp(8))
        setOnClickListener { onClick(this) }
    }

    /** gives [view] the look of a text field */
    fun field(view: TextView) {
        view.background = shape(colors.background, 26)
        view.setTextColor(colors.text)
        view.setHintTextColor(muted)
        view.textSize = 15f
        view.setPadding(dp(18), dp(14), dp(18), dp(14))
    }

    fun progress() = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progressTintList = ColorStateList.valueOf(colors.accent)
        progressBackgroundTintList = ColorStateList.valueOf(colors.high)
    }

    fun matchWidth() = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)

    private fun blend(a: Int, b: Int, ratio: Float): Int {
        fun mix(x: Int, y: Int) = (x + (y - x) * ratio).toInt()
        return Color.rgb(mix(Color.red(a), Color.red(b)), mix(Color.green(a), Color.green(b)), mix(Color.blue(a), Color.blue(b)))
    }
}
