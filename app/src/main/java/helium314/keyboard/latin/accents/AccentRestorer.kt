// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.accents

import android.os.Handler
import android.os.Looper
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.FieldText
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.Log
import java.util.concurrent.Executors

/**
 * The accent key: puts the accents on the selected text, or the text around the cursor. Pressing it again
 * takes them away. All functions must be called on the UI thread.
 */
class AccentRestorer(private val latinIME: LatinIME) {
    private class Field(val packageName: String?, val fieldId: Int)
    private class Change(val field: Field, val original: String, val result: String)

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var accents: Accents? = null // only used on the executor
    private var last: Change? = null
    private var busy = false

    fun run() {
        if (busy) return
        if (Settings.getValues().mInputAttributes.mIsPasswordField) return toast(R.string.accents_password)
        val field = field() ?: return
        val text = FieldText.read(latinIME, MAX_CHARACTERS) ?: return
        if (text.isBlank()) return toast(R.string.accents_nothing)
        last?.let {
            if (it.field.matches(field) && it.result == text) {
                last = null
                FieldText.replace(latinIME, text, it.original, keepCursor = true)
                return
            }
        }
        busy = true
        executor.execute {
            val result = try {
                restore(text)
            } catch (e: Throwable) { // also out of memory
                Log.e(TAG, "could not restore accents", e)
                null
            }
            handler.post { finish(field, text, result) }
        }
    }

    fun destroy() {
        executor.shutdown()
    }

    private fun restore(text: String): String {
        val model = accents ?: latinIME.assets.open(MODEL).use { Accents(AccentNet(it)) }.also { accents = it }
        return model.restore(text)
    }

    private fun finish(field: Field, text: String, result: String?) {
        busy = false
        if (result == null) return toast(R.string.accents_failed)
        if (result == text) return toast(R.string.accents_nothing)
        // the user may have typed or gone elsewhere in the meantime
        if (field()?.matches(field) != true || !FieldText.replace(latinIME, text, result, keepCursor = true))
            return toast(R.string.accents_changed)
        last = Change(field, text, result)
    }

    private fun field() = latinIME.currentInputEditorInfo?.let { Field(it.packageName, it.fieldId) }

    private fun Field.matches(other: Field) = packageName == other.packageName && fieldId == other.fieldId

    private fun toast(message: Int) = KeyboardSwitcher.getInstance().showToast(latinIME.getString(message), true)

    private companion object {
        const val TAG = "AccentRestorer"
        const val MODEL = "accents_hu.bin"
        const val MAX_CHARACTERS = 2000 // on each side of the cursor
    }
}
