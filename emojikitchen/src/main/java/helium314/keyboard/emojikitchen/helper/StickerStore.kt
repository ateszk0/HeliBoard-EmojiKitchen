// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * Creates stickers and thumbnails on demand. Downloads and results are kept, so every combination is
 * downloaded only once, and a sticker for a thumbnail shown before needs no further download.
 */
object StickerStore {
    private const val MAX_STICKERS = 300
    private const val MAX_SOURCES = 1500 // about 27 MB, more than two emoji with all their mixes
    private const val MAX_THUMBNAILS = 6000 // about 40 MB
    private const val TRIM_INTERVAL = 100
    private var index: CombinationIndex? = null
    private val writes = HashMap<String, Int>()

    @Synchronized
    private fun index(context: Context) = index
        ?: context.assets.open("combinations.bin").use { CombinationIndex.read(it) }.also { index = it }

    fun directory(context: Context) = File(context.cacheDir, "sticker")
    private fun sources(context: Context) = File(context.cacheDir, "source")
    private fun thumbnails(context: Context) = File(context.cacheDir, "thumbnail")

    /** the emoji which can be combined with [first], or all emoji if [first] is null */
    fun partners(context: Context, first: String?): List<String> =
        index(context).let { if (first == null) it.allEmoji() else it.partners(first) }

    /** Returns null if there is no such combination. Blocks while downloading. */
    @Throws(IOException::class)
    fun get(context: Context, first: String, second: String): File? {
        val combination = index(context).find(first, second) ?: return null
        return cached(directory(context), combination.fileName, MAX_STICKERS) {
            StickerFactory.toSticker(source(context, combination))
        }
    }

    /** like [get], but a small picture for choosing */
    @Throws(IOException::class)
    fun thumbnail(context: Context, first: String, second: String): File? {
        val combination = index(context).find(first, second) ?: return null
        return cached(thumbnails(context), "${combination.name}.webp", MAX_THUMBNAILS) {
            StickerFactory.toThumbnail(source(context, combination))
        }
    }

    private fun source(context: Context, combination: CombinationIndex.Combination) =
        cached(sources(context), "${combination.name}.png", MAX_SOURCES) {
            StickerFactory.download(combination.url)
        }.readBytes()

    /** the file of that [name] in [directory], made with [create] if there is none yet */
    private fun cached(directory: File, name: String, max: Int, create: () -> ByteArray): File {
        val file = File(directory, name)
        if (file.isFile) {
            file.setLastModified(System.currentTimeMillis())
            return file
        }
        val content = create()
        directory.mkdirs()
        // write to a temporary file first, so parallel requests never see a partial file
        val temporary = File.createTempFile("download", ".tmp", directory)
        temporary.writeBytes(content)
        if (!temporary.renameTo(file)) {
            temporary.delete()
            throw IOException("cannot store $name")
        }
        trim(directory, max)
        return file
    }

    /** removes the files unused for the longest time, looking at all of them only every now and then */
    @Synchronized
    private fun trim(directory: File, max: Int) {
        val count = writes[directory.name] ?: 0
        writes[directory.name] = count + 1
        if (count % TRIM_INTERVAL != 0) return
        val files = directory.listFiles()?.filter { it.extension != "tmp" } ?: return
        if (files.size <= max) return
        files.map { it to it.lastModified() } // the time is read once, as it may change while sorting
            .sortedByDescending { it.second }
            .drop(max)
            .forEach { it.first.delete() }
    }

    fun clear(context: Context) {
        listOf(directory(context), sources(context), thumbnails(context))
            .forEach { directory -> directory.listFiles()?.forEach { it.delete() } }
    }
}
