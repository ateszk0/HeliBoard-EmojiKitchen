// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.text.format.Formatter
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import helium314.keyboard.emojikitchen.helper.ModelDownloadService.Stage

/** Starts and shows the download of a model of the keyboard, see [DownloadModel]. */
class ModelDownloadActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            show()
            handler.postDelayed(this, 500)
        }
    }

    private var model = DownloadModel.WRITING
    private lateinit var title: TextView
    private lateinit var explanation: TextView
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var button: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (16 * resources.displayMetrics.density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        fun text(value: CharSequence, size: Float) = TextView(this).apply {
            text = value
            textSize = size
            setPadding(0, 0, 0, padding)
        }.also { content.addView(it, MATCH_PARENT, WRAP_CONTENT) }

        title = text("", 22f)
        explanation = text("", 16f)
        status = text("", 16f).apply { id = R.id.model_status }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        content.addView(progress, MATCH_PARENT, WRAP_CONTENT)
        button = Button(this).apply {
            id = R.id.model_button
            setOnClickListener { onButton() }
        }
        content.addView(button, MATCH_PARENT, WRAP_CONTENT)

        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(content)
        })
        choose(intent)
    }

    // singleTop, so another model may be asked for while this is open
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        choose(intent)
        show()
    }

    private fun choose(intent: Intent) {
        model = DownloadModel.of(intent.getStringExtra(DownloadModel.EXTRA))
        title.setText(model.title)
        explanation.setText(model.explanation)
    }

    /** the state of the download of this model */
    private fun state() = ModelDownloadService.state.takeIf { it.model == model }
        ?: ModelDownloadService.State(Stage.IDLE, model = model)

    override fun onResume() {
        super.onResume()
        // an earlier result may be outdated, e.g. because the model was deleted
        if (state().stage == Stage.DONE && keyboardState()?.second != true)
            ModelDownloadService.state = ModelDownloadService.State(Stage.IDLE, model = model)
        refresh.run()
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    private fun running() = state().stage.let { it == Stage.DOWNLOADING || it == Stage.CHECKING }

    private fun otherRunning() = ModelDownloadService.state.let {
        it.model != model && (it.stage == Stage.DOWNLOADING || it.stage == Stage.CHECKING)
    }

    /** size of the unfinished download and whether the model is there, or null if the keyboard can't tell */
    private fun keyboardState(): Pair<Long, Boolean>? = runCatching {
        if (packageManager.checkSignatures(packageName, "helium314.keyboard.emojikitchen")
            != PackageManager.SIGNATURE_MATCH) return null
        val uri = android.net.Uri.parse("content://${ModelDownloadService.AUTHORITY}/state${model.path}")
        contentResolver.query(uri, null, null, null, null)?.use { if (it.moveToFirst()) it.getLong(0) to (it.getInt(1) != 0) else null }
    }.getOrNull()

    private fun show() {
        val state = state()
        val stored = if (running()) null else keyboardState()
        val installed = state.stage == Stage.DONE || stored?.second == true
        val bytes = when {
            installed -> model.size
            running() -> state.bytes
            else -> stored?.first ?: 0
        }
        val percent = (bytes * 100 / model.size).toInt().coerceIn(0, 100)
        progress.progress = percent
        status.text = when {
            installed -> getString(if (model == DownloadModel.SPEECH) R.string.speech_done else R.string.model_done)
            state.stage == Stage.CHECKING -> getString(R.string.model_checking)
            state.stage == Stage.DOWNLOADING -> getString(R.string.model_downloading, percent)
            stored == null -> getString(R.string.model_no_keyboard)
            otherRunning() -> getString(R.string.model_busy)
            state.stage == Stage.FAILED -> getString(R.string.model_failed, state.error)
            bytes > 0 -> getString(R.string.model_stopped, percent)
            else -> ""
        }
        button.isEnabled = (stored != null && !otherRunning()) || running() || installed
        button.setText(when {
            installed -> R.string.model_close
            running() -> R.string.model_stop
            bytes > 0 -> R.string.model_resume
            model == DownloadModel.SPEECH -> R.string.speech_start
            else -> R.string.model_start
        })
    }

    private fun onButton() {
        if (running()) {
            startService(Intent(this, ModelDownloadService::class.java).setAction(ModelDownloadService.ACTION_STOP))
            return
        }
        val stored = keyboardState() ?: return show()
        if (stored.second) {
            setResult(RESULT_OK)
            return finish()
        }
        // the model takes this much, leave some room
        val needed = model.size - stored.first + 200_000_000
        if (StatFs(filesDir.path).availableBytes < needed) {
            status.text = getString(R.string.model_no_space, Formatter.formatShortFileSize(this, needed))
            return
        }
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if (!connectivity.isActiveNetworkMetered) return start()
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.model_metered, Formatter.formatShortFileSize(this, model.size - stored.first)))
            .setPositiveButton(R.string.model_start) { _, _ -> start() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun start() {
        // the download shows its progress in a notification, which needs a permission
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        val intent = Intent(this, ModelDownloadService::class.java).putExtra(DownloadModel.EXTRA, model.id)
        ModelDownloadService.state = ModelDownloadService.State(Stage.DOWNLOADING, model = model)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)
        show()
    }
}
