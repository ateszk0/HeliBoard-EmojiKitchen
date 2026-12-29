// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.content.ClipDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import android.widget.ImageButton
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import androidx.core.view.isVisible
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.emoji.SupportedEmojis
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Offers Emoji Kitchen stickers and inserts them on tap:
 * in the suggestion strip for the two emoji before the cursor, and in a tab of the emoji palette for any mix.
 * All functions must be called on the UI thread.
 */
class EmojiKitchenController(private val latinIME: LatinIME) {
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    // several pictures of the mix tab are loaded at the same time
    private val pictureExecutor = ThreadPoolExecutor(PICTURE_THREADS, PICTURE_THREADS, 30, TimeUnit.SECONDS,
        LinkedBlockingQueue()).apply { allowCoreThreadTimeOut(true) }
    private val pictures = object : LruCache<EmojiPair, Bitmap>(PICTURE_CACHE_BYTES) {
        override fun sizeOf(key: EmojiPair, value: Bitmap) = value.byteCount
    }
    private val update = Runnable { updateNow() }

    private var button: ImageButton? = null
    private var pair: EmojiPair? = null
    private var sticker: File? = null
    @Volatile private var generation = 0 // to discard results that arrive too late
    private var textField = 0 // changes with the text field, so nothing gets inserted into another one

    /** the first emoji chosen in the mix tab, null while choosing it */
    var chosenEmoji: EmojiChoice? = null

    fun setButton(newButton: ImageButton?) {
        if (newButton !== button) button?.isVisible = false // there may be no suggestion strip now
        button = newButton
        newButton?.setOnClickListener { insertSuggestion() }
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
        textField++
        pair = null
        sticker = null
        show()
    }

    fun destroy() {
        reset()
        button = null
        executor.shutdown()
        pictureExecutor.shutdown()
        pictures.evictAll()
    }

    private fun updateNow() {
        val newPair = if (button == null || acceptedMimeType() == null) null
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
        val settings = Settings.getValues()
        if (!settings.mEmojiKitchenStickers || settings.mInputAttributes.mIsPasswordField) return null
        val editorInfo = latinIME.currentInputEditorInfo ?: return null
        return chooseStickerMimeType(EditorInfoCompat.getContentMimeTypes(editorInfo))
    }

    /** the string resource telling why the mix tab can't offer anything now, null if it can */
    fun mixProblem(): Int? = when {
        Settings.getValues().mInputAttributes.mIsPasswordField -> R.string.emoji_kitchen_password
        acceptedMimeType() == null -> R.string.emoji_kitchen_no_images
        !StickerSource.isHelperAvailable(latinIME) -> R.string.emoji_kitchen_no_helper
        else -> null
    }

    /**
     * Gives [callback] the emoji to choose from: all which can be mixed if [first] is null, otherwise
     * those which can be mixed with [first]. Gives null if the helper app can't tell.
     */
    fun loadChoices(first: EmojiChoice?, callback: (List<EmojiChoice>?) -> Unit) {
        if (executor.isShutdown) return
        executor.execute {
            val choices = StickerSource.mixableEmoji(latinIME, first?.codepoints)
                ?.let { EmojiCatalog.choices(latinIME, it) }
                // the first emoji is picked by its character, so leave out those the other tabs don't show either
                // (the mixes are pictures, so they can be shown in any case)
                ?.let { all -> if (first != null) all else all.filterNot { SupportedEmojis.isUnsupported(it.emoji) } }
            handler.post { callback(choices) }
        }
    }

    /**
     * Gives [callback] the picture of [pair], or null if it can't be loaded.
     * Cancel the returned future if the picture is not needed any more.
     */
    fun loadPicture(pair: EmojiPair, callback: (Bitmap?) -> Unit): Future<*>? {
        pictures.get(pair)?.let {
            callback(it)
            return null
        }
        if (pictureExecutor.isShutdown) return null
        return pictureExecutor.submit {
            val bitmap = StickerSource.fetch(latinIME, pair)?.let {
                BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inSampleSize = 2 })
            }
            if (bitmap != null) pictures.put(pair, bitmap)
            handler.post { callback(bitmap) }
        }
    }

    /**
     * Inserts the sticker of [pair] after a tap on [view], loading it first if necessary.
     * Calls [onInserted] if that worked.
     */
    fun insertMix(pair: EmojiPair, view: View, onInserted: () -> Unit) {
        if (executor.isShutdown) return
        feedback(view)
        val tappedIn = textField
        // not on the executor of the pictures, so the tap does not wait for those still loading
        executor.execute {
            val file = StickerSource.fetch(latinIME, pair)
            handler.post {
                if (tappedIn != textField) return@post // the user has moved on
                if (file == null) toast(R.string.emoji_kitchen_download_failed)
                else if (insert(file)) onInserted()
            }
        }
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

    private fun insertSuggestion() {
        val file = sticker ?: return
        feedback(button)
        insert(file)
    }

    /** returns whether the text field took the sticker */
    private fun insert(file: File): Boolean {
        val mime = acceptedMimeType()
        if (mime == null) {
            toast(R.string.emoji_kitchen_not_accepted)
            return false
        }
        val editorInfo = latinIME.currentInputEditorInfo ?: return false
        val connection = latinIME.currentInputConnection ?: return false
        // the uri contains "sticker" in authority, path and file name
        val uri = FileProvider.getUriForFile(latinIME, "${BuildConfig.APPLICATION_ID}.sticker", file)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) // no permission flag in commitContent yet
            latinIME.grantUriPermission(editorInfo.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val content = InputContentInfoCompat(uri, ClipDescription("Emoji Kitchen sticker", arrayOf(mime)), null)
        val accepted = InputConnectionCompat.commitContent(connection, editorInfo, content,
            InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
        if (!accepted) toast(R.string.emoji_kitchen_not_accepted)
        return accepted
    }

    private fun feedback(view: View?) = AudioAndHapticFeedbackManager.getInstance()
        .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)

    private fun toast(message: Int) =
        KeyboardSwitcher.getInstance().showToast(latinIME.getString(message), true)

    companion object {
        private const val UPDATE_DELAY_MS = 150L
        private const val PICTURE_THREADS = 4
        private const val PICTURE_CACHE_BYTES = 12 * 1024 * 1024
    }
}
