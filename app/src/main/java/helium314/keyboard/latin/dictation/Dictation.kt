// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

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
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.panel.PanelColors
import helium314.keyboard.latin.settings.Settings

/** The dictation key: opens the recording window and inserts what was said. All on the UI thread. */
class Dictation(private val latinIME: LatinIME, private val fieldReturn: FieldReturn) {
    private val handler = Handler(Looper.getMainLooper())
    private var request = 0 // an old window can't insert text for a newer one

    fun open() {
        val field = fieldReturn.currentField() ?: return
        if (Settings.getValues().mInputAttributes.mIsPasswordField) return toast(R.string.dictation_password)
        if (latinIME.currentInputConnection == null) return
        fieldReturn.cancel()
        val window = PanelColors.fromTheme(Settings.getValues().mColors).putIn(Intent(latinIME, DictationActivity::class.java))
        latinIME.startActivity(window
            .putExtra(DictationActivity.EXTRA_RECEIVER, receiver(field, ++request))
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
    }

    private fun receiver(field: FieldReturn.Field, forRequest: Int) = object : ResultReceiver(handler) {
        override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
            val text = resultData?.getString(DictationActivity.RESULT_TEXT)
            if (resultCode != DictationActivity.RESULT_INSERT || text == null || forRequest != request) return
            fieldReturn.deliver(field, { insert(text) }) { copyInstead(text) }
        }
    }

    private fun insert(text: String): Boolean {
        val connection = latinIME.currentInputConnection ?: return false
        val before = connection.getTextBeforeCursor(20, 0)?.toString().orEmpty()
        latinIME.replaceTextAroundCursor(0, 0, forInsertion(text, before))
        return true
    }

    private fun copyInstead(text: String) {
        (latinIME.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText(latinIME.getString(R.string.dictation), text))
        toast(R.string.dictation_copied)
    }

    private fun toast(message: Int) = KeyboardSwitcher.getInstance().showToast(latinIME.getString(message), true)

    companion object {
        /** [text] as it fits behind [before]: with a space between, and a capital at the start of a sentence */
        internal fun forInsertion(text: String, before: String): String {
            var result = text.trim()
            if (result.isEmpty()) return result
            val end = before.trimEnd(' ', '\t')
            if (end.isEmpty() || end.last() in ".!?…\n")
                result = result.replaceFirstChar { it.uppercase() }
            if (before.isNotEmpty() && !before.last().isWhitespace() && before.last() !in "([{\"'„“«-–/")
                result = " $result"
            return result
        }
    }
}
