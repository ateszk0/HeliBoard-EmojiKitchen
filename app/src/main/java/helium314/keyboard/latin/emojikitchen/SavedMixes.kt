// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.content.Context
import androidx.core.content.edit
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.prefs
import java.io.File
import java.io.IOException

/**
 * The recently sent and the favorite mixes, newest first. The lists are preferences, so they are part
 * of backups. The stickers are kept too, so sending them again needs no download.
 */
object SavedMixes {
    private const val TAG = "SavedMixes"
    const val MAX_RECENT = 30
    const val MAX_FAVORITES = 60

    fun recents(context: Context) = read(context, Settings.PREF_EMOJI_KITCHEN_RECENT_MIXES)

    fun favorites(context: Context) = read(context, Settings.PREF_EMOJI_KITCHEN_FAVORITE_MIXES)

    /** where the sticker of [pair] is kept, if it is */
    fun file(context: Context, pair: EmojiPair) =
        File(directory(context), "sticker_${pair.first}_${pair.second}.webp")

    fun addRecent(context: Context, pair: EmojiPair) {
        val recents = listOf(pair) + (recents(context) - pair)
        write(context, Settings.PREF_EMOJI_KITCHEN_RECENT_MIXES, recents.take(MAX_RECENT))
        removeUnused(context, recents.drop(MAX_RECENT))
    }

    /** returns false if there are too many favorites already */
    fun addFavorite(context: Context, pair: EmojiPair): Boolean {
        val favorites = favorites(context)
        if (pair in favorites) return true
        if (favorites.size >= MAX_FAVORITES) return false
        write(context, Settings.PREF_EMOJI_KITCHEN_FAVORITE_MIXES, listOf(pair) + favorites)
        return true
    }

    fun removeFavorite(context: Context, pair: EmojiPair) {
        write(context, Settings.PREF_EMOJI_KITCHEN_FAVORITE_MIXES, favorites(context) - pair)
        removeUnused(context, listOf(pair))
    }

    /** keeps the [sticker] of [pair], if that is still a recent or favorite one */
    fun keep(context: Context, pair: EmojiPair, sticker: File) {
        val target = file(context, pair)
        if (target.isFile || (pair !in favorites(context) && pair !in recents(context))) return
        try {
            directory(context).mkdirs()
            val temporary = File.createTempFile("keep", ".tmp", directory(context))
            sticker.copyTo(temporary, overwrite = true)
            if (!temporary.renameTo(target)) temporary.delete()
        } catch (e: IOException) {
            Log.w(TAG, "cannot keep sticker: ${e.message}")
        }
    }

    private fun removeUnused(context: Context, pairs: List<EmojiPair>) {
        if (pairs.isEmpty()) return
        val used = recents(context).toSet() + favorites(context)
        pairs.filterNot { it in used }.forEach { file(context, it).delete() }
    }

    private fun directory(context: Context) = File(DeviceProtectedUtils.getFilesDir(context), "emoji_kitchen")

    private fun read(context: Context, key: String) = context.prefs().getString(key, "").orEmpty()
        .split(',')
        .mapNotNull { entry ->
            val emoji = entry.split('_')
            // the lists may come from a restored backup, and the emoji become parts of file names
            if (emoji.size == 2 && emoji.all { it.matches(StickerSource.CODEPOINTS) }) EmojiPair(emoji[0], emoji[1])
            else null
        }

    private fun write(context: Context, key: String, pairs: List<EmojiPair>) =
        context.prefs().edit { putString(key, pairs.joinToString(",") { "${it.first}_${it.second}" }) }
}
