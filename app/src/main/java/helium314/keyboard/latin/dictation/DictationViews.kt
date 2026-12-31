// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import androidx.core.graphics.ColorUtils
import helium314.keyboard.latin.R
import helium314.keyboard.latin.panel.PanelUi

/** The microphone, in rings which grow with the loudness */
internal class MicView(private val ui: PanelUi) : View(ui.context) {
    /** 0 to 1 */
    var level = 0f
        set(value) {
            field = value
            invalidate()
        }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val icon = ui.icon(R.drawable.ic_panel_mic, ui.colors.onAccent, 36)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // the bars below show the loudness too, where the screen is too low for both
        val size = if (ui.shortScreen) 0 else ui.dp(152)
        setMeasuredDimension(resolveSize(ui.dp(152), widthMeasureSpec), size)
    }

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val radius = ui.dp(46).toFloat()
        paint.color = ColorUtils.setAlphaComponent(ui.colors.accent, 0x18)
        canvas.drawCircle(x, y, radius + ui.dp(18) + ui.dp(12) * level, paint)
        paint.color = ColorUtils.setAlphaComponent(ui.colors.accent, 0x34)
        canvas.drawCircle(x, y, radius + ui.dp(8) + ui.dp(8) * level, paint)
        paint.color = ui.colors.accent
        canvas.drawCircle(x, y, radius, paint)
        canvas.save()
        canvas.translate(x - icon.bounds.width() / 2f, y - icon.bounds.height() / 2f)
        icon.draw(canvas)
        canvas.restore()
    }
}

/** The loudness of the last moments as bars, the newest on the right */
internal class WaveView(private val ui: PanelUi) : View(ui.context) {
    private val levels = FloatArray(31)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ui.colors.accent
        strokeCap = Paint.Cap.ROUND
        strokeWidth = ui.dp(4).toFloat()
    }

    /** [level] from 0 to 1 */
    fun push(level: Float) {
        levels.copyInto(levels, 0, 1)
        levels[levels.lastIndex] = level
        invalidate()
    }

    fun clear() {
        levels.fill(0f)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(resolveSize(ui.dp(260), widthMeasureSpec), ui.dp(48))

    override fun onDraw(canvas: Canvas) {
        val step = minOf(ui.dp(8).toFloat(), width.toFloat() / levels.size)
        var x = (width - step * (levels.size - 1)) / 2
        val middle = height / 2f
        val highest = height / 2f - ui.dp(2)
        for (level in levels) {
            val half = ui.dp(1) + level * (highest - ui.dp(1))
            canvas.drawLine(x, middle - half, x, middle + half, paint)
            x += step
        }
    }
}
