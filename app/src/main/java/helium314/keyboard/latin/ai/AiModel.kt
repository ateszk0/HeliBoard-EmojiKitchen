// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.ai

import android.content.Context
import android.net.Uri
import helium314.keyboard.latin.R
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * The language model files of the writing assistant. The keyboard can't download anything: the helper app
 * writes the models of [Choice] through [ModelProvider], or the user picks a model file.
 *
 * Models are called by an id, [OWN] for the picked file and [Choice.id] for the others.
 */
object AiModel {
    /**
     * A model to download. The helper app has to agree on [id] and [size], see its DownloadModel.
     * The first one is the recommended one.
     */
    enum class Choice(
        val id: String,
        val title: String,
        val description: Int,
        val size: Long,
        val sha256: String,
        internal val fileName: String,
        internal val partialName: String,
    ) {
        /** Apache 2.0 license */
        QWEN_4B("llm", "Qwen3.5 4B", R.string.ai_model_qwen_4b, 2_740_937_888L,
            "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4", "model.gguf", "download.part"),
        /** Apache 2.0 license */
        QWEN_9B("qwen9b", "Qwen3.5 9B", R.string.ai_model_qwen_9b, 5_680_522_464L,
            "03b74727a860a56338e042c4420bb3f04b2fec5734175f4cb9fa853daf52b7e8", "qwen9b.gguf", "qwen9b.part"),
        /** by NVIDIA, OpenMDW 1.1 license */
        NEMOTRON("nemotron", "Nemotron 3.5 E4B", R.string.ai_model_nemotron, 5_162_292_576L,
            "5f0f982d11bc1408783d13e4440b06e6c1e989024ac26f9a2999cb4c496bedcc", "nemotron.gguf", "nemotron.part"),
        /** [QWEN_4B] with its refusals removed by the tool Heretic, Apache 2.0 license */
        QWEN_4B_OPEN("qwen4bopen", "Qwen3.5 4B uncensored", R.string.ai_model_qwen_4b_open, 2_707_515_008L,
            "a50ab7af6dabdb6b59b342c4aa89aaad4dc1b4d82bfc67286bb276a5c84f1018", "qwen4bopen.gguf", "qwen4bopen.part"),
        /** [QWEN_9B] with its refusals removed by the tool Heretic, Apache 2.0 license */
        QWEN_9B_OPEN("qwen9bopen", "Qwen3.5 9B uncensored", R.string.ai_model_qwen_9b_open, 5_527_953_952L,
            "8d463c63e2c8759ad263cba59f1fa7a0be9a7cacb59b0fd0a787b7daa31597ad", "qwen9bopen.gguf", "qwen9bopen.part");

        /** what a download has to be, only changed by tests */
        internal var expected = Expected(size, sha256)

        companion object {
            fun of(id: String?) = entries.firstOrNull { it.id == id }
        }
    }

    const val OWN = "own"

    class Expected(val size: Long, val sha256: String)

    // not part of backups, which have a size limit far below this
    private fun directory(context: Context) = File(context.noBackupFilesDir, "ai")
    fun downloaded(context: Context, choice: Choice) = File(directory(context), choice.fileName)
    fun imported(context: Context) = File(directory(context), "imported.gguf")
    fun partial(context: Context, choice: Choice) = File(directory(context), choice.partialName)
    private fun selection(context: Context) = File(directory(context), "selected")

    /** where the model [id] is, if it is there */
    fun file(context: Context, id: String): File =
        Choice.of(id)?.let { downloaded(context, it) } ?: imported(context)

    fun hasAny(context: Context) = imported(context).isFile || Choice.entries.any { downloaded(context, it).isFile }

    /** the id of the model to use: the selected one, which may still have to be downloaded, or one which is there */
    fun selected(context: Context): String {
        val stored = runCatching { selection(context).readText() }.getOrNull()
        Choice.of(stored)?.let { return it.id }
        // nothing selected yet, or the picked file, which wins over a downloaded one
        if (imported(context).isFile) return OWN
        return (Choice.entries.firstOrNull { downloaded(context, it).isFile } ?: Choice.QWEN_4B).id
    }

    fun select(context: Context, id: String) {
        directory(context).mkdirs()
        selection(context).writeText(id)
    }

    /** the file of the model to use, or null if that is not there */
    fun current(context: Context): File? = file(context, selected(context)).takeIf { it.isFile }

    fun preparePartial(context: Context, choice: Choice): File {
        directory(context).mkdirs()
        return partial(context, choice)
    }

    /**
     * Turns a complete download into the model. Returns false if the download is not complete or not exactly
     * the expected file, in the latter case it gets deleted. Blocks for a while, as it reads the whole file.
     */
    @Synchronized
    fun install(context: Context, choice: Choice): Boolean =
        install(partial(context, choice), downloaded(context, choice), choice.expected)

    /** [install] for any download which is stored as [partial] and becomes [target] */
    internal fun install(partial: File, target: File, expected: Expected): Boolean {
        if (!partial.isFile) return target.isFile
        if (partial.length() < expected.size) return false
        if (partial.length() > expected.size || partial.inputStream().use { sha256(it) } != expected.sha256) {
            partial.delete()
            return false
        }
        // the provider and the assistant's window are different processes, the other one may have been quicker
        return partial.renameTo(target) || target.isFile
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

    /**
     * Copies a model file picked by the user and selects it. Returns false if it is not a model in the GGUF
     * format.
     */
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
            if (!temporary.renameTo(imported(context))) return false
            select(context, OWN)
            return true
        } catch (e: IOException) {
            return false
        } catch (e: SecurityException) {
            return false
        } finally {
            temporary.delete()
        }
    }

    /** deletes the model [id] and its unfinished download, then another one which is there gets used */
    @Synchronized
    fun delete(context: Context, id: String) {
        file(context, id).delete()
        Choice.of(id)?.let { partial(context, it).delete() }
        selection(context).delete()
    }
}
