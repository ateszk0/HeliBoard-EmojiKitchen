// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.content.Context
import java.io.File
import java.io.IOException

/** Creates stickers on demand and keeps them, so every combination is downloaded only once. */
object StickerStore {
    private const val MAX_CACHED = 600 // about one emoji with all its mixes
    private var index: CombinationIndex? = null

    @Synchronized
    private fun index(context: Context) = index
        ?: context.assets.open("combinations.bin").use { CombinationIndex.read(it) }.also { index = it }

    fun directory(context: Context) = File(context.cacheDir, "sticker")

    /** the emoji which can be combined with [first], or all emoji if [first] is null */
    fun partners(context: Context, first: String?): List<String> =
        index(context).let { if (first == null) it.allEmoji() else it.partners(first) }

    /** Returns null if there is no such combination. Blocks while downloading. */
    @Throws(IOException::class)
    fun get(context: Context, first: String, second: String): File? {
        val combination = index(context).find(first, second) ?: return null
        val file = File(directory(context), combination.fileName)
        if (file.isFile) {
            file.setLastModified(System.currentTimeMillis())
            return file
        }
        val sticker = StickerFactory.toSticker(StickerFactory.download(combination.url))
        directory(context).mkdirs()
        // write to a temporary file first, so parallel requests never see a partial sticker
        val temporary = File.createTempFile("download", ".tmp", directory(context))
        temporary.writeBytes(sticker)
        if (!temporary.renameTo(file)) {
            temporary.delete()
            throw IOException("cannot store sticker")
        }
        trim(context)
        return file
    }

    private fun trim(context: Context) {
        directory(context).listFiles()
            ?.filter { it.extension == "webp" }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(MAX_CACHED)
            ?.forEach { it.delete() }
    }

    fun clear(context: Context) {
        directory(context).listFiles()?.forEach { it.delete() }
    }
}
