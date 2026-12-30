// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.content.ClipDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.Looper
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

/**
 * Offers Emoji Kitchen stickers and inserts them on tap:
 * in the suggestion strip for the two emoji before the cursor, and in a tab of the emoji palette for any mix.
 * All functions must be called on the UI thread.
 */
class EmojiKitchenController(private val latinIME: LatinIME) {
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val update = Runnable { updateNow() }

    /** the small pictures of the mix tab */
    val thumbnails = MixThumbnails({ StickerSource.thumbnail(latinIME, it) }, { SavedMixes.file(latinIME, it) })

    private var button: ImageButton? = null
    private var pair: EmojiPair? = null
    private var sticker: File? = null
    @Volatile private var generation = 0 // to discard results that arrive too late
    private var textField = 0 // changes with the text field, so nothing gets inserted into another one

    /** the first emoji chosen in the mix tab, null while choosing it */
    var chosenEmoji: EmojiChoice? = null

    /** whether the second emoji gets chosen by its character instead of the picture of the mix */
    var chooseByEmoji = false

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
        thumbnails.destroy()
    }

    fun trimMemory() = thumbnails.trimMemory()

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
        StickerSource.isHelperOutdated(latinIME) -> R.string.emoji_kitchen_update_helper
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
     * Gives [callback] the picture of the sticker of [pair] in full size, or null if it can't be loaded.
     * Cancel the returned future if it is not needed any more, so it doesn't delay what comes after.
     */
    fun loadSticker(pair: EmojiPair, callback: (Bitmap?) -> Unit): Future<*>? {
        if (executor.isShutdown) return null
        return executor.submit {
            val bitmap = StickerSource.fetch(latinIME, pair)?.let { BitmapFactory.decodeFile(it.path) }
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
        // not on the threads of the thumbnails, so the tap does not wait for those still loading
        executor.execute {
            val file = StickerSource.fetch(latinIME, pair)
            handler.post {
                if (tappedIn != textField) return@post // the user has moved on
                if (file == null) toast(R.string.emoji_kitchen_download_failed)
                else if (insert(pair, file)) onInserted()
            }
        }
    }

    fun favorites() = SavedMixes.favorites(latinIME)

    /** the favorite mixes, then the recently sent ones */
    fun savedMixes() = (favorites() + SavedMixes.recents(latinIME)).distinct()

    fun isFavorite(pair: EmojiPair) = pair in favorites()

    /** adds [pair] to the favorites or removes it, after a long press on [view] */
    fun toggleFavorite(pair: EmojiPair, view: View) {
        feedback(view)
        if (isFavorite(pair)) {
            SavedMixes.removeFavorite(latinIME, pair)
            toast(R.string.emoji_kitchen_favorite_removed)
            return
        }
        if (!SavedMixes.addFavorite(latinIME, pair)) {
            toast(latinIME.getString(R.string.emoji_kitchen_favorites_full, SavedMixes.MAX_FAVORITES))
            return
        }
        toast(R.string.emoji_kitchen_favorite_added)
        if (executor.isShutdown) return
        executor.execute {
            val file = StickerSource.fetch(latinIME, pair) ?: return@execute
            SavedMixes.keep(latinIME, pair, file)
        }
    }

    /** remembers a mix which was sent */
    private fun remember(pair: EmojiPair, sticker: File) {
        if (Settings.getValues().mIncognitoModeEnabled) return
        SavedMixes.addRecent(latinIME, pair)
        SavedMixes.keep(latinIME, pair, sticker) // small file, the tap is done already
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
        val suggested = pair ?: return
        feedback(button)
        insert(suggested, file)
    }

    /** returns whether the text field took the sticker */
    private fun insert(pair: EmojiPair, file: File): Boolean {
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
        if (accepted) remember(pair, file)
        else toast(R.string.emoji_kitchen_not_accepted)
        return accepted
    }

    private fun feedback(view: View?) = AudioAndHapticFeedbackManager.getInstance()
        .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)

    private fun toast(message: Int) = toast(latinIME.getString(message))

    private fun toast(message: String) = KeyboardSwitcher.getInstance().showToast(message, true)

    companion object {
        private const val UPDATE_DELAY_MS = 150L
    }
}
