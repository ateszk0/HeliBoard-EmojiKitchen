// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.ai

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * The language model files of the writing assistant. The keyboard can't download anything: the helper app
 * writes the default model through [ModelProvider], or the user picks a model file.
 */
object AiModel {
    /** Qwen3.5 4B, Apache 2.0 license. The helper app downloads it, see its ModelDownload. */
    const val SIZE = 2_740_937_888L
    const val SHA256 = "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4"

    class Expected(val size: Long, val sha256: String)

    /** only changed by tests */
    internal var expected = Expected(SIZE, SHA256)

    // not part of backups, which have a size limit far below this
    private fun directory(context: Context) = File(context.noBackupFilesDir, "ai")
    fun downloaded(context: Context) = File(directory(context), "model.gguf")
    fun imported(context: Context) = File(directory(context), "imported.gguf")
    fun partial(context: Context) = File(directory(context), "download.part")

    /** the model to use, a file picked by the user wins over the downloaded one */
    fun current(context: Context): File? =
        imported(context).takeIf { it.isFile } ?: downloaded(context).takeIf { it.isFile }

    fun preparePartial(context: Context): File {
        directory(context).mkdirs()
        return partial(context)
    }

    /**
     * Turns a complete download into the model. Returns false if the download is not complete or not exactly
     * the expected file, in the latter case it gets deleted. Blocks for a while, as it reads the whole file.
     */
    @Synchronized
    fun install(context: Context): Boolean = install(partial(context), downloaded(context), expected)

    /** [install] for any download which is stored as [partial] and becomes [target] */
    internal fun install(partial: File, target: File, expected: Expected): Boolean {
        if (!partial.isFile) return target.isFile
        if (partial.length() < expected.size) return false
        if (partial.length() > expected.size || partial.inputStream().use { sha256(it) } != expected.sha256) {
            partial.delete()
            return false
        }
        return partial.renameTo(target)
    }

    private fun sha256(stream: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Copies a model file picked by the user. Returns false if it is not a model in the GGUF format. */
    @Synchronized
    fun import(context: Context, source: Uri): Boolean {
        directory(context).mkdirs()
        val temporary = File(directory(context), "import.part")
        try {
            val input = context.contentResolver.openInputStream(source) ?: return false
            input.use { stream ->
                val magic = ByteArray(4)
                var read = 0
                while (read < magic.size) {
                    val count = stream.read(magic, read, magic.size - read)
                    if (count < 0) return false
                    read += count
                }
                if (!magic.contentEquals("GGUF".toByteArray())) return false
                temporary.outputStream().use {
                    it.write(magic)
                    stream.copyTo(it)
                }
            }
            return temporary.renameTo(imported(context))
        } catch (e: IOException) {
            return false
        } catch (e: SecurityException) {
            return false
        } finally {
            temporary.delete()
        }
    }

    @Synchronized
    fun delete(context: Context) {
        imported(context).delete()
        downloaded(context).delete()
        partial(context).delete()
    }
}
