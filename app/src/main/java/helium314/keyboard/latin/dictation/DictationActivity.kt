// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import helium314.keyboard.latin.R
import helium314.keyboard.latin.ai.AiRewriteActivity
import helium314.keyboard.latin.ai.AiRuntime
import helium314.keyboard.latin.emojikitchen.StickerSource
import helium314.keyboard.latin.panel.Kind
import helium314.keyboard.latin.panel.PanelButton
import helium314.keyboard.latin.panel.PanelColors
import helium314.keyboard.latin.panel.PanelSheet
import helium314.keyboard.latin.panel.PanelUi
import helium314.keyboard.latin.utils.Log
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Listens and writes down what was said, with a model on the phone. A panel at the bottom of the screen,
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

    private lateinit var ui: PanelUi
    private lateinit var mic: MicView
    private lateinit var wave: WaveView
    private lateinit var message: TextView
    private lateinit var time: TextView
    private lateinit var busy: ProgressBar
    private lateinit var download: PanelButton
    private lateinit var permission: PanelButton
    private lateinit var done: PanelButton
    private var listeningSince = 0L
    private val clock = object : Runnable {
        override fun run() {
            val seconds = (SystemClock.elapsedRealtime() - listeningSince) / 1000
            time.text = "%d:%02d".format(seconds / 60, seconds % 60)
            handler.postDelayed(this, 500)
        }
    }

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
        ui = PanelUi(this, PanelColors.of(intent))
        val colors = ui.colors
        val sheet = PanelSheet(this, ui) { close() }

        val x = ui.iconButton(R.drawable.ic_panel_close, getString(android.R.string.cancel)).apply {
            setOnClickListener { close() }
        }
        sheet.add(ui.header(getString(R.string.dictation_title), ui.badge(R.drawable.ic_panel_mic), x), 0)

        mic = MicView(ui)
        busy = ProgressBar(this).apply { indeterminateTintList = ColorStateList.valueOf(colors.accent) }
        wave = WaveView(ui).apply { id = R.id.dictation_level }
        message = ui.text("", 20f, bold = true).apply {
            id = R.id.dictation_message
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        time = ui.text("", 14f, colors.muted).apply { gravity = Gravity.CENTER }
        // scrolls if even so it does not fit, the buttons below stay where they are
        val state = ui.column().apply {
            fun add(view: View, below: Int, tall: Int = WRAP_CONTENT) =
                addView(view, ui.matchWidth().apply { height = tall; topMargin = ui.dp(below) })
            add(mic, 8)
            add(busy.apply { minimumHeight = ui.dp(72) }, 8, ui.dp(72))
            add(wave, 4)
            add(message, 12)
            add(time, 2)
        }
        sheet.add(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(state)
        }, 0, WRAP_CONTENT, 1f)

        download = ui.button(getString(R.string.dictation_download), R.drawable.ic_panel_download, Kind.PRIMARY, 52, 16f).apply {
            id = R.id.dictation_download
            setOnClickListener { openDownloader() }
        }
        permission = ui.button(getString(R.string.dictation_open_settings), R.drawable.ic_panel_tune, Kind.PRIMARY, 52, 16f).apply {
            id = R.id.dictation_permission
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
        }
        done = ui.button(getString(R.string.dictation_done), R.drawable.ic_panel_check, Kind.PRIMARY, 52, 16f).apply {
            id = R.id.dictation_done
            setOnClickListener { if (stage == Stage.LISTENING) recording?.set(true) else listen() }
        }
        val cancel = ui.button(getString(android.R.string.cancel), R.drawable.ic_panel_close, Kind.TONAL, 52, 16f).apply {
            id = R.id.dictation_cancel
            setOnClickListener { close() }
        }
        sheet.add(download, 16)
        sheet.add(permission, 16)
        sheet.add(ui.shareRow(cancel, done, gap = 10, weights = floatArrayOf(1f, 1.6f)), 16)
        sheet.add(ui.privacy(R.string.dictation_privacy).apply { id = R.id.dictation_privacy }, 8)
        setContentView(sheet.root)
    }

    private fun show(new: Stage) {
        val before = stage
        stage = new
        fun View.showIf(visible: Boolean) { visibility = if (visible) View.VISIBLE else View.GONE }
        message.setText(when (stage) {
            Stage.UNSUPPORTED -> R.string.dictation_not_supported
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
        // the explanations are longer than a few words
        message.textSize = if (stage == Stage.LISTENING || stage == Stage.TRANSCRIBING) 20f else 16f
        val listening = stage == Stage.LISTENING
        wave.showIf(listening)
        time.showIf(listening)
        handler.removeCallbacks(clock)
        if (listening) {
            if (before != Stage.LISTENING || listeningSince == 0L) {
                listeningSince = SystemClock.elapsedRealtime()
                wave.clear()
            }
            clock.run()
        }
        busy.showIf(stage == Stage.TRANSCRIBING || checking)
        mic.showIf(busy.visibility == View.GONE)
        mic.alpha = if (listening) 1f else 0.5f
        mic.level = 0f
        download.showIf(stage == Stage.NO_MODEL && !checking)
        permission.showIf(stage == Stage.NO_PERMISSION)
        done.showIf(stage == Stage.LISTENING || stage == Stage.NOTHING || stage == Stage.FAILED)
        ui.relabel(done, getString(if (listening) R.string.dictation_done else R.string.dictation_again),
            if (listening) R.drawable.ic_panel_check else R.drawable.ic_panel_redo, Kind.PRIMARY)
    }

    private fun percent(size: Long) = (size * 100 / SpeechModel.expected.size).toInt().coerceIn(0, 100)

    private fun listen() {
        recording?.set(true) // never two at once
        val stop = AtomicBoolean()
        recording = stop
        listeningSince = 0
        show(Stage.LISTENING)
        thread(name = "dictation") {
            var samples: FloatArray? = null
            var failed = false
            try {
                openMicrophone().use { source ->
                    samples = Recorder.record(source, stop) { loudness ->
                        // speech is around 0.1, show it large
                        handler.post {
                            if (recording !== stop) return@post
                            val level = (loudness * 5).coerceIn(0f, 1f)
                            mic.level = level
                            wave.push(level)
                        }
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
                .putExtra(AiRewriteActivity.EXTRA_DOWNLOAD_MODEL, "speech"))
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
        const val RESULT_INSERT = 1
        const val RESULT_TEXT = "result"
        /** version 1.5 of the helper, which can download the speech model */
        internal const val MIN_HELPER_VERSION = 6
        private const val POLL_MS = 1000L

        /** only changed by tests */
        internal var openMicrophone: () -> AudioSource = ::MicrophoneSource
    }
}
