// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.ClipDescription
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import helium314.keyboard.keyboard.KeyboardSwitcher
import java.io.File

/**
 * Sends a file chosen in a window of the keyboard app. The window takes the text field away, so the file is
 * kept until the field the window was opened from is active again. All functions must be called on the UI thread.
 */
abstract class DelayedContentSender(
    protected val latinIME: LatinIME,
    private val notSentMessage: Int,
    private val notAcceptedMessage: Int,
) {
    private class Pending(val file: File, val packageName: String)

    private val handler = Handler(Looper.getMainLooper())
    private var pending: Pending? = null
    private val send = Runnable { trySend() }
    private val giveUp = Runnable {
        if (pending == null) return@Runnable
        pending = null
        toast(notSentMessage)
    }

    /** to be called by the window, before it closes */
    fun chosen(file: File, packageName: String) {
        cancel()
        pending = Pending(file, packageName)
        handler.postDelayed(send, DELAY_MS)
        handler.postDelayed(giveUp, TIMEOUT_MS)
    }

    fun onStartInput() {
        if (pending == null) return
        handler.removeCallbacks(send)
        handler.postDelayed(send, DELAY_MS) // the connection may not be ready right now
    }

    open fun destroy() = cancel()

    protected fun cancel() {
        pending = null
        handler.removeCallbacks(send)
        handler.removeCallbacks(giveUp)
    }

    /** whether the content can be sent to the active field */
    protected abstract fun isTargetReady(editorInfo: EditorInfo): Boolean

    /** returns whether the field took the content */
    protected abstract fun commit(file: File, editorInfo: EditorInfo, connection: InputConnection): Boolean

    /** lets the app of the field read the file of one of our providers, and offers it as content */
    protected fun commitFile(
        providerSuffix: String, file: File, mimeType: String, label: String,
        editorInfo: EditorInfo, connection: InputConnection
    ): Boolean {
        val uri = FileProvider.getUriForFile(latinIME, BuildConfig.APPLICATION_ID + providerSuffix, file)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) // no permission flag in commitContent yet
            latinIME.grantUriPermission(editorInfo.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val content = InputContentInfoCompat(uri, ClipDescription(label, arrayOf(mimeType)), null)
        return InputConnectionCompat.commitContent(connection, editorInfo, content,
            InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
    }

    private fun trySend() {
        val content = pending ?: return
        val editorInfo = latinIME.currentInputEditorInfo ?: return
        // wait for the field the window was opened from, which accepts the content once it is active
        if (editorInfo.packageName != content.packageName || !isTargetReady(editorInfo)) return
        val connection = latinIME.currentInputConnection ?: return
        cancel()
        if (!commit(content.file, editorInfo, connection)) toast(notAcceptedMessage)
    }

    protected fun toast(message: Int) = KeyboardSwitcher.getInstance().showToast(latinIME.getString(message), true)

    private companion object {
        const val DELAY_MS = 200L
        const val TIMEOUT_MS = 15_000L
    }
}
