// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.llm

internal object WhisperNative {
    external fun load(modelPath: String): Long
    external fun transcribe(handle: Long, samples: FloatArray, language: String, threads: Int, audioContext: Int): ByteArray?
    external fun cancel(handle: Long)
    external fun free(handle: Long)
}

/**
 * A loaded speech recognition model (whisper.cpp). [transcribe] blocks and must not be called on the main thread.
 * [cancel] may be called from any thread, also while another one transcribes.
 */
class WhisperEngine private constructor(private var handle: Long) : AutoCloseable {
    private val transcribing = Any()

    /**
     * The words spoken in [samples] (16 kHz, mono), or null if it failed or was cancelled. [audioContext] limits
     * how much of the model's 30 seconds is computed, which is faster for short recordings, 0 for all of it.
     */
    fun transcribe(samples: FloatArray, language: String, threads: Int, audioContext: Int): String? =
        synchronized(transcribing) {
            check(handle != 0L) { "closed" }
            WhisperNative.transcribe(handle, samples, language, threads, audioContext)?.decodeToString()
        }

    @Synchronized
    fun cancel() {
        if (handle != 0L) WhisperNative.cancel(handle)
    }

    override fun close() {
        cancel()
        synchronized(transcribing) {
            synchronized(this) {
                if (handle != 0L) WhisperNative.free(handle)
                handle = 0
            }
        }
    }

    companion object {
        /** Loads the model at [modelPath]. Returns null if that fails. [libraryDir] is where the libraries are. */
        fun load(libraryDir: String, modelPath: String): WhisperEngine? {
            System.loadLibrary("llm_jni")
            LlamaNative.init(libraryDir)
            val handle = WhisperNative.load(modelPath)
            return if (handle == 0L) null else WhisperEngine(handle)
        }
    }
}
