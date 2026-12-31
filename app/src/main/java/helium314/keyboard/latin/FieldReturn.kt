// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.os.Handler
import android.os.Looper

/**
 * Puts the result of a window, like the writing assistant, into the text field it was opened from. The window
 * takes the field away, so the result is kept until that field is active again. All on the UI thread.
 */
class FieldReturn(private val latinIME: LatinIME) {
    class Field(val packageName: String?, val fieldId: Int)

    private class Pending(val field: Field, val put: () -> Boolean, val failed: () -> Unit)

    private val handler = Handler(Looper.getMainLooper())
    private var pending: Pending? = null
    private val apply = Runnable { tryApply() }
    private val giveUp = Runnable { pending?.let { cancel(); it.failed() } }

    fun currentField(): Field? = latinIME.currentInputEditorInfo?.let { Field(it.packageName, it.fieldId) }

    /** calls [put] once [field] is active, or [failed] if that returns false or the field doesn't come back */
    fun deliver(field: Field, put: () -> Boolean, failed: () -> Unit) {
        cancel()
        pending = Pending(field, put, failed)
        handler.postDelayed(apply, DELAY_MS)
        handler.postDelayed(giveUp, TIMEOUT_MS)
    }

    fun onStartInput() {
        if (pending == null) return
        handler.removeCallbacks(apply)
        handler.postDelayed(apply, DELAY_MS) // the connection may not be ready right now
    }

    fun cancel() {
        pending = null
        handler.removeCallbacks(apply)
        handler.removeCallbacks(giveUp)
    }

    private fun tryApply() {
        val current = pending ?: return
        val field = currentField() ?: return
        // wait for the field the window was opened from
        if (field.packageName != current.field.packageName || field.fieldId != current.field.fieldId) return
        if (latinIME.currentInputConnection == null) return
        cancel()
        if (!current.put()) current.failed()
    }

    private companion object {
        const val DELAY_MS = 200L
        const val TIMEOUT_MS = 15_000L
    }
}
