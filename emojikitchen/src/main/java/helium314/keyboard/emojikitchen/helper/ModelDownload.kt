// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads the models of the keyboard (writing assistant and dictation), continuing where an earlier attempt
 * stopped. The keyboard checks the hash of the result, so it only uses exactly these files.
 */
object ModelDownload {
    /* all at a fixed revision, the sizes must match AiModel.Choice and SpeechModel of the keyboard */

    /** Qwen3.5 4B (Apache 2.0 license) as packaged by Unsloth */
    const val URL = "https://huggingface.co/unsloth/Qwen3.5-4B-GGUF/resolve/" +
            "e87f176479d0855a907a41277aca2f8ee7a09523/Qwen3.5-4B-Q4_K_M.gguf"
    const val SIZE = 2_740_937_888L
    /** Qwen3.5 9B (Apache 2.0 license) as packaged by Unsloth */
    const val QWEN_9B_URL = "https://huggingface.co/unsloth/Qwen3.5-9B-GGUF/resolve/" +
            "3885219b6810b007914f3a7950a8d1b469d598a5/Qwen3.5-9B-Q4_K_M.gguf"
    const val QWEN_9B_SIZE = 5_680_522_464L
    /** NVIDIA's Nemotron 3.5 Bolt E4B (OpenMDW 1.1 license) as packaged by bartowski */
    const val NEMOTRON_URL = "https://huggingface.co/bartowski/NVIDIA-Nemotron-3.5-Bolt-E4B-GGUF/resolve/" +
            "7a243bc11b80212594a71d2ecddde5798a43e265/NVIDIA-Nemotron-3.5-Bolt-E4B-Q4_K_M.gguf"
    const val NEMOTRON_SIZE = 5_162_292_576L
    /* uncensored: the Qwen3.5 models with their refusals removed by the tool Heretic (Apache 2.0 license) */
    /** tvall43's 4B, as packaged by mradermacher */
    const val QWEN_4B_OPEN_URL = "https://huggingface.co/mradermacher/Qwen3.5-4B-heretic-i1-GGUF/resolve/" +
            "66168b13d9596b428e6dc6249515f6ac17e4103d/Qwen3.5-4B-heretic.i1-Q4_K_M.gguf"
    const val QWEN_4B_OPEN_SIZE = 2_707_515_008L
    /** llmfan46's 9B */
    const val QWEN_9B_OPEN_URL = "https://huggingface.co/llmfan46/Qwen3.5-9B-Ultra-Uncensored-Heretic-GGUF/" +
            "resolve/521498ff5b8f128617a32ba0fe7e40f4cda9fc97/Qwen3.5-9B-Ultra-Uncensored-Heretic-Q4_K_M.gguf"
    const val QWEN_9B_OPEN_SIZE = 5_527_953_952L
    /** whisper base fine-tuned for Hungarian (MIT license) */
    const val SPEECH_URL = "https://huggingface.co/sarpba/whisper-base-hungarian-soup-GGML/resolve/" +
            "fa96ceba32cfbe38555c5c720ddcd40d31150ac3/ggml-whisper-base-hungarian-soup-q8_0.bin"
    const val SPEECH_SIZE = 81_768_585L

    private const val MAX_REDIRECTS = 5
    private const val TIMEOUT_MS = 30_000

    /**
     * Downloads the file at [address] with [size] bytes, of which [have] are already there. [open] returns
     * where to write, appending to what is there or starting over. Returns false if [cancelled].
     */
    fun download(
        address: String, size: Long, have: Long,
        open: (append: Boolean) -> OutputStream,
        progress: (Long) -> Unit,
        cancelled: () -> Boolean,
    ): Boolean {
        if (have == size) return true
        val from = if (have in 0 until size) have else 0
        var url = URL(address)
        var redirects = 0
        while (true) {
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false // the range has to be asked for again
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                connection.setRequestProperty("Accept-Encoding", "identity")
                if (from > 0) connection.setRequestProperty("Range", "bytes=$from-")
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location") ?: throw IOException("redirect to nowhere")
                    val next = URL(url, location)
                    if (url.protocol == "https" && next.protocol != "https") throw IOException("insecure redirect")
                    if (++redirects > MAX_REDIRECTS) throw IOException("too many redirects")
                    url = next
                    continue
                }
                val append = when {
                    code == HttpURLConnection.HTTP_PARTIAL && from > 0 -> {
                        if (connection.getHeaderField("Content-Range")?.startsWith("bytes $from-") != true)
                            throw IOException("wrong part of the file")
                        true
                    }
                    code == HttpURLConnection.HTTP_OK -> false
                    else -> throw IOException("HTTP $code")
                }
                var total = if (append) from else 0
                open(append).use { output ->
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            if (cancelled()) return false
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > size) throw IOException("the file is larger than expected")
                            output.write(buffer, 0, count)
                            progress(total)
                        }
                    }
                }
                if (total != size) throw IOException("the connection ended early")
                return true
            } finally {
                connection.disconnect()
            }
        }
    }
}
