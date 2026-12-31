// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.panel

import android.content.Intent
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Colors

/**
 * Colors of the windows of the extra features (writing assistant, dictation, stickers, GIFs), taken from the
 * keyboard theme. Windows running in another process get them with their intent, see [putIn].
 */
class PanelColors private constructor(
    /** of full screen windows */
    val background: Int,
    /** of cards and normal buttons */
    val surface: Int,
    /** of things standing out from [surface] */
    val high: Int,
    val text: Int,
    /** of the main button */
    val accent: Int,
    val onAccent: Int,
) {
    /** of a panel at the bottom of the screen */
    val sheet = ColorUtils.blendARGB(background, surface, 0.45f)
    /** for less important text */
    val muted = ColorUtils.blendARGB(background, text, 0.72f)
    val dark = ColorUtils.calculateLuminance(background) < 0.35

    fun putIn(intent: Intent): Intent = intent.putExtra(EXTRA, intArrayOf(background, surface, high, text, accent, onAccent))

    companion object {
        private const val EXTRA = "panel_colors"
        private val NEAR_BLACK = Color.rgb(0x1b, 0x1b, 0x18)

        fun fromTheme(colors: Colors) = of(
            colors.get(ColorType.MAIN_BACKGROUND), colors.get(ColorType.KEY_BACKGROUND),
            colors.get(ColorType.FUNCTIONAL_KEY_BACKGROUND), colors.get(ColorType.KEY_TEXT),
            colors.get(ColorType.ACTION_KEY_BACKGROUND), colors.get(ColorType.GESTURE_TRAIL))

        /**
         * Themes are made for keys, not for windows: a color which would be too close to what it lies on,
         * or leave text unreadable, is replaced.
         */
        fun of(background: Int, key: Int, functional: Int, text: Int, action: Int, gesture: Int): PanelColors {
            val back = over(background, Color.BLACK)
            val readable = over(text, back).takeIf { contrast(it, back) >= 4.5 } ?: readableOn(back)
            val surface = over(key, back).takeIf { contrast(it, back) >= 1.1 && contrast(readable, it) >= 4.5 }
                ?: ColorUtils.blendARGB(back, readable, 0.09f)
            val high = over(functional, back).takeIf { contrast(it, surface) >= 1.15 && contrast(readable, it) >= 3.5 }
                ?: ColorUtils.blendARGB(back, readable, 0.2f)
            val accent = sequenceOf(action, gesture).map { over(it, back) }.firstOrNull { contrast(it, back) >= 3 }
                ?: readable
            val onAccent = if (contrast(back, accent) >= 4.5) back else readableOn(accent)
            return PanelColors(back, surface, high, readable, accent, onAccent)
        }

        /** the colors stored in [intent], or those of a dark theme */
        fun of(intent: Intent): PanelColors {
            val stored = intent.getIntArrayExtra(EXTRA)
            return if (stored != null && stored.size == 6)
                    PanelColors(stored[0], stored[1], stored[2], stored[3], stored[4], stored[5])
                else of(Color.rgb(0x1d, 0x1c, 0x15), Color.rgb(0x32, 0x30, 0x29), Color.rgb(0x54, 0x50, 0x45),
                    Color.rgb(0xf3, 0xee, 0xdd), Color.rgb(0xef, 0xe4, 0xa4), Color.rgb(0xef, 0xe4, 0xa4))
        }

        private fun over(color: Int, background: Int) =
            if (Color.alpha(color) == 255) color else ColorUtils.compositeColors(color, background)

        private fun contrast(color: Int, background: Int) = ColorUtils.calculateContrast(color, background)

        private fun readableOn(background: Int) =
            if (contrast(NEAR_BLACK, background) > contrast(Color.WHITE, background)) NEAR_BLACK else Color.WHITE
    }
}
