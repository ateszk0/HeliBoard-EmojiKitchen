// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.content.Context
import helium314.keyboard.latin.ai.AiModel
import java.io.File

/**
 * The speech recognition model of dictation: whisper base fine-tuned for Hungarian, MIT license
 * (huggingface.co/sarpba/whisper-base-hungarian-soup). The helper app downloads it, see its ModelDownload.
 */
object SpeechModel {
    const val SIZE = 81_768_585L
    const val SHA256 = "2ef0e3e02c4b68077518a77985348d4e0367ec97fd182b0a5fa213fe4efba778"

    /** only changed by tests */
    internal var expected = AiModel.Expected(SIZE, SHA256)

    private fun directory(context: Context) = File(context.noBackupFilesDir, "ai")
    fun file(context: Context) = File(directory(context), "speech.bin")
    fun partial(context: Context) = File(directory(context), "speech.part")

    fun preparePartial(context: Context): File {
        directory(context).mkdirs()
        return partial(context)
    }

    @Synchronized
    fun install(context: Context): Boolean = AiModel.install(partial(context), file(context), expected)

    @Synchronized
    fun delete(context: Context) {
        file(context).delete()
        partial(context).delete()
    }
}
