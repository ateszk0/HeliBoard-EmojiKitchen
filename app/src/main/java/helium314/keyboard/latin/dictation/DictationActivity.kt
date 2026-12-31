// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import helium314.keyboard.latin.R
import helium314.keyboard.latin.ai.AiRewriteActivity
import helium314.keyboard.latin.ai.AiRuntime
import helium314.keyboard.latin.emojikitchen.StickerSource
import helium314.keyboard.latin.utils.Log
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * Listens and writes down what was said, with a model on the phone. A small window at the bottom of the screen,
 * which gives the text back to the keyboard and closes.
 */
class DictationActivity : ComponentActivity() {
    private enum class Stage { UNSUPPORTED, NO_MODEL, NO_PERMISSION, LISTENING, TRANSCRIBING, NOTHING, FAILED }

    private val handler = Handler(Looper.getMainLooper())
    private val checker = Executors.newSingleThreadExecutor()
    private val poll = Runnable { pollDownload() }
    private var stage = Stage.LISTENING
    private var recording: AtomicBoolean? = null // set to stop it
    private var checking = false
    private var notice = 0

    private lateinit var message: TextView
    private lateinit var level: ProgressBar
    private lateinit var busy: ProgressBar
    private lateinit var download: Button
    private lateinit var permission: Button
    private lateinit var done: Button

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listen() else show(Stage.NO_PERMISSION)
    }
    private val downloader = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { pollDownload() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createViews()
        when {
            !AiRuntime.isSupported() -> show(Stage.UNSUPPORTED)
            !SpeechModel.file(this).isFile -> show(Stage.NO_MODEL)
            hasPermission() -> listen()
            else -> {
                show(Stage.NO_PERMISSION)
                permissionRequest.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (stage == Stage.NO_MODEL) pollDownload()
        // permission given in the system settings
        if (stage == Stage.NO_PERMISSION && hasPermission()) listen()
    }

    override fun onPause() {
        handler.removeCallbacks(poll)
        super.onPause()
    }

    override fun onStop() {
        SpeechRuntime.releaseLater()
        // nothing may be recorded or inserted while the user is elsewhere
        if (stage == Stage.LISTENING || stage == Stage.TRANSCRIBING) close()
        super.onStop()
    }

    override fun onDestroy() {
        recording?.set(true)
        handler.removeCallbacksAndMessages(null)
        checker.shutdown()
        super.onDestroy()
    }

    private fun close() {
        recording?.set(true)
        recording = null
        SpeechRuntime.cancel()
        finish()
    }

    private fun hasPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun createViews() {
        val background = intent.getIntExtra(EXTRA_BACKGROUND, Color.WHITE)
        val textColor = intent.getIntExtra(EXTRA_TEXT_COLOR, Color.BLACK)
        fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

        fun label(id: Int, size: Float) = TextView(this).apply {
            this.id = id
            textSize = size
            setTextColor(textColor)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(4))
        }

        fun button(label: Int, id: Int, onClick: () -> Unit) = Button(this).apply {
            this.id = id
            setText(label)
            setOnClickListener { onClick() }
        }

        message = label(R.id.dictation_message, 18f)
        level = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            id = R.id.dictation_level
            max = 100
            progressTintList = ColorStateList.valueOf(textColor)
        }
        busy = ProgressBar(this).apply { indeterminateTintList = ColorStateList.valueOf(textColor) }
        download = button(R.string.dictation_download, R.id.dictation_download) { openDownloader() }
        permission = button(R.string.dictation_open_settings, R.id.dictation_permission) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
        done = button(R.string.dictation_done, R.id.dictation_done) {
            if (stage == Stage.LISTENING) recording?.set(true) else listen()
        }
        val cancel = button(android.R.string.cancel, R.id.dictation_cancel) { close() }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
            addView(message, MATCH_PARENT, WRAP_CONTENT)
            addView(level, MATCH_PARENT, WRAP_CONTENT)
            addView(busy, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { gravity = Gravity.CENTER })
            addView(download, MATCH_PARENT, WRAP_CONTENT)
            addView(permission, MATCH_PARENT, WRAP_CONTENT)
            addView(label(R.id.dictation_privacy, 12f).apply { setText(R.string.dictation_privacy); alpha = 0.7f },
                MATCH_PARENT, WRAP_CONTENT)
            addView(LinearLayout(context).apply {
                addView(cancel, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(done, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }, MATCH_PARENT, WRAP_CONTENT)
        })
        window.setBackgroundDrawable(ColorDrawable(background))
        window.setLayout(MATCH_PARENT, WRAP_CONTENT)
        window.setGravity(Gravity.BOTTOM)
    }

    private fun show(new: Stage) {
        stage = new
        fun View.showIf(visible: Boolean) { visibility = if (visible) View.VISIBLE else View.GONE }
        message.setText(when (stage) {
            Stage.UNSUPPORTED -> R.string.ai_not_supported
            Stage.NO_MODEL -> if (checking) R.string.ai_verifying else R.string.dictation_no_model
            Stage.NO_PERMISSION -> R.string.dictation_no_permission
            Stage.LISTENING -> R.string.dictation_listening
            Stage.TRANSCRIBING -> R.string.dictation_transcribing
            Stage.NOTHING -> R.string.dictation_nothing
            Stage.FAILED -> R.string.dictation_failed
        })
        if (stage == Stage.NO_MODEL && !checking) {
            val partial = SpeechModel.partial(this).length()
            if (notice != 0) message.setText(notice)
            else if (partial > 0)
                message.text = getString(R.string.dictation_downloading, percent(partial))
        }
        level.showIf(stage == Stage.LISTENING)
        if (stage != Stage.LISTENING) level.progress = 0
        busy.showIf(stage == Stage.TRANSCRIBING || checking)
        download.showIf(stage == Stage.NO_MODEL && !checking)
        permission.showIf(stage == Stage.NO_PERMISSION)
        done.showIf(stage == Stage.LISTENING || stage == Stage.NOTHING || stage == Stage.FAILED)
        done.setText(if (stage == Stage.LISTENING) R.string.dictation_done else R.string.dictation_again)
    }

    private fun percent(size: Long) = (size * 100 / SpeechModel.expected.size).toInt().coerceIn(0, 100)

    private fun listen() {
        recording?.set(true) // never two at once
        val stop = AtomicBoolean()
        recording = stop
        show(Stage.LISTENING)
        thread(name = "dictation") {
            var samples: FloatArray? = null
            var failed = false
            try {
                openMicrophone().use { source ->
                    samples = Recorder.record(source, stop) { loudness ->
                        // speech is around 0.1, show it large
                        handler.post { if (recording === stop) level.progress = (loudness * 500).toInt() }
                    }
                }
            } catch (e: Exception) { // no microphone, or another app holds it
                Log.e(TAG, "recording failed", e)
                failed = true
            }
            handler.post {
                if (recording !== stop) return@post
                recording = null
                val recorded = samples
                when {
                    failed -> show(Stage.FAILED)
                    recorded == null -> show(Stage.NOTHING)
                    else -> transcribe(recorded)
                }
            }
        }
    }

    private fun transcribe(samples: FloatArray) {
        show(Stage.TRANSCRIBING)
        SpeechRuntime.transcribe(this, SpeechModel.file(this), samples) { text ->
            when {
                text == null -> show(Stage.FAILED)
                text.isBlank() -> show(Stage.NOTHING)
                else -> {
                    val receiver = IntentCompat.getParcelableExtra(intent, EXTRA_RECEIVER, ResultReceiver::class.java)
                    receiver?.send(RESULT_INSERT, Bundle().apply { putString(RESULT_TEXT, text.trim()) })
                    finish()
                }
            }
        }
    }

    private fun openDownloader() {
        notice = AiRewriteActivity.downloadProblem(this, MIN_HELPER_VERSION)
        if (notice != 0) return show(Stage.NO_MODEL)
        try {
            downloader.launch(Intent().setClassName(StickerSource.HELPER_PACKAGE, AiRewriteActivity.DOWNLOADER)
                .putExtra(EXTRA_DOWNLOAD_MODEL, "speech"))
        } catch (e: ActivityNotFoundException) {
            notice = R.string.emoji_kitchen_update_helper
            show(Stage.NO_MODEL)
        }
    }

    /** shows the progress of the helper app, and checks the file once it is complete */
    private fun pollDownload() {
        handler.removeCallbacks(poll)
        if (stage != Stage.NO_MODEL) return
        if (SpeechModel.file(this).isFile) {
            if (hasPermission()) return listen()
            show(Stage.NO_PERMISSION)
            return permissionRequest.launch(Manifest.permission.RECORD_AUDIO)
        }
        if (!checking && SpeechModel.partial(this).length() >= SpeechModel.expected.size) {
            checking = true
            checker.execute {
                val installed = runCatching { SpeechModel.install(this) }.getOrDefault(false)
                handler.post {
                    checking = false
                    notice = if (installed) 0 else R.string.ai_download_broken
                    pollDownload()
                }
            }
        }
        show(Stage.NO_MODEL)
        handler.postDelayed(poll, POLL_MS)
    }

    companion object {
        private const val TAG = "Dictation"
        const val EXTRA_RECEIVER = "receiver"
        const val EXTRA_BACKGROUND = "background"
        const val EXTRA_TEXT_COLOR = "text_color"
        /** tells the helper app which model to download */
        const val EXTRA_DOWNLOAD_MODEL = "model"
        const val RESULT_INSERT = 1
        const val RESULT_TEXT = "result"
        /** version 1.5 of the helper, which can download the speech model */
        private const val MIN_HELPER_VERSION = 6
        private const val POLL_MS = 1000L

        /** only changed by tests */
        internal var openMicrophone: () -> AudioSource = ::MicrophoneSource
    }
}
