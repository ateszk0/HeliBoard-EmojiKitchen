// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.ai

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.text.format.Formatter
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import helium314.keyboard.latin.R
import helium314.keyboard.latin.emojikitchen.StickerSource
import helium314.keyboard.llm.LlamaEngine.Status
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Rewrites or translates the text of a field with a language model running on the device, and hands the
 * result back to [AiWriter]. Runs in its own process, without the rest of the keyboard.
 */
class AiRewriteActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var text = ""
    private var textColor = Color.BLACK

    private var working = false // the model is answering
    private var fileTask = 0 // resource of the running task on the model file, 0 if none
    private var answer = ""
    private var status: Status? = null
    private var notice = 0 // resource of a message about the last thing which happened, 0 if none
    private val poll = Runnable { pollDownload() }

    private lateinit var message: TextView
    private lateinit var progress: ProgressBar
    private lateinit var result: TextView
    private lateinit var warning: TextView
    private lateinit var actions: LinearLayout
    private lateinit var chooser: Button
    private lateinit var download: Button
    private lateinit var import: Button
    private lateinit var delete: Button
    private lateinit var stop: Button
    private lateinit var copy: Button
    private lateinit var replace: Button

    private val downloader = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { update() }
    @SuppressLint("InvalidFragmentVersionForActivityResult") // about FragmentActivity, which this is not
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        AiRuntime.releaseNow()
        onModelFile(R.string.ai_importing) {
            if (AiModel.import(this, uri)) 0 else R.string.ai_import_failed
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        text = intent.getStringExtra(EXTRA_TEXT).orEmpty()
        enableEdgeToEdge()
        createViews()
        update()
    }

    override fun onResume() {
        super.onResume()
        pollDownload()
    }

    override fun onPause() {
        handler.removeCallbacks(poll)
        super.onPause()
    }

    override fun onStop() {
        AiRuntime.releaseLater()
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing) AiRuntime.cancel()
        handler.removeCallbacksAndMessages(null)
        worker.shutdown()
        super.onDestroy()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private fun createViews() {
        val background = intent.getIntExtra(EXTRA_BACKGROUND, Color.WHITE)
        textColor = intent.getIntExtra(EXTRA_TEXT_COLOR, Color.BLACK)

        fun label(id: Int, size: Float) = TextView(this).apply {
            this.id = id
            textSize = size
            setTextColor(textColor)
            setPadding(0, dp(4), 0, dp(4))
        }

        fun button(label: Int, id: Int, onClick: () -> Unit) = Button(this).apply {
            this.id = id
            setText(label)
            setOnClickListener { onClick() }
        }

        fun row(vararg views: View) = LinearLayout(this).apply {
            views.forEach { addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) }
        }

        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            val back = ImageButton(context).apply {
                setImageResource(R.drawable.ic_arrow_back)
                setColorFilter(textColor)
                val ripple = TypedValue()
                theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                setBackgroundResource(ripple.resourceId)
                contentDescription = getString(R.string.spoken_description_action_previous)
                setOnClickListener { finish() }
            }
            addView(back, dp(48), dp(48))
            addView(TextView(context).apply {
                setText(R.string.ai_writer)
                textSize = 18f
                setTextColor(textColor)
            })
        }

        val original = label(R.id.ai_original, 15f).apply {
            text = this@AiRewriteActivity.text
            alpha = 0.7f
            visibility = if (this@AiRewriteActivity.text.isEmpty()) View.GONE else View.VISIBLE
        }
        actions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            AiAction.entries.chunked(3).forEach { line ->
                addView(row(*line.map { action -> button(action.label, action.buttonId) { run(action) } }.toTypedArray()))
            }
        }
        message = label(R.id.ai_message, 14f)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(textColor)
        }
        result = label(R.id.ai_result, 18f).apply { setTextIsSelectable(true) }
        warning = label(R.id.ai_warning, 14f).apply { setTextColor(Color.rgb(0xd3, 0x2f, 0x2f)) }
        chooser = button(R.string.ai_choose_model, R.id.ai_model) { chooseModel() }.apply { isAllCaps = false }
        download = button(R.string.ai_choose_model, R.id.ai_download) { openDownloader() }
        import = button(R.string.ai_import, R.id.ai_import) {
            try {
                picker.launch(arrayOf("*/*"))
            } catch (e: ActivityNotFoundException) {
                notice = R.string.ai_import_failed
                update()
            }
        }
        delete = button(R.string.ai_delete, R.id.ai_delete) { confirmDelete() }
        stop = button(R.string.ai_stop, R.id.ai_stop) { AiRuntime.stop() }
        copy = button(android.R.string.copy, R.id.ai_copy) {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText(getString(R.string.ai_writer), answer))
            Toast.makeText(this, R.string.toast_msg_clipboard_copy, Toast.LENGTH_SHORT).show()
        }
        replace = button(R.string.ai_replace, R.id.ai_replace) { sendResult() }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(16))
            addView(label(R.id.ai_privacy, 12f).apply { setText(R.string.ai_privacy); alpha = 0.7f })
            addView(original)
            addView(actions, MATCH_PARENT, WRAP_CONTENT)
            addView(message)
            addView(progress, MATCH_PARENT, WRAP_CONTENT)
            addView(result, MATCH_PARENT, WRAP_CONTENT)
            addView(warning)
            addView(chooser, MATCH_PARENT, WRAP_CONTENT)
            addView(download, MATCH_PARENT, WRAP_CONTENT)
            addView(row(import, delete), MATCH_PARENT, WRAP_CONTENT)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(background)
            addView(header, MATCH_PARENT, WRAP_CONTENT)
            addView(ScrollView(context).apply { addView(content) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(row(stop, copy, replace), MATCH_PARENT, WRAP_CONTENT)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)
    }

    /** shows the state: which buttons work and what to do next */
    private fun update() {
        val supported = AiRuntime.isSupported()
        val selected = AiModel.selected(this)
        val choice = AiModel.Choice.of(selected) // null for the picked file
        val model = AiModel.current(this)
        val partial = choice?.let { AiModel.partial(this, it).length() } ?: 0
        val idle = !working && fileTask == 0
        fun View.showIf(show: Boolean) { visibility = if (show) View.VISIBLE else View.GONE }

        actions.showIf(supported && model != null && text.isNotEmpty())
        for (action in AiAction.entries)
            findViewById<Button>(action.buttonId).isEnabled = idle && text.length <= AiAction.MAX_CHARACTERS
        chooser.showIf(supported)
        chooser.isEnabled = idle
        chooser.text = getString(R.string.ai_model, name(selected), size(model?.length() ?: choice?.size ?: 0))
        download.showIf(supported && choice != null && model == null)
        download.isEnabled = idle
        if (choice != null)
            download.text = if (partial > 0) getString(R.string.ai_download_resume, percent(partial, choice))
                else getString(R.string.ai_download, size(choice.size))
        import.showIf(supported)
        import.isEnabled = idle
        delete.showIf(supported && (model != null || partial > 0))
        delete.isEnabled = idle
        progress.showIf(working || fileTask != 0)
        stop.showIf(working)
        result.showIf(answer.isNotEmpty())
        result.text = answer
        copy.isEnabled = !working && answer.isNotEmpty()
        replace.isEnabled = !working && status == Status.DONE && answer.isNotEmpty()

        message.text = when {
            !supported -> getString(R.string.ai_not_supported)
            fileTask != 0 -> getString(fileTask)
            notice != 0 -> getString(notice)
            model == null && partial > 0 -> getString(R.string.ai_downloading, percent(partial, choice!!))
            model == null && AiModel.hasAny(this) -> getString(R.string.ai_model_missing)
            model == null -> getString(R.string.ai_no_model)
            text.isEmpty() -> getString(R.string.ai_no_text)
            text.length > AiAction.MAX_CHARACTERS -> getString(R.string.ai_too_long, AiAction.MAX_CHARACTERS)
            status == Status.DONE -> getString(R.string.ai_check_result)
            else -> ""
        }
        message.showIf(message.text.isNotEmpty())
        val problem = when {
            working -> 0
            status == Status.CUT_OFF -> R.string.ai_cut_off
            status == Status.DONE && FactCheck.differs(text, answer) -> R.string.ai_differs
            else -> 0
        }
        warning.showIf(problem != 0)
        if (problem != 0) warning.setText(problem)
    }

    private fun percent(bytes: Long, choice: AiModel.Choice) =
        (bytes * 100 / choice.expected.size).toInt().coerceIn(0, 100)

    private fun name(id: String) = AiModel.Choice.of(id)?.title ?: getString(R.string.ai_own_model)

    private fun size(bytes: Long) = Formatter.formatShortFileSize(this, bytes)

    private fun chooseModel() {
        val ids = AiModel.Choice.entries.map { it.id } +
            listOfNotNull(AiModel.OWN.takeIf { AiModel.imported(this).isFile })
        val items = ids.map { id ->
            val choice = AiModel.Choice.of(id)
            val file = AiModel.file(this, id)
            val state = if (choice != null && file.isFile) " · " + getString(R.string.ai_model_downloaded) else ""
            val description = choice?.let { "\n" + getString(it.description) }.orEmpty()
            name(id) + " · " + size(if (file.isFile) file.length() else choice?.size ?: 0) + state + description
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.ai_choose_model)
            .setSingleChoiceItems(items.toTypedArray<CharSequence>(), ids.indexOf(AiModel.selected(this))) { dialog, which ->
                dialog.dismiss()
                switchTo(ids[which])
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun switchTo(id: String) {
        if (id == AiModel.selected(this)) return
        AiRuntime.releaseNow() // the next model needs the memory
        AiModel.select(this, id)
        answer = ""
        status = null
        notice = 0
        pollDownload()
    }

    private fun run(action: AiAction) {
        val selected = AiModel.selected(this)
        val model = AiModel.current(this) ?: return update()
        AiModel.select(this, selected) // stays with it, even if another one gets downloaded
        working = true
        answer = ""
        status = null
        notice = R.string.ai_loading
        update()
        AiRuntime.generate(this, model, action.messages(text), AiAction.maxTokens(text), object : AiRuntime.Callbacks {
            override fun onReady() {
                notice = R.string.ai_generating
                update()
            }

            override fun onText(answer: String) {
                this@AiRewriteActivity.answer = answer.trim()
                update()
            }

            override fun onDone(status: Status?, answer: String) {
                working = false
                this@AiRewriteActivity.status = status
                this@AiRewriteActivity.answer = answer
                notice = when (status) {
                    null, Status.FAILED -> R.string.ai_failed
                    Status.TOO_LONG -> R.string.ai_too_long_for_model
                    else -> 0
                }
                update()
            }
        })
    }

    private fun sendResult() {
        val receiver = IntentCompat.getParcelableExtra(intent, EXTRA_RECEIVER, ResultReceiver::class.java)
        receiver?.send(RESULT_REPLACE, Bundle().apply { putString(RESULT_TEXT, answer) })
        finish()
    }

    private fun openDownloader() {
        val choice = AiModel.Choice.of(AiModel.selected(this)) ?: return
        val problem = downloadProblem(this,
            if (choice == AiModel.Choice.QWEN_4B) MIN_HELPER_VERSION else CHOICES_HELPER_VERSION)
        if (problem != 0) {
            notice = problem
            return update()
        }
        notice = 0
        AiModel.select(this, choice.id)
        try {
            downloader.launch(Intent().setClassName(StickerSource.HELPER_PACKAGE, DOWNLOADER)
                .putExtra(EXTRA_DOWNLOAD_MODEL, choice.id))
        } catch (e: ActivityNotFoundException) {
            notice = R.string.emoji_kitchen_update_helper
            update()
        }
    }

    private fun confirmDelete() {
        val id = AiModel.selected(this)
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.ai_delete_question, name(id)))
            .setPositiveButton(R.string.delete) { _, _ ->
                AiRuntime.releaseNow()
                AiModel.delete(this, id)
                answer = ""
                status = null
                notice = 0
                update()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** runs [work] on the background thread, it returns a message to show or 0 */
    private fun onModelFile(running: Int, work: () -> Int) {
        fileTask = running
        notice = 0
        update()
        worker.execute {
            val outcome = runCatching(work).getOrDefault(R.string.ai_failed)
            handler.post {
                fileTask = 0
                notice = outcome
                update()
            }
        }
    }

    /** shows the progress of the helper app, and checks the file once it is complete */
    private fun pollDownload() {
        handler.removeCallbacks(poll)
        val choice = AiModel.Choice.of(AiModel.selected(this))
        if (choice == null || AiModel.downloaded(this, choice).isFile) return update()
        if (fileTask == 0 && AiModel.partial(this, choice).length() >= choice.expected.size) {
            onModelFile(R.string.ai_verifying) {
                if (AiModel.install(this, choice)) 0 else R.string.ai_download_broken
            }
        } else update()
        handler.postDelayed(poll, POLL_MS)
    }

    companion object {
        const val EXTRA_TEXT = "text"
        const val EXTRA_RECEIVER = "receiver"
        const val EXTRA_BACKGROUND = "background"
        const val EXTRA_TEXT_COLOR = "text_color"
        const val RESULT_REPLACE = 1
        const val RESULT_TEXT = "result"
        const val DOWNLOADER = "helium314.keyboard.emojikitchen.helper.ModelDownloadActivity"
        /** tells the helper which model to download */
        const val EXTRA_DOWNLOAD_MODEL = "model"
        /** version 1.4 of the helper, which can download the model */
        private const val MIN_HELPER_VERSION = 5
        /** version 1.6 of the helper, which can download the other models too */
        private const val CHOICES_HELPER_VERSION = 7
        private const val POLL_MS = 1000L

        /** resource describing why the helper app can't download a model, or 0 */
        @Suppress("DEPRECATION") // longVersionCode requires API 28
        fun downloadProblem(context: Context, minVersion: Int = MIN_HELPER_VERSION): Int {
            if (!StickerSource.isHelperAvailable(context)) return R.string.emoji_kitchen_no_helper
            val version = context.packageManager.getPackageInfo(StickerSource.HELPER_PACKAGE, 0).versionCode
            return if (version < minVersion) R.string.emoji_kitchen_update_helper else 0
        }
    }
}
