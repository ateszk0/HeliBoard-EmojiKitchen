// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.photosticker

import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.core.view.inputmethod.EditorInfoCompat
import helium314.keyboard.latin.DelayedContentSender
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.emojikitchen.chooseStickerMimeType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.Log
import java.io.File
import java.util.concurrent.Executors

/** Opens the window which makes a sticker from a photo, and sends that sticker. */
class PhotoStickerSender(latinIME: LatinIME) :
    DelayedContentSender(latinIME, R.string.photo_sticker_not_sent, R.string.photo_sticker_not_accepted) {

    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    /** opens the window, with the picture at [picture] if given */
    fun open(picture: Uri? = null) {
        val editorInfo = stickerField() ?: return
        cancel()
        current = this
        latinIME.startActivity(Intent(latinIME, PhotoStickerActivity::class.java)
            .putExtra(PhotoStickerActivity.EXTRA_TARGET, editorInfo.packageName)
            .putExtra(PhotoStickerActivity.EXTRA_PICTURE, picture?.toString())
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
    }

    /** makes a sticker of the copied picture and sends it right away, see [PhotoStickers.create] */
    fun sendCopied(picture: Uri, cutOut: Boolean) {
        val target = stickerField()?.packageName ?: return
        cancel()
        toast(R.string.photo_sticker_working)
        worker.execute {
            val file = runCatching { PhotoStickers.create(latinIME, picture, cutOut) }
                .onFailure { Log.e("PhotoSticker", "cannot make a sticker of the copied picture", it) }
                .getOrNull()
            handler.post {
                if (worker.isShutdown) return@post
                if (file == null) toast(R.string.photo_sticker_failed)
                else chosen(file, target)
            }
        }
    }

    /** the active field if it takes stickers, else tells that it doesn't */
    private fun stickerField(): EditorInfo? {
        val editorInfo = latinIME.currentInputEditorInfo ?: return null
        if (Settings.getValues().mInputAttributes.mIsPasswordField || !accepts(editorInfo)) {
            toast(R.string.photo_sticker_not_accepted)
            return null
        }
        return editorInfo
    }

    override fun isTargetReady(editorInfo: EditorInfo) = accepts(editorInfo)

    override fun commit(file: File, editorInfo: EditorInfo, connection: InputConnection): Boolean {
        val mimeType = chooseStickerMimeType(EditorInfoCompat.getContentMimeTypes(editorInfo)) ?: return false
        return commitFile(".sticker", file, mimeType, "Photo sticker", editorInfo, connection)
    }

    override fun destroy() {
        worker.shutdown()
        super.destroy()
        if (current === this) current = null
    }

    companion object {
        /** the sender of the keyboard which opened the window, both run in the same process */
        var current: PhotoStickerSender? = null
            private set

        fun accepts(editorInfo: EditorInfo) =
            chooseStickerMimeType(EditorInfoCompat.getContentMimeTypes(editorInfo)) != null
    }
}
