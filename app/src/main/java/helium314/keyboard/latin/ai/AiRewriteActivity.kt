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
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.IntentCompat
import helium314.keyboard.latin.R
import helium314.keyboard.latin.dictation.DictationActivity
import helium314.keyboard.latin.dictation.SpeechModel
import helium314.keyboard.latin.emojikitchen.StickerSource
import helium314.keyboard.latin.panel.Kind
import helium314.keyboard.latin.panel.PanelButton
import helium314.keyboard.latin.panel.PanelColors
import helium314.keyboard.latin.panel.PanelSheet
import helium314.keyboard.latin.panel.PanelUi
import helium314.keyboard.llm.LlamaEngine.Message
import helium314.keyboard.llm.LlamaEngine.Status
import java.util.concurrent.Executors

/**
 * Rewrites or translates the text of a field with a language model running on the device, or does with it what
 * the user's own instruction says, and hands the result back to [AiWriter]. Runs in its own process, without the
 * rest of the keyboard.
 */
class AiRewriteActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var text = ""

    private var working = false // the model is answering
    private var fileTask = 0 // resource of the running task on a model file, 0 if none
    private var answer = ""
    private var status: Status? = null
    private var notice = 0 // resource of a message about the last thing which happened, 0 if none
    private var lastAction: AiAction? = null // only one of these two is set
    private var lastInstruction: String? = null
    private val poll = Runnable { pollDownload() }

    private lateinit var ui: PanelUi
    private lateinit var original: View
    private lateinit var actions: LinearLayout
    private lateinit var message: TextView
    private lateinit var progress: ProgressBar
    private lateinit var resultCard: LinearLayout
    private lateinit var result: TextView
    private lateinit var warning: TextView
    private lateinit var chooser: PanelButton
    private lateinit var download: PanelButton
    private lateinit var redo: PanelButton
    private lateinit var copy: PanelButton
    private lateinit var bottom: LinearLayout
    private lateinit var stop: PanelButton
    private lateinit var replace: PanelButton
    private lateinit var composer: LinearLayout
    private lateinit var recentScroll: HorizontalScrollView
    private lateinit var recent: LinearLayout
    private lateinit var own: EditText
    private lateinit var send: PanelButton
    private lateinit var models: ModelsPage

    private val closeModels = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = showModels(false)
    }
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
        ui = PanelUi(this, PanelColors.of(intent))
        createViews()
        onBackPressedDispatcher.addCallback(this, closeModels)
        fillRecent()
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

    private fun createViews() {
        val colors = ui.colors
        // a tap outside only closes the window while there is nothing to lose
        val sheet = PanelSheet(this, ui) { if (!working && answer.isEmpty() && own.text.isBlank()) finish() }
        sheet.root.isFocusableInTouchMode = true // takes the focus which the own instruction gives up

        chooser = ui.iconButton(R.drawable.ic_panel_tune, getString(R.string.ai_choose_model), Kind.TONAL).apply {
            id = R.id.ai_model
            setOnClickListener { showModels(true) }
        }
        val close = ui.iconButton(R.drawable.ic_panel_close, getString(R.string.dialog_close)).apply {
            setOnClickListener { finish() }
        }
        sheet.add(ui.header(getString(R.string.ai_writer), ui.badge(R.drawable.ic_panel_spark), chooser, close), 0)

        original = ui.column(2).apply {
            background = ui.shape(colors.surface, 16)
            setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
            addView(ui.text(getString(R.string.ai_your_text), 12f, colors.muted))
            addView(ui.text(this@AiRewriteActivity.text, 15f).apply {
                id = R.id.ai_original
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
            })
        }

        actions = ui.column(8).apply {
            AiAction.entries.chunked(3).forEach { line ->
                val tiles = line.map { action ->
                    ui.tile(getString(action.label), getString(action.hint), action.icon, false).apply {
                        id = action.buttonId
                        minimumHeight = ui.dp(92)
                        minHeight = ui.dp(92)
                        setOnClickListener { run(action) }
                    }
                }
                addView(ui.shareRow(*tiles.toTypedArray()).apply { gravity = Gravity.FILL_VERTICAL }, ui.matchWidth())
            }
        }

        message = ui.text("", 13f, colors.muted).apply { id = R.id.ai_message }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(colors.accent)
        }

        redo = ui.iconButton(R.drawable.ic_panel_redo, getString(R.string.ai_again)).apply {
            id = R.id.ai_redo
            setOnClickListener { lastInstruction?.let { runOwn(it) } ?: lastAction?.let { run(it) } }
        }
        copy = ui.iconButton(R.drawable.ic_panel_copy, getString(android.R.string.copy)).apply {
            id = R.id.ai_copy
            setOnClickListener {
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText(getString(R.string.ai_writer), answer))
                Toast.makeText(this@AiRewriteActivity, R.string.toast_msg_clipboard_copy, Toast.LENGTH_SHORT).show()
            }
        }
        result = ui.text("", 18f).apply {
            id = R.id.ai_result
            setTextIsSelectable(true)
            setLineSpacing(0f, 1.25f)
        }
        warning = ui.text("", 14f, if (colors.dark) Color.rgb(0xff, 0xb4, 0xab) else Color.rgb(0xb3, 0x26, 0x1e), true)
            .apply { id = R.id.ai_warning }
        resultCard = ui.column(8).apply {
            background = ui.shape(Color.TRANSPARENT, 20, colors.high, 1)
            setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(14))
            addView(ui.row().apply {
                addView(ui.text(getString(R.string.ai_result_title), 13f, colors.accent, true),
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(redo)
                addView(copy)
            }, ui.matchWidth())
            addView(result, ui.matchWidth())
            addView(warning, ui.matchWidth())
        }

        download = ui.button("", R.drawable.ic_panel_download, Kind.PRIMARY, 52, 16f).apply {
            id = R.id.ai_download
            setOnClickListener { AiModel.Choice.of(AiModel.selected(context))?.let { downloadModel(it) } }
        }

        val content = ui.column(10).apply {
            addView(original, ui.matchWidth())
            addView(actions, ui.matchWidth())
            addView(message, ui.matchWidth())
            addView(progress, ui.matchWidth())
            addView(resultCard, ui.matchWidth())
            addView(download, ui.matchWidth())
        }
        sheet.add(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(content)
        }, weight = 1f)

        composer = createComposer()
        sheet.add(composer, 10)

        stop = ui.button(getString(R.string.ai_stop), R.drawable.ic_panel_close, Kind.TONAL, 52, 16f).apply {
            id = R.id.ai_stop
            setOnClickListener { AiRuntime.stop() }
        }
        replace = ui.button(getString(R.string.ai_replace), R.drawable.ic_panel_check, Kind.PRIMARY, 52, 16f).apply {
            id = R.id.ai_replace
            setOnClickListener { sendResult() }
        }
        bottom = ui.shareRow(stop, replace, gap = 10)
        sheet.add(bottom)

        models = ModelsPage(this, ui, object : ModelsPage.Actions {
            override fun close() = showModels(false)
            override fun select(id: String) = switchTo(id)
            override fun download(choice: AiModel.Choice) {
                switchTo(choice.id)
                downloadModel(choice)
            }
            override fun downloadSpeech() = downloadSpeechModel()
            override fun delete(id: String) = confirmDelete(id)
            override fun import() {
                try {
                    picker.launch(arrayOf("*/*"))
                } catch (e: ActivityNotFoundException) {
                    notice = R.string.ai_import_failed
                    update()
                }
            }
        })
        models.view.visibility = View.GONE
        sheet.root.addView(models.view, MATCH_PARENT, MATCH_PARENT)
        setContentView(sheet.root)
    }

    /** where the user types an own instruction, below the last used ones */
    private fun createComposer(): LinearLayout {
        val colors = ui.colors
        recent = ui.row(8).apply { id = R.id.ai_recent }
        recentScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(recent)
        }
        own = EditText(this).apply {
            id = R.id.ai_own
            background = null
            setTextColor(colors.text)
            setHintTextColor(colors.muted)
            setHint(R.string.ai_own_hint)
            textSize = 15f
            filters = arrayOf(InputFilter.LengthFilter(OwnPrompt.MAX_CHARACTERS))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            privateImeOptions = OwnPrompt.FIELD
            // the instruction may take more than one line, and the key still sends it
            setHorizontallyScrolling(false)
            maxLines = 3
            setPadding(ui.dp(16), ui.dp(12), ui.dp(8), ui.dp(12))
            setOnEditorActionListener { _, _, _ ->
                sendOwn()
                true
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable) { send.isEnabled = canSend() }
            })
        }
        send = ui.iconButton(R.drawable.ic_panel_send, getString(R.string.ai_own_send), Kind.PRIMARY, 44).apply {
            id = R.id.ai_send
            setOnClickListener { sendOwn() }
        }
        val field = ui.row().apply {
            background = ui.shape(colors.surface, 26)
            addView(own, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(send, LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)).apply { marginEnd = ui.dp(4) })
        }
        return ui.column(8).apply {
            addView(recentScroll, ui.matchWidth())
            addView(field, ui.matchWidth())
        }
    }

    /** a button for each of the last used instructions, a long press removes one */
    private fun fillRecent() {
        recent.removeAllViews()
        for (instruction in OwnPrompt.recent(this)) {
            val chip = ui.button(instruction.replace('\n', ' '), 0, Kind.TONAL, 36, 13f).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = ui.dp(220)
                setPadding(ui.dp(14), 0, ui.dp(14), 0)
                setOnClickListener {
                    own.setText(instruction)
                    sendOwn()
                }
                setOnLongClickListener {
                    OwnPrompt.forget(context, instruction)
                    Toast.makeText(context, R.string.ai_own_forgotten, Toast.LENGTH_SHORT).show()
                    fillRecent()
                    update()
                    true
                }
            }
            recent.addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, ui.dp(36)))
        }
    }

    private fun canSend() = !working && fileTask == 0 && text.length <= AiAction.MAX_CHARACTERS
        && own.text.isNotBlank()

    private fun sendOwn() {
        if (canSend()) runOwn(own.text.toString().trim())
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(own.windowToken, 0)
        own.clearFocus()
    }

    private fun showModels(show: Boolean) {
        if (show) hideKeyboard()
        models.view.visibility = if (show) View.VISIBLE else View.GONE
        closeModels.isEnabled = show
        pollDownload()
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

        original.showIf(text.isNotEmpty())
        actions.showIf(supported && model != null && text.isNotEmpty())
        composer.showIf(supported && model != null)
        // the answer needs the room, the last instructions come back with the next request
        recentScroll.showIf(recent.childCount > 0 && !working && answer.isEmpty())
        for (i in 0 until recent.childCount)
            recent.getChildAt(i).isEnabled = idle && text.length <= AiAction.MAX_CHARACTERS
        send.isEnabled = canSend()
        for (action in AiAction.entries) {
            val tile = findViewById<PanelButton>(action.buttonId)
            tile.isEnabled = idle && text.length <= AiAction.MAX_CHARACTERS
            ui.restyleTile(tile, getString(action.label), getString(action.hint), action.icon, action == lastAction)
        }
        chooser.showIf(supported)
        chooser.isEnabled = idle
        chooser.contentDescription = getString(R.string.ai_model, name(selected), size(model?.length() ?: choice?.size ?: 0))
        download.showIf(supported && choice != null && model == null)
        download.isEnabled = idle
        if (choice != null)
            ui.relabel(download, if (partial > 0) getString(R.string.ai_download_resume, percent(partial, choice))
                else getString(R.string.ai_download, size(choice.size)), R.drawable.ic_panel_download, Kind.PRIMARY)
        progress.showIf(working || fileTask != 0)
        stop.showIf(working)
        resultCard.showIf(answer.isNotEmpty())
        result.text = answer
        redo.isEnabled = idle && (lastAction != null || lastInstruction != null)
        copy.isEnabled = !working && answer.isNotEmpty()
        replace.showIf(!working && answer.isNotEmpty())
        replace.isEnabled = !working && status == Status.DONE && answer.isNotEmpty()
        ui.relabel(replace, getString(if (text.isEmpty()) R.string.ai_insert else R.string.ai_replace),
            R.drawable.ic_panel_check, Kind.PRIMARY)
        bottom.showIf(working || answer.isNotEmpty())

        message.text = when {
            !supported -> getString(R.string.ai_not_supported)
            fileTask != 0 -> getString(fileTask)
            notice != 0 -> getString(notice)
            model == null && partial > 0 -> getString(R.string.ai_downloading, percent(partial, choice!!))
            model == null && AiModel.hasAny(this) -> getString(R.string.ai_model_missing)
            model == null -> getString(R.string.ai_no_model)
            text.length > AiAction.MAX_CHARACTERS -> getString(R.string.ai_too_long, AiAction.MAX_CHARACTERS)
            status == Status.DONE -> getString(R.string.ai_check_result)
            answer.isNotEmpty() -> ""
            text.isEmpty() -> getString(R.string.ai_no_text)
            else -> getString(R.string.ai_privacy)
        }
        message.showIf(message.text.isNotEmpty())
        val problem = when {
            working -> 0
            status == Status.CUT_OFF -> R.string.ai_cut_off
            // an own instruction may ask for any change, so only the rewrites and translations are checked
            status == Status.DONE && lastAction != null && FactCheck.differs(text, answer) -> R.string.ai_differs
            else -> 0
        }
        warning.showIf(problem != 0)
        if (problem != 0) warning.setText(problem)

        models.update(supported, selected, idle, message.text.takeIf { fileTask != 0 || notice != 0 })
    }

    private fun percent(bytes: Long, choice: AiModel.Choice) =
        (bytes * 100 / choice.expected.size).toInt().coerceIn(0, 100)

    private fun name(id: String) = AiModel.Choice.of(id)?.title ?: getString(R.string.ai_own_model)

    private fun size(bytes: Long) = Formatter.formatShortFileSize(this, bytes)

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
        lastAction = action
        lastInstruction = null
        generate(action.messages(text), AiAction.maxTokens(text))
    }

    private fun runOwn(instruction: String) {
        OwnPrompt.remember(this, instruction)
        fillRecent()
        lastAction = null
        lastInstruction = instruction
        generate(OwnPrompt.messages(instruction, text), OwnPrompt.maxTokens(text))
    }

    private fun generate(messages: List<Message>, maxTokens: Int) {
        val selected = AiModel.selected(this)
        val model = AiModel.current(this) ?: return update()
        AiModel.select(this, selected) // stays with it, even if another one gets downloaded
        hideKeyboard() // of the own instruction, the answer needs the room
        working = true
        answer = ""
        status = null
        notice = R.string.ai_loading
        update()
        AiRuntime.generate(this, model, messages, maxTokens, object : AiRuntime.Callbacks {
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

    private fun downloadModel(choice: AiModel.Choice) {
        val problem = downloadProblem(this, when (choice) {
            AiModel.Choice.QWEN_4B -> MIN_HELPER_VERSION
            AiModel.Choice.QWEN_9B, AiModel.Choice.NEMOTRON -> CHOICES_HELPER_VERSION
            AiModel.Choice.QWEN_4B_OPEN, AiModel.Choice.QWEN_9B_OPEN -> OPEN_HELPER_VERSION
        })
        if (problem != 0) {
            notice = problem
            return update()
        }
        notice = 0
        AiModel.select(this, choice.id)
        launchDownloader(choice.id)
    }

    private fun downloadSpeechModel() {
        val problem = downloadProblem(this, DictationActivity.MIN_HELPER_VERSION)
        notice = problem
        if (problem == 0) launchDownloader("speech") else update()
    }

    private fun launchDownloader(model: String) {
        try {
            downloader.launch(ui.colors.putIn(Intent().setClassName(StickerSource.HELPER_PACKAGE, DOWNLOADER))
                .putExtra(EXTRA_DOWNLOAD_MODEL, model))
        } catch (e: ActivityNotFoundException) {
            notice = R.string.emoji_kitchen_update_helper
            update()
        }
    }

    private fun confirmDelete(id: String) {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.ai_delete_question, name(id)))
            .setPositiveButton(R.string.delete) { _, _ ->
                AiRuntime.releaseNow()
                val selected = AiModel.selected(this)
                AiModel.delete(this, id)
                if (id != selected) AiModel.select(this, selected)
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

    /** shows the progress of the helper app, and checks a file once it is complete */
    private fun pollDownload() {
        handler.removeCallbacks(poll)
        val selected = AiModel.Choice.of(AiModel.selected(this))
        val complete = AiModel.Choice.entries.firstOrNull {
            !AiModel.downloaded(this, it).isFile && AiModel.partial(this, it).length() >= it.expected.size
        }
        val speechComplete = !SpeechModel.file(this).isFile && SpeechModel.partial(this).length() >= SpeechModel.expected.size
        if (fileTask == 0 && complete != null) {
            onModelFile(R.string.ai_verifying) {
                if (AiModel.install(this, complete)) 0 else R.string.ai_download_broken
            }
        } else if (fileTask == 0 && speechComplete) {
            onModelFile(R.string.ai_verifying) {
                if (SpeechModel.install(this)) 0 else R.string.ai_download_broken
            }
        } else update()
        val waiting = models.view.visibility == View.VISIBLE
            || selected != null && !AiModel.downloaded(this, selected).isFile
        if (waiting) handler.postDelayed(poll, POLL_MS)
    }

    companion object {
        const val EXTRA_TEXT = "text"
        const val EXTRA_RECEIVER = "receiver"
        const val RESULT_REPLACE = 1
        const val RESULT_TEXT = "result"
        const val DOWNLOADER = "helium314.keyboard.emojikitchen.helper.ModelDownloadActivity"
        /** tells the helper which model to download */
        const val EXTRA_DOWNLOAD_MODEL = "model"
        /** version 1.4 of the helper, which can download the model */
        private const val MIN_HELPER_VERSION = 5
        /** version 1.6 of the helper, which can download the other models too */
        private const val CHOICES_HELPER_VERSION = 7
        /** version 1.8 of the helper, which can download the uncensored models */
        private const val OPEN_HELPER_VERSION = 9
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
