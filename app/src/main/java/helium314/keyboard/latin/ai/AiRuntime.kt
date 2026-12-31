// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.ai

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.llm.LlamaEngine
import helium314.keyboard.llm.LlamaEngine.Message
import helium314.keyboard.llm.LlamaEngine.Status
import helium314.keyboard.llm.TextListener
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** A loaded model, see [LlamaEngine]. An interface so tests can do without the native code. */
interface TextModel : AutoCloseable {
    fun generate(messages: List<Message>, maxTokens: Int, listener: TextListener): Status
    fun cancel()
}

/**
 * Keeps the model loaded between requests and runs them one at a time on a background thread. Lives in the
 * process of the assistant window, so a model which needs too much memory can't take the keyboard with it.
 * Functions must be called on the UI thread, callbacks arrive there.
 */
object AiRuntime {
    private const val TAG = "AiRuntime"
    private const val CONTEXT_SIZE = 2048
    /** how long an unused model stays loaded, so the next request starts quickly */
    private const val KEEP_LOADED_MS = 2 * 60_000L

    interface Callbacks {
        /** the model is loaded, the answer will follow */
        fun onReady()
        /** [answer] so far */
        fun onText(answer: String)
        /** [status] is null if the model could not be loaded or crashed */
        fun onDone(status: Status?, answer: String)
    }

    private class Job { val cancelled = AtomicBoolean() }

    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var job: Job? = null
    @Volatile private var model: TextModel? = null // only changed on the worker thread
    private var modelFile: File? = null // only used on the worker thread
    private val release = Runnable { worker.execute(::close) }

    /** only changed by tests */
    internal var loader: (Context, File) -> TextModel? = ::load
    internal var isSupported: () -> Boolean = {
        // the native code needs Android 6, and a model of a few GB a 64 bit processor
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a")
    }

    fun generate(context: Context, file: File, messages: List<Message>, maxTokens: Int, callbacks: Callbacks) {
        cancel()
        handler.removeCallbacks(release)
        val app = context.applicationContext
        val current = Job()
        job = current
        fun post(action: () -> Unit) {
            handler.post { if (job === current) action() }
        }
        worker.execute {
            val answer = StringBuilder()
            val status = try {
                if (current.cancelled.get()) return@execute
                if (modelFile != file) close()
                val loaded = model ?: loader(app, file)?.also {
                    model = it
                    modelFile = file
                }
                if (current.cancelled.get()) Status.CANCELLED
                else {
                    if (loaded != null) post { callbacks.onReady() }
                    loaded?.generate(messages, maxTokens) { utf8 ->
                        answer.append(utf8.decodeToString())
                        val soFar = answer.toString()
                        post { callbacks.onText(soFar) }
                        !current.cancelled.get()
                    }
                }
            } catch (e: Throwable) { // also out of memory and missing native code
                Log.e(TAG, "model failed", e)
                close()
                null
            }
            val result = answer.toString().trim()
            post { callbacks.onDone(status, result) }
        }
    }

    /** stops the running request, its callbacks still get the result so far */
    fun stop() {
        job?.cancelled?.set(true)
        model?.cancel()
    }

    /** stops the running request, its callbacks are not called any more */
    fun cancel() {
        stop()
        job = null
    }

    /** to be called when nobody waits for an answer */
    fun releaseLater() {
        handler.removeCallbacks(release)
        handler.postDelayed(release, KEEP_LOADED_MS)
    }

    /** unloads the model, e.g. before its file gets deleted */
    fun releaseNow() {
        cancel()
        handler.removeCallbacks(release)
        worker.execute(::close)
    }

    private fun close() {
        val old = model
        model = null
        modelFile = null
        old?.close()
    }

    private fun load(context: Context, file: File): TextModel? {
        val memory = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        val threads = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 4)
        // repacked weights answer faster, but the whole model then stays in memory, which a big one must not
        val repack = memory.totalMem >= 10L * 1024 * 1024 * 1024 && file.length() <= memory.totalMem / 3
        val engine = LlamaEngine.load(context.applicationInfo.nativeLibraryDir, file.absolutePath, CONTEXT_SIZE,
            threads, repack) ?: return null
        return object : TextModel {
            override fun generate(messages: List<Message>, maxTokens: Int, listener: TextListener) =
                engine.generate(messages, maxTokens, listener)
            override fun cancel() = engine.cancel()
            override fun close() = engine.close()
        }
    }
}
