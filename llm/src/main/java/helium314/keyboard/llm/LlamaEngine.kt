// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.llm

/** Receives an answer piece by piece. Return false to stop. Called on the thread which generates. */
fun interface TextListener {
    fun onText(utf8: ByteArray): Boolean
}

internal object LlamaNative {
    external fun init(libraryDir: String)
    external fun load(modelPath: String, contextSize: Int, threads: Int, repack: Boolean): Long
    external fun generate(
        handle: Long, roles: Array<ByteArray>, contents: Array<ByteArray>, maxTokens: Int, listener: TextListener
    ): Int
    external fun cancel(handle: Long)
    external fun free(handle: Long)
}

/**
 * A loaded language model. [generate] blocks and must not be called on the main thread.
 * [cancel] may be called from any thread, also while another one generates.
 */
class LlamaEngine private constructor(private var handle: Long) : AutoCloseable {
    // the order matches the status codes in llm_jni.cpp
    enum class Status { DONE, CANCELLED, TOO_LONG, FAILED, CUT_OFF }

    class Message(val role: String, val content: String)

    private val generating = Any()

    fun generate(messages: List<Message>, maxTokens: Int, listener: TextListener): Status = synchronized(generating) {
        check(handle != 0L) { "closed" }
        val roles = Array(messages.size) { messages[it].role.encodeToByteArray() }
        val contents = Array(messages.size) { messages[it].content.encodeToByteArray() }
        Status.entries[LlamaNative.generate(handle, roles, contents, maxTokens, listener)]
    }

    // close() runs on the same thread as whoever owns the engine, so the handle can't vanish here
    @Synchronized
    fun cancel() {
        if (handle != 0L) LlamaNative.cancel(handle)
    }

    override fun close() {
        cancel()
        synchronized(generating) {
            synchronized(this) {
                if (handle != 0L) LlamaNative.free(handle)
                handle = 0
            }
        }
    }

    companion object {
        /**
         * Loads the model at [modelPath], which takes a while. Returns null if that fails.
         * [libraryDir] is where the app's native libraries are, [repack] trades memory for speed.
         */
        fun load(libraryDir: String, modelPath: String, contextSize: Int, threads: Int, repack: Boolean): LlamaEngine? {
            System.loadLibrary("llm_jni")
            LlamaNative.init(libraryDir)
            val handle = LlamaNative.load(modelPath, contextSize, threads, repack)
            return if (handle == 0L) null else LlamaEngine(handle)
        }
    }
}
