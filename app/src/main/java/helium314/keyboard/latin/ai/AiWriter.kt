// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.view.inputmethod.EditorInfo
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings

/**
 * Opens the writing assistant with the selected text, or all text of the field, and puts the result in its
 * place. The window takes the text field away, so the result is kept until that field is active again.
 * All functions must be called on the UI thread.
 */
class AiWriter(private val latinIME: LatinIME) {
    private class Target(val packageName: String?, val fieldId: Int, val text: String)
    private class Replacement(val target: Target, val result: String)

    private val handler = Handler(Looper.getMainLooper())
    private var pending: Replacement? = null
    private var request = 0 // an old window can't replace text for a newer one
    private val apply = Runnable { tryApply() }
    private val giveUp = Runnable { pending?.let { copyInstead(it) } }

    fun open() {
        val editorInfo = latinIME.currentInputEditorInfo ?: return
        if (Settings.getValues().mInputAttributes.mIsPasswordField) return toast(R.string.ai_password)
        val connection = latinIME.currentInputConnection ?: return
        cancel()
        var text = connection.getSelectedText(0)?.toString().orEmpty()
        if (text.isEmpty()) {
            // one more than the assistant takes, so it can tell that the text is too long
            val limit = AiAction.MAX_CHARACTERS + 1
            text = connection.getTextBeforeCursor(limit, 0)?.toString().orEmpty() +
                    connection.getTextAfterCursor(limit, 0)?.toString().orEmpty()
        }
        val target = Target(editorInfo.packageName, editorInfo.fieldId, text)
        val colors = Settings.getValues().mColors
        latinIME.startActivity(Intent(latinIME, AiRewriteActivity::class.java)
            .putExtra(AiRewriteActivity.EXTRA_TEXT, text)
            .putExtra(AiRewriteActivity.EXTRA_RECEIVER, receiver(target, ++request))
            .putExtra(AiRewriteActivity.EXTRA_BACKGROUND, colors.get(ColorType.MAIN_BACKGROUND))
            .putExtra(AiRewriteActivity.EXTRA_TEXT_COLOR, colors.get(ColorType.EMOJI_KEY_TEXT))
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
    }

    /**
     * Gets the result. The window runs in another process of the app, which reads this as a plain
     * [ResultReceiver] calling back into this one.
     */
    private fun receiver(target: Target, forRequest: Int) = object : ResultReceiver(handler) {
        override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
            val result = resultData?.getString(AiRewriteActivity.RESULT_TEXT)
            if (resultCode != AiRewriteActivity.RESULT_REPLACE || result == null || forRequest != request) return
            replace(Replacement(target, result))
        }
    }

    private fun replace(replacement: Replacement) {
        cancel()
        pending = replacement
        handler.postDelayed(apply, DELAY_MS)
        handler.postDelayed(giveUp, TIMEOUT_MS)
    }

    fun onStartInput() {
        if (pending == null) return
        handler.removeCallbacks(apply)
        handler.postDelayed(apply, DELAY_MS) // the connection may not be ready right now
    }

    fun destroy() = cancel()

    private fun cancel() {
        pending = null
        handler.removeCallbacks(apply)
        handler.removeCallbacks(giveUp)
    }

    private fun tryApply() {
        val replacement = pending ?: return
        val editorInfo: EditorInfo = latinIME.currentInputEditorInfo ?: return
        val target = replacement.target
        // wait for the field the window was opened from
        if (editorInfo.packageName != target.packageName || editorInfo.fieldId != target.fieldId) return
        if (latinIME.currentInputConnection == null) return
        cancel()
        if (!write(target.text, replacement.result)) copyInstead(replacement)
    }

    /** replaces [original] by [result] if it still is where the cursor is, else returns false */
    private fun write(original: String, result: String): Boolean {
        val connection = latinIME.currentInputConnection ?: return false
        val selected = connection.getSelectedText(0)?.toString().orEmpty()
        if (selected.isNotEmpty()) {
            if (selected != original) return false
            latinIME.replaceTextAroundCursor(0, 0, result)
            return true
        }
        val before = connection.getTextBeforeCursor(original.length, 0)?.toString() ?: return false
        val after = connection.getTextAfterCursor(original.length, 0)?.toString() ?: return false
        // where the text starts in the surroundings of the cursor, which must be inside or at an end of it
        val start = (before + after).indexOf(original)
        if (start < 0 || start > before.length || start + original.length < before.length) return false
        latinIME.replaceTextAroundCursor(before.length - start, start + original.length - before.length, result)
        return true
    }

    private fun copyInstead(replacement: Replacement) {
        cancel()
        (latinIME.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText(latinIME.getString(R.string.ai_writer), replacement.result))
        toast(R.string.ai_replace_failed)
    }

    private fun toast(message: Int) = KeyboardSwitcher.getInstance().showToast(latinIME.getString(message), true)

    private companion object {
        const val DELAY_MS = 200L
        const val TIMEOUT_MS = 15_000L
    }
}
