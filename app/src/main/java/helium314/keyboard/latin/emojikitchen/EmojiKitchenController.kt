// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.content.ClipDescription
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.ImageButton
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import androidx.core.view.isVisible
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import java.io.File
import java.util.concurrent.Executors

/**
 * Shows the sticker for the two emoji before the cursor in the suggestion strip, and inserts it on tap.
 * All functions must be called on the UI thread.
 */
class EmojiKitchenController(private val latinIME: LatinIME) {
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val update = Runnable { updateNow() }

    private var button: ImageButton? = null
    private var pair: EmojiPair? = null
    private var sticker: File? = null
    private var mimeType: String? = null
    @Volatile private var generation = 0 // to discard results that arrive too late

    fun setButton(newButton: ImageButton?) {
        if (newButton !== button) button?.isVisible = false // there may be no suggestion strip now
        button = newButton
        newButton?.setOnClickListener { insert() }
        show()
    }

    /** to be called whenever text or cursor may have changed, cheap to call often */
    fun scheduleUpdate() {
        handler.removeCallbacks(update)
        handler.postDelayed(update, UPDATE_DELAY_MS)
    }

    fun reset() {
        handler.removeCallbacks(update)
        generation++
        pair = null
        sticker = null
        show()
    }

    fun destroy() {
        reset()
        button = null
        executor.shutdown()
    }

    private fun updateNow() {
        mimeType = acceptedMimeType()
        val newPair = if (mimeType == null) null
            else latinIME.textBeforeCursorForEmojiKitchen?.let { EmojiPairParser.parse(it) }
        if (newPair == pair) return
        pair = newPair
        sticker = null
        show()
        val requested = ++generation
        if (newPair == null || executor.isShutdown) return
        executor.execute {
            if (requested != generation) return@execute
            val file = StickerSource.fetch(latinIME, newPair) ?: return@execute
            handler.post {
                if (requested != generation) return@post
                sticker = file
                show()
            }
        }
    }

    /** null if there is no point in offering a sticker, then nothing gets downloaded */
    private fun acceptedMimeType(): String? {
        if (button == null) return null
        val settings = Settings.getValues()
        if (!settings.mEmojiKitchenStickers || settings.mInputAttributes.mIsPasswordField) return null
        val editorInfo = latinIME.currentInputEditorInfo ?: return null
        return chooseStickerMimeType(EditorInfoCompat.getContentMimeTypes(editorInfo))
    }

    private fun show() {
        val view = button ?: return
        val bitmap = sticker?.let {
            BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inSampleSize = 4 })
        }
        view.setImageBitmap(bitmap)
        view.isVisible = bitmap != null
        if (bitmap != null)
            Settings.getValues().mColors.setBackground(view, ColorType.STRIP_BACKGROUND)
    }

    private fun insert() {
        val file = sticker ?: return
        val mime = mimeType ?: return
        val editorInfo = latinIME.currentInputEditorInfo ?: return
        val connection = latinIME.currentInputConnection ?: return
        AudioAndHapticFeedbackManager.getInstance()
            .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, button, HapticEvent.KEY_PRESS)
        // the uri contains "sticker" in authority, path and file name
        val uri = FileProvider.getUriForFile(latinIME, "${BuildConfig.APPLICATION_ID}.sticker", file)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) // no permission flag in commitContent yet
            latinIME.grantUriPermission(editorInfo.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val content = InputContentInfoCompat(uri, ClipDescription("Emoji Kitchen sticker", arrayOf(mime)), null)
        val accepted = InputConnectionCompat.commitContent(connection, editorInfo, content,
            InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
        if (!accepted)
            KeyboardSwitcher.getInstance().showToast(latinIME.getString(R.string.emoji_kitchen_not_accepted), true)
    }

    companion object {
        private const val UPDATE_DELAY_MS = 150L
    }
}
