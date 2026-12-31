// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.content.Context
import android.os.Handler
import android.os.Looper
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.llm.WhisperEngine
import java.io.File
import java.util.concurrent.Executors

/** A loaded speech model. An interface so tests can do without the native code. */
interface SpeechRecognition : AutoCloseable {
    /** the words in [samples], or null if it failed or was cancelled */
    fun transcribe(samples: FloatArray): String?
    fun cancel()
}

/**
 * Keeps the speech model loaded between recordings and runs it on a background thread. Lives in the process
 * of the dictation window. Functions must be called on the UI thread, callbacks arrive there.
 */
object SpeechRuntime {
    private const val TAG = "SpeechRuntime"
    private const val KEEP_LOADED_MS = 2 * 60_000L

    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var model: SpeechRecognition? = null // only changed on the worker thread
    private var request = 0
    private val release = Runnable { worker.execute(::close) }

    /** only changed by tests */
    internal var loader: (Context, File) -> SpeechRecognition? = ::load

    /** [done] gets the text, or null if it failed */
    fun transcribe(context: Context, file: File, samples: FloatArray, done: (String?) -> Unit) {
        handler.removeCallbacks(release)
        val app = context.applicationContext
        val current = ++request
        worker.execute {
            val text = try {
                val loaded = model ?: loader(app, file)?.also { model = it }
                loaded?.transcribe(samples)
            } catch (e: Throwable) { // also out of memory and missing native code
                Log.e(TAG, "recognition failed", e)
                close()
                null
            }
            handler.post { if (request == current) done(text) }
        }
    }

    /** stops a running request, its callback is not called */
    fun cancel() {
        ++request
        model?.cancel()
    }

    fun releaseLater() {
        handler.removeCallbacks(release)
        handler.postDelayed(release, KEEP_LOADED_MS)
    }

    fun releaseNow() {
        cancel()
        handler.removeCallbacks(release)
        worker.execute(::close)
    }

    private fun close() {
        val old = model
        model = null
        old?.close()
    }

    private fun load(context: Context, file: File): SpeechRecognition? {
        val engine = WhisperEngine.load(context.applicationInfo.nativeLibraryDir, file.absolutePath) ?: return null
        val threads = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 4)
        return object : SpeechRecognition {
            override fun transcribe(samples: FloatArray) =
                engine.transcribe(samples, "hu", threads, Recorder.audioContext(samples.size))
            override fun cancel() = engine.cancel()
            override fun close() = engine.close()
        }
    }
}
