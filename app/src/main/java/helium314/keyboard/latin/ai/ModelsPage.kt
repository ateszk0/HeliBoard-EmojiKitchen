// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.ai

import android.content.Context
import android.content.res.ColorStateList
import android.text.format.Formatter
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import helium314.keyboard.latin.R
import helium314.keyboard.latin.dictation.SpeechModel
import helium314.keyboard.latin.panel.Kind
import helium314.keyboard.latin.panel.PanelButton
import helium314.keyboard.latin.panel.PanelUi

/** The full screen list of the models on the phone, shown by [AiRewriteActivity] above the assistant. */
class ModelsPage(private val context: Context, private val ui: PanelUi, private val actions: Actions) {
    interface Actions {
        fun close()
        fun select(id: String)
        fun download(choice: AiModel.Choice)
        fun downloadSpeech()
        fun delete(id: String)
        fun import()
    }

    /** one model, with what can be done with it */
    private inner class Card(name: String, description: CharSequence?, private val icon: Int = 0) {
        val view = ui.column(8)
        val radio = RadioButton(context).apply {
            buttonTintList = ColorStateList.valueOf(ui.colors.accent)
            isClickable = false // the card is
            isFocusable = false
            minimumWidth = 0
            minWidth = 0
        }
        val title = ui.text(name, 15f, bold = true)
        val size = ui.text("", 12f, ui.colors.muted)
        val state = ui.text("", 12f, ui.colors.accent, true)
        val delete = ui.iconButton(R.drawable.ic_panel_trash, context.getString(R.string.ai_delete)).apply { id = R.id.ai_delete }
        val get = ui.button("", R.drawable.ic_panel_download, Kind.HIGH, 44, 13f).apply { id = R.id.ai_get }
        val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(ui.colors.accent)
            progressBackgroundTintList = ColorStateList.valueOf(ui.colors.high)
        }
        private val percent = ui.text("", 12f, ui.colors.muted)
        private val header = ui.row(12)
        /** below the bar of an unfinished download */
        private val footer = ui.row(8)

