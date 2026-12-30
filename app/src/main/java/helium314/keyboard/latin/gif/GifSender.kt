// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.gif

import android.content.ClipDescription
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.inputmethod.EditorInfo
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Settings
import java.io.File

/**
 * Opens the GIF search and sends the chosen GIF. The search is its own window, so the GIF is kept until
 * the text field the search was opened from is active again. All functions must be called on the UI thread.
 */
class GifSender(private val latinIME: LatinIME) {
    private class Pending(val file: File, val packageName: String)

    private val handler = Handler(Looper.getMainLooper())
    private var pending: Pending? = null
    private val send = Runnable { trySend() }
    private val giveUp = Runnable {
        if (pending == null) return@Runnable
        pending = null
        toast(R.string.gif_not_sent)
    }

    fun openSearch() {
        val editorInfo = latinIME.currentInputEditorInfo ?: return
        if (isSearchField(editorInfo)) return
        if (Settings.getValues().mInputAttributes.mIsPasswordField || !accepts(editorInfo)) {
            toast(R.string.gif_not_accepted)
            return
        }
        GifSource.helperProblem(latinIME)?.let {
            toast(it)
            return
        }
        cancel()
        current = this
        latinIME.startActivity(Intent(latinIME, GifSearchActivity::class.java)
            .putExtra(GifSearchActivity.EXTRA_TARGET, editorInfo.packageName)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
    }

    /** to be called by the search, before it closes */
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

    fun destroy() {
        cancel()
        if (current === this) current = null
    }

    private fun cancel() {
        pending = null
        handler.removeCallbacks(send)
        handler.removeCallbacks(giveUp)
    }

    private fun trySend() {
        val gif = pending ?: return
        val editorInfo = latinIME.currentInputEditorInfo ?: return
        // wait for the field the search was opened from, which accepts GIFs once it is active
        if (isSearchField(editorInfo) || editorInfo.packageName != gif.packageName || !accepts(editorInfo)) return
        val connection = latinIME.currentInputConnection ?: return
        cancel()
        val uri = FileProvider.getUriForFile(latinIME, "${BuildConfig.APPLICATION_ID}.gif", gif.file)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) // no permission flag in commitContent yet
            latinIME.grantUriPermission(editorInfo.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val content = InputContentInfoCompat(uri, ClipDescription("GIF", arrayOf(MIME_GIF)), null)
        val accepted = InputConnectionCompat.commitContent(connection, editorInfo, content,
            InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
        if (!accepted) toast(R.string.gif_not_accepted)
    }

    private fun toast(message: Int) = KeyboardSwitcher.getInstance().showToast(latinIME.getString(message), true)

    companion object {
        const val MIME_GIF = "image/gif"
        /** marks the text field of the search */
        const val SEARCH_FIELD = "helium314.keyboard.emojikitchen.gifsearch"
        private const val DELAY_MS = 200L
        private const val TIMEOUT_MS = 15_000L

        /** the sender of the keyboard which opened the search, both run in the same process */
        var current: GifSender? = null
            private set

        fun accepts(editorInfo: EditorInfo) =
            EditorInfoCompat.getContentMimeTypes(editorInfo).any { ClipDescription.compareMimeTypes(MIME_GIF, it) }

        private fun isSearchField(editorInfo: EditorInfo) = editorInfo.privateImeOptions == SEARCH_FIELD
    }
}
