// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.gif

import android.content.ClipDescription
import android.content.Intent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.core.view.inputmethod.EditorInfoCompat
import helium314.keyboard.latin.DelayedContentSender
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Settings
import java.io.File

/**
 * Opens the GIF search and sends the chosen GIF. The search is its own window, see [DelayedContentSender].
 */
class GifSender(latinIME: LatinIME) : DelayedContentSender(latinIME, R.string.gif_not_sent, R.string.gif_not_accepted) {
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

    override fun isTargetReady(editorInfo: EditorInfo) = !isSearchField(editorInfo) && accepts(editorInfo)

    override fun commit(file: File, editorInfo: EditorInfo, connection: InputConnection) =
        commitFile(".gif", file, MIME_GIF, "GIF", editorInfo, connection)

    override fun destroy() {
        super.destroy()
        if (current === this) current = null
    }

    companion object {
        const val MIME_GIF = "image/gif"
        /** marks the text field of the search */
        const val SEARCH_FIELD = "helium314.keyboard.emojikitchen.gifsearch"

        /** the sender of the keyboard which opened the search, both run in the same process */
        var current: GifSender? = null
            private set

        fun accepts(editorInfo: EditorInfo) =
            EditorInfoCompat.getContentMimeTypes(editorInfo).any { ClipDescription.compareMimeTypes(MIME_GIF, it) }

        private fun isSearchField(editorInfo: EditorInfo) = editorInfo.privateImeOptions == SEARCH_FIELD
    }
}