        init {
            val words = ui.column().apply {
                addView(title)
                if (description != null) addView(ui.text(description, 12f, ui.colors.muted))
                addView(size)
            }
            header.apply {
                minimumHeight = ui.dp(48)
                addView(if (icon == 0) radio else ui.badge(icon))
                addView(words, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(state)
                addView(delete)
                addView(get, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            }
            view.addView(header, ui.matchWidth())
            view.addView(bar, ui.matchWidth())
            footer.addView(percent, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            view.addView(footer, ui.matchWidth())
            view.setPadding(ui.dp(14), ui.dp(10), ui.dp(10), ui.dp(10))
        }

        /** [partial] is the downloaded part in percent, 0 if nothing is */
        fun show(there: Boolean, partial: Int, selected: Boolean, idle: Boolean, canGet: Boolean, growing: Boolean) {
            radio.isChecked = selected
            state.isVisible = there
            state.text = context.getString(R.string.ai_model_downloaded)
            val unfinished = !there && partial > 0
            // the delete button of an unfinished download goes below, the name keeps its room
            val home = if (unfinished) footer else header
            if (delete.parent !== home) {
                (delete.parent as ViewGroup).removeView(delete)
                home.addView(delete, if (unfinished) footer.childCount else header.indexOfChild(get))
            }
            delete.isVisible = unfinished || there && icon == 0
            delete.isEnabled = idle
            get.isVisible = !there && canGet
            get.isEnabled = idle
            ui.relabel(get, context.getString(when {
                growing -> R.string.ai_open
                partial > 0 -> R.string.ai_continue
                else -> R.string.ai_get
            }), R.drawable.ic_panel_download, Kind.HIGH)
            bar.isVisible = unfinished
            bar.progress = partial
            footer.isVisible = unfinished
            percent.text = context.getString(R.string.ai_downloading, partial)
            // an outline of the card's own color keeps the cards equally wide
            view.background = ui.ripple(ui.shape(ui.colors.surface, 20,
                if (selected) ui.colors.accent else ui.colors.surface), 20)
        }
    }

    private val cards = LinkedHashMap<String, Card>()
    private val speech: Card
    private val note: TextView
    private val import: PanelButton
    /** sizes of the unfinished downloads at the last [update], to see which are running */
    private val sizes = HashMap<String, Long>()
    private var supported = true

    val view: View

    init {
        val colors = ui.colors
        val back = ui.iconButton(R.drawable.ic_panel_back, context.getString(R.string.spoken_description_action_previous)).apply {
            id = R.id.ai_models_back
            setOnClickListener { actions.close() }
        }
        val list = ui.column(10)
        fun section(title: Int) = list.addView(ui.text(context.getString(title), 14f, colors.muted, true)
            .also { ui.markHeading(it) })
        section(R.string.ai_models_writing)
        for (choice in AiModel.Choice.entries) {
            val card = Card(choice.title, context.getString(choice.description))
            card.view.setOnClickListener { actions.select(choice.id) }
            card.get.setOnClickListener { actions.download(choice) }
            card.delete.setOnClickListener { actions.delete(choice.id) }
            cards[choice.id] = card
        }
        cards[AiModel.OWN] = Card(context.getString(R.string.ai_own_model), null).also { card ->
            card.view.setOnClickListener { actions.select(AiModel.OWN) }
            card.delete.setOnClickListener { actions.delete(AiModel.OWN) }
        }
        cards.forEach { (id, card) ->
            card.view.tag = id
            list.addView(card.view, ui.matchWidth())
        }
        section(R.string.ai_models_dictation)
        speech = Card(context.getString(R.string.ai_speech_name), null, R.drawable.ic_panel_mic)
        speech.view.tag = SPEECH
        speech.get.setOnClickListener { actions.downloadSpeech() }
        speech.delete.setOnClickListener {
            SpeechModel.partial(context).delete()
            speech.show(SpeechModel.file(context).isFile, 0, false, true, supported, false)
        }
        list.addView(speech.view, ui.matchWidth())

        note = ui.text("", 13f, colors.muted)
        import = ui.button(context.getString(R.string.ai_import), R.drawable.ic_panel_file, Kind.TONAL, 52).apply {
            id = R.id.ai_import
            setOnClickListener { actions.import() }
        }
        view = ui.column(10).apply {
            setBackgroundColor(colors.background)
            isClickable = true // nothing below gets touched
            addView(ui.header(context.getString(R.string.ai_models), back), ui.matchWidth())
            addView(ScrollView(context).apply {
                isVerticalScrollBarEnabled = false
                addView(list)
            }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(note, ui.matchWidth())
            addView(import, ui.matchWidth())
            addView(ui.privacy(R.string.ai_everything_local), ui.matchWidth())
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                view.setPadding(bars.left + ui.dp(16), bars.top + ui.dp(8), bars.right + ui.dp(16), bars.bottom + ui.dp(8))
                insets
            }
            setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8))
        }
    }

    /** [message] is about a running task on a model file, if any */
    fun update(supported: Boolean, selected: String, idle: Boolean, message: CharSequence?) {
        this.supported = supported
        for (choice in AiModel.Choice.entries) {
            val file = AiModel.downloaded(context, choice)
            val partial = AiModel.partial(context, choice).length()
            val card = cards.getValue(choice.id)
            card.show(file.isFile, percent(partial, choice.expected.size), selected == choice.id, idle, supported,
                growing(choice.id, partial))
            card.size.text = size(if (file.isFile) file.length() else choice.size)
        }
        val own = AiModel.imported(context)
        cards.getValue(AiModel.OWN).apply {
            view.isVisible = own.isFile
            show(own.isFile, 0, selected == AiModel.OWN, idle, false, false)
            size.text = size(own.length())
        }
        val partial = SpeechModel.partial(context).length()
        speech.show(SpeechModel.file(context).isFile, percent(partial, SpeechModel.expected.size), false, idle, supported,
            growing(SPEECH, partial))
        speech.size.text = context.getString(R.string.ai_speech_size, size(SpeechModel.expected.size))
        import.isVisible = supported
        import.isEnabled = idle
        note.text = message
        note.isVisible = !message.isNullOrEmpty()
    }

    private fun growing(id: String, size: Long): Boolean {
        val before = sizes.put(id, size) ?: return false
        return size > before
    }

    /** at least 1 once something is there, so that it can be continued and deleted */
    private fun percent(bytes: Long, of: Long) = (bytes * 100 / of).toInt().coerceIn(if (bytes > 0) 1 else 0, 100)

    private fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)

    companion object {
        /** tag of the card of the speech model */
        const val SPEECH = "speech"
    }
}
