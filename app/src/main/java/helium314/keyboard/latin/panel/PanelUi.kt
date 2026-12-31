// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.panel

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.Switch
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import helium314.keyboard.latin.R
import kotlin.math.roundToInt

/** A flat button with rounded corners. An icon stays next to the centered label, or in the center without label. */
@SuppressLint("AppCompatCustomView")
open class PanelButton(context: Context) : Button(context) {
    private var icon: Drawable? = null
    private var gap = 0
    private var side = 0

    init {
        isAllCaps = false
        stateListAnimator = null // no shadow
        letterSpacing = 0f
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        gravity = Gravity.CENTER
        includeFontPadding = false
        setPadding(0, 0, 0, 0)
    }

    /** [side] is the padding left and right of icon and label together */
    fun setContent(label: CharSequence, icon: Drawable?, gap: Int, side: Int) {
        this.icon = icon
        this.gap = if (label.isEmpty()) 0 else gap
        this.side = side
        text = label
        val iconSpace = if (icon == null || label.isEmpty()) 0 else icon.bounds.width() + gap
        setPaddingRelative(side + iconSpace, paddingTop, side, paddingBottom)
        invalidate()
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.38f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val icon = icon ?: return
        val x = if (text.isEmpty()) (width - icon.bounds.width()) / 2f
        else {
            val lines = layout ?: return
            val textWidth = (0 until lines.lineCount).maxOf { lines.getLineWidth(it) }
            val free = (width - compoundPaddingLeft - compoundPaddingRight - textWidth) / 2
            if (layoutDirection == LAYOUT_DIRECTION_RTL) width - compoundPaddingRight - free + gap
            else compoundPaddingLeft + free - gap - icon.bounds.width()
        }
        canvas.save()
        canvas.translate(scrollX + x, scrollY + (height - icon.bounds.height()) / 2f)
        icon.draw(canvas)
        canvas.restore()
    }
}

/** How a button looks */
enum class Kind { PRIMARY, TONAL, HIGH, PLAIN }

/** Makes the views of the panels, in the colors of the keyboard theme */
class PanelUi(val context: Context, val colors: PanelColors) {
    private val density = context.resources.displayMetrics.density

    fun dp(value: Int) = (value * density).roundToInt()

    /** as on a phone held sideways: there is no room for what only looks nice */
    val shortScreen get() = context.resources.configuration.screenHeightDp < 460

