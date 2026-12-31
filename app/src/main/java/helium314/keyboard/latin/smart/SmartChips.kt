// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.smart

import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import java.util.Date

/**
 * Offers to replace a typed abbreviation by its snippet, with a chip next to the suggestion strip, where the
 * dictionary suggestions don't overwrite it. All functions must be called on the UI thread.
 */
class SmartChips(private val latinIME: LatinIME) {
    private val handler = Handler(Looper.getMainLooper())
    private val update = Runnable { updateNow() }
    private var container: LinearLayout? = null
    private var shown: Snippet? = null

    fun setContainer(view: LinearLayout?) {
        if (view !== container) container?.isVisible = false // there may be no suggestion strip now
        container = view
        shown = null
        view?.removeAllViews()
        view?.isVisible = false
        scheduleUpdate()
    }

    /** to be called whenever text or cursor may have changed, cheap to call often */
    fun scheduleUpdate() {
        handler.removeCallbacks(update)
        handler.postDelayed(update, UPDATE_DELAY_MS)
    }

    fun reset() {
        handler.removeCallbacks(update)
        show(null)
    }

    private fun updateNow() = show(currentMatch()?.snippet)

    private fun currentMatch(): SnippetMatch? {
        if (container == null || Settings.getValues().mInputAttributes.mIsPasswordField) return null
        val textBeforeCursor = latinIME.textBeforeCursorForEmojiKitchen ?: return null // null while selecting
        return Snippets.find(textBeforeCursor, Snippets.load(latinIME))
    }

    private fun show(snippet: Snippet?) {
        val view = container ?: return
        if (snippet == shown) return
        shown = snippet
        view.removeAllViews()
        view.isVisible = snippet != null
        if (snippet == null) return
        val preview = Snippets.expand(snippet.text, Date(), locale()) { "📋" }.text.trim().replace("\n", " ⏎ ")
        view.addView(chip(view.context, preview) { apply(snippet) })
        val colors = Settings.getValues().mColors
        colors.setBackground(view, ColorType.STRIP_BACKGROUND)
    }

    private fun apply(snippet: Snippet) {
        // the text may have changed since the chip was shown
        val match = currentMatch()?.takeIf { it.snippet == snippet } ?: return show(null)
        AudioAndHapticFeedbackManager.getInstance()
            .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, container, HapticEvent.KEY_PRESS)
        val expansion = Snippets.expand(snippet.text, Date(), locale()) { clipboardText() }
        var text = expansion.text
        var cursorFromEnd = expansion.cursorFromEnd
        if (match.trailingSpace) {
            text += " "
            if (cursorFromEnd > 0) cursorFromEnd++
        }
        show(null)
        latinIME.replaceTextBeforeCursor(match.length, text, cursorFromEnd)
    }

    private fun locale() = RichInputMethodManager.getInstance().currentSubtypeLocale

    private fun clipboardText(): String {
        val clipboard = latinIME.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(latinIME)?.toString().orEmpty()
    }

    private fun chip(context: Context, label: String, onClick: () -> Unit): View {
        val colors = Settings.getValues().mColors
        val density = context.resources.displayMetrics.density
        return TextView(context).apply {
            id = R.id.smart_chip
            text = label
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = (context.resources.displayMetrics.widthPixels * MAX_CHIP_WIDTH).toInt()
            gravity = Gravity.CENTER
            textSize = 14f
            setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
            setTextColor(colors.get(ColorType.KEY_TEXT))
            setBackgroundResource(R.drawable.clipboard_suggestion_background)
            colors.setBackground(this, ColorType.CLIPBOARD_SUGGESTION_BACKGROUND)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.MATCH_PARENT).apply {
                setMargins((3 * density).toInt(), (5 * density).toInt(), (3 * density).toInt(), (5 * density).toInt())
            }
            setOnClickListener { onClick() }
        }
    }

    companion object {
        private const val UPDATE_DELAY_MS = 100L
        private const val MAX_CHIP_WIDTH = 0.4f
    }
}
