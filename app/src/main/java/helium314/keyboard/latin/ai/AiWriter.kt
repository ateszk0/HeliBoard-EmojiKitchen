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
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.FieldReturn
import helium314.keyboard.latin.FieldText
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.panel.PanelColors
import helium314.keyboard.latin.settings.Settings

/**
 * Opens the writing assistant with the selected text, or all text of the field, and puts the result in its
 * place. The window takes the text field away, so the result is kept until that field is active again.
 * All functions must be called on the UI thread.
 */
class AiWriter(private val latinIME: LatinIME, private val fieldReturn: FieldReturn) {
    private val handler = Handler(Looper.getMainLooper())
    private var request = 0 // an old window can't replace text for a newer one

    fun open() {
        val field = fieldReturn.currentField() ?: return
        // not from the assistant's own window, where one types the own instructions
        if (latinIME.currentInputEditorInfo?.privateImeOptions == OwnPrompt.FIELD) return
        if (Settings.getValues().mInputAttributes.mIsPasswordField) return toast(R.string.ai_password)
        if (latinIME.currentInputConnection == null) return
        fieldReturn.cancel()
        // one more than the assistant takes, so it can tell that the text is too long
        val text = FieldText.read(latinIME, AiAction.MAX_CHARACTERS + 1) ?: return
        val window = PanelColors.fromTheme(Settings.getValues().mColors).putIn(Intent(latinIME, AiRewriteActivity::class.java))
        latinIME.startActivity(window
            .putExtra(AiRewriteActivity.EXTRA_TEXT, text)
            .putExtra(AiRewriteActivity.EXTRA_RECEIVER, receiver(field, text, ++request))
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
    }

    /**
     * Gets the result. The window runs in another process of the app, which reads this as a plain
     * [ResultReceiver] calling back into this one.
     */
    private fun receiver(field: FieldReturn.Field, original: String, forRequest: Int) =
        object : ResultReceiver(handler) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                val result = resultData?.getString(AiRewriteActivity.RESULT_TEXT)
                if (resultCode != AiRewriteActivity.RESULT_REPLACE || result == null || forRequest != request) return
                fieldReturn.deliver(field, { FieldText.replace(latinIME, original, result) }) { copyInstead(result) }
            }
        }

    private fun copyInstead(result: String) {
        (latinIME.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText(latinIME.getString(R.string.ai_writer), result))
        toast(R.string.ai_replace_failed)
    }

    private fun toast(message: Int) = KeyboardSwitcher.getInstance().showToast(latinIME.getString(message), true)
}