    fun shape(color: Int, radius: Int, stroke: Int? = null, strokeWidth: Int = 2) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(strokeWidth), stroke)
    }

    /** [content] with a ripple of the same shape */
    fun ripple(content: Drawable?, radius: Int): Drawable = RippleDrawable(
        ColorStateList.valueOf(ColorUtils.setAlphaComponent(colors.text, 0x40)), content, shape(Color.WHITE, radius))

    fun pressable(color: Int, radius: Int, stroke: Int? = null) = ripple(shape(color, radius, stroke), radius)

    fun icon(resource: Int, color: Int, size: Int = 20): Drawable =
        ContextCompat.getDrawable(context, resource)!!.mutate().apply {
            setTint(color)
            setBounds(0, 0, dp(size), dp(size))
        }

    fun text(value: CharSequence, size: Float, color: Int = colors.text, bold: Boolean = false) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun background(kind: Kind) = when (kind) {
        Kind.PRIMARY -> colors.accent
        Kind.TONAL -> colors.surface
        Kind.HIGH -> colors.high
        Kind.PLAIN -> Color.TRANSPARENT
    }

    private fun foreground(kind: Kind) = if (kind == Kind.PRIMARY) colors.onAccent else colors.text

    /** a button with a label, [height] also gives the roundness */
    fun button(label: CharSequence, icon: Int = 0, kind: Kind = Kind.TONAL, height: Int = 48, size: Float = 14f) =
        PanelButton(context).apply {
            textSize = size
            setTextColor(foreground(kind))
            typeface = if (kind == Kind.PRIMARY) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = pressable(background(kind), height / 2)
            minimumHeight = dp(height)
            minHeight = dp(height)
            relabel(this, label, icon, kind)
        }

    /** gives a [button] of this kit another label and icon */
    fun relabel(button: PanelButton, label: CharSequence, icon: Int, kind: Kind = Kind.TONAL) =
        button.setContent(label, if (icon == 0) null else icon(icon, foreground(kind), 18), dp(8), dp(14))

    /** a round button which only shows an icon, [description] is read to users who can't see it */
    fun iconButton(icon: Int, description: CharSequence, kind: Kind = Kind.PLAIN, size: Int = 44) =
        PanelButton(context).apply {
            background = pressable(background(kind), size / 2)
            setContent("", icon(icon, foreground(kind), 22), 0, 0)
            contentDescription = description
            layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        }

    /** a square button with an icon above its name and a few words about it */
    fun tile(label: CharSequence, hint: CharSequence, icon: Int, primary: Boolean) = PanelButton(context).apply {
        textSize = 14f
        maxLines = 3
        setPadding(dp(4), dp(12), dp(4), dp(10))
        compoundDrawablePadding = dp(4)
        restyleTile(this, label, hint, icon, primary)
    }

    /** makes a [tile] stand out, or not */
    fun restyleTile(tile: PanelButton, label: CharSequence, hint: CharSequence, icon: Int, primary: Boolean) {
        if (tile.tag == primary) return
        tile.tag = primary
        val words = SpannableString("$label\n$hint")
        words.setSpan(StyleSpan(Typeface.BOLD), 0, label.length, 0)
        words.setSpan(AbsoluteSizeSpan(12, true), label.length + 1, words.length, 0)
        words.setSpan(ForegroundColorSpan(if (primary) colors.onAccent else colors.muted), label.length + 1, words.length, 0)
        tile.text = words
        tile.setTextColor(if (primary) colors.onAccent else colors.text)
        tile.background = pressable(if (primary) colors.accent else colors.surface, 20)
        tile.setCompoundDrawables(null, this.icon(icon, if (primary) colors.onAccent else colors.accent, 24), null, null)
        tile.isSelected = primary
    }

    /** one of the choices of a segmented control, to put into a RadioGroup */
    fun segment(label: CharSequence) = RadioButton(context).apply {
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        buttonDrawable = null
        includeFontPadding = false
        minimumWidth = 0
        minWidth = 0
        setPadding(dp(8), 0, dp(8), 0)
        setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(colors.onAccent, colors.text)))
        background = ripple(StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), shape(colors.accent, 22))
            addState(intArrayOf(), shape(Color.TRANSPARENT, 22))
        }, 22)
        minimumHeight = dp(44)
        minHeight = dp(44)
    }

    @Suppress("DEPRECATION") // SwitchCompat would need an AppCompat theme
    @SuppressLint("UseSwitchCompatOrMaterialCode")
    fun switch(label: CharSequence) = Switch(context).apply {
        text = label
        textSize = 14f
        setTextColor(colors.text)
        showText = false
        switchPadding = dp(10)
        minimumHeight = dp(44)
        minHeight = dp(44)
        fun dot(color: Int) = InsetDrawable(GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setSize(dp(22), dp(22))
        }, dp(4))
        fun states(on: Drawable, off: Drawable) = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), on)
            addState(intArrayOf(), off)
        }
        thumbDrawable = states(dot(colors.onAccent), dot(colors.text))
        trackDrawable = states(shape(colors.accent, 15).apply { setSize(dp(52), dp(30)) },
            shape(colors.high, 15).apply { setSize(dp(52), dp(30)) })
        setSwitchMinWidth(dp(52))
    }

    fun row(gap: Int = 0) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        if (gap > 0) spaced(this, gap)
    }

    fun column(gap: Int = 0) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        if (gap > 0) spaced(this, gap)
    }

    /** puts [gap] between the children of [layout], only those which are shown */
    fun spaced(layout: LinearLayout, gap: Int) {
        layout.showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        layout.dividerDrawable = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            setSize(dp(gap), dp(gap))
        }
    }

    /** puts the [views] side by side, sharing the width according to [weights] */
    fun shareRow(vararg views: View, gap: Int = 8, height: Int = WRAP_CONTENT, weights: FloatArray? = null) = row(gap).apply {
        views.forEachIndexed { index, view ->
            addView(view, LinearLayout.LayoutParams(0, if (height == WRAP_CONTENT) height else dp(height),
                weights?.get(index) ?: 1f))
        }
    }

    /** title of a window, [leading] is shown before it and [trailing] after it */
    fun header(title: CharSequence, leading: View? = null, vararg trailing: View) = row(10).apply {
        minimumHeight = dp(44)
        if (leading != null) addView(leading)
        addView(text(title, 20f, bold = true).also { markHeading(it) },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        trailing.forEach { addView(it) }
    }

    fun markHeading(view: View) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) view.isAccessibilityHeading = true
    }

    /** an icon of the size of a button, without being one */
    fun badge(icon: Int, color: Int = colors.accent) = View(context).apply {
        background = this@PanelUi.icon(icon, color, 24)
        layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** the line telling that nothing leaves the phone */
    fun privacy(label: Int) = PanelButton(context).apply {
        textSize = 12f
        setTextColor(colors.muted)
        setContent(context.getString(label), icon(R.drawable.ic_panel_lock, colors.muted, 14), dp(6), 0)
        background = null
        isClickable = false
        isFocusable = false
        setPadding(paddingLeft, dp(4), paddingRight, dp(4))
    }

    fun matchWidth() = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
}
