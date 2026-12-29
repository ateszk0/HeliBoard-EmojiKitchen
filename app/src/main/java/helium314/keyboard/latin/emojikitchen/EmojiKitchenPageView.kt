// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Parcelable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import helium314.keyboard.keyboard.KeyboardTypeface
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import java.util.concurrent.Future

/**
 * The Emoji Kitchen tab of the emoji palette: first an emoji is chosen, then one of its mixes.
 * Tapping a mix inserts it as a sticker.
 */
@SuppressLint("ViewConstructor") // only created in code
class EmojiKitchenPageView(context: Context, private val onInserted: Runnable) : LinearLayout(context) {
    private val textColor = Settings.getValues().mColors.get(ColorType.KEY_TEXT)
    private val backButton = text(22f)
    private val chosen = text(20f)
    private val title = text(14f)
    private val message = text(14f)
    private val grid = RecyclerView(context)
    private val gridLayout = GridLayoutManager(context, MIN_EMOJI_COLUMNS)
    private val adapter = ChoiceAdapter()

    private var kitchen: EmojiKitchenController? = null
    private var request = 0 // to discard lists which arrive too late
    private var gridWidth = 0
    private var firstStepChoices = emptyList<EmojiChoice>()
    private var firstStepPosition: Parcelable? = null

    init {
        // the pager only accepts pages of this size
        layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        orientation = VERTICAL

        backButton.text = "←"
        backButton.contentDescription = context.getString(R.string.emoji_kitchen_back)
        backButton.gravity = Gravity.CENTER
        backButton.background = ripple()
        backButton.setOnClickListener { showFirstStep() }
        chosen.gravity = Gravity.CENTER
        title.gravity = Gravity.CENTER_VERTICAL
        title.setPadding(dp(8), 0, dp(8), 0)
        val header = LinearLayout(context)
        header.addView(backButton, LayoutParams(dp(48), MATCH_PARENT))
        header.addView(chosen, LayoutParams(WRAP_CONTENT, MATCH_PARENT))
        header.addView(title, LayoutParams(0, MATCH_PARENT, 1f))
        addView(header, LayoutParams(MATCH_PARENT, dp(32)))

        grid.layoutManager = gridLayout
        grid.adapter = adapter
        grid.itemAnimator = null
        message.gravity = Gravity.CENTER
        message.setPadding(dp(16), 0, dp(16), 0)
        val content = FrameLayout(context)
        content.addView(grid, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        content.addView(message, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(content, LayoutParams(MATCH_PARENT, 0, 1f))
    }

    fun show(kitchen: EmojiKitchenController?) {
        this.kitchen = kitchen
        refresh()
    }

    fun showFirstStep() {
        val kitchen = kitchen ?: return
        kitchen.chosenEmoji = null
        refresh()
    }

    private fun choose(first: EmojiChoice) {
        val kitchen = kitchen ?: return
        firstStepPosition = gridLayout.onSaveInstanceState()
        kitchen.chosenEmoji = first
        refresh()
    }

    /** to be called when the page gets visible, as the text field may be a different one now */
    fun refresh() {
        val kitchen = kitchen ?: return
        val current = ++request
        val problem = kitchen.mixProblem()
        title.isVisible = problem == null
        if (problem != null) {
            backButton.isVisible = false
            chosen.isVisible = false
            showMessage(problem)
            return
        }
        val first = kitchen.chosenEmoji
        showHeader(first)
        if (adapter.isShowing(first)) {
            showGrid()
            return
        }
        if (first == null && firstStepChoices.isNotEmpty()) {
            showChoices(null, firstStepChoices)
            return
        }
        showMessage(R.string.emoji_kitchen_loading)
        kitchen.loadChoices(first) { choices ->
            if (current != request) return@loadChoices
            if (choices.isNullOrEmpty()) showMessage(R.string.emoji_kitchen_helper_failed)
            else showChoices(first, choices)
        }
    }

    private fun showChoices(first: EmojiChoice?, choices: List<EmojiChoice>) {
        adapter.submit(first, choices)
        showGrid()
        if (first == null) {
            firstStepChoices = choices
            firstStepPosition?.let { gridLayout.onRestoreInstanceState(it) }
            firstStepPosition = null
        } else {
            gridLayout.scrollToPosition(0)
        }
    }

    private fun showHeader(first: EmojiChoice?) {
        backButton.isVisible = first != null
        chosen.isVisible = first != null
        chosen.text = first?.emoji
        KeyboardTypeface.emojiTypeface()?.let { chosen.typeface = it }
        title.setText(if (first == null) R.string.emoji_kitchen_pick_first else R.string.emoji_kitchen_pick_mix)
    }

    private fun showMessage(text: Int) {
        message.setText(text)
        message.isVisible = true
        grid.isVisible = false
    }

    private fun showGrid() {
        message.isVisible = false
        grid.isVisible = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        if (width != gridWidth) {
            gridWidth = width
            adapter.updateColumns()
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun text(size: Float) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(textColor)
    }

    private fun ripple() = RippleDrawable(ColorStateList.valueOf(0x40808080), null, ColorDrawable(Color.WHITE))

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    /** shows either the emoji to choose from, or the mixes of the chosen one */
    private inner class ChoiceAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private var first: EmojiChoice? = null
        private var choices = emptyList<EmojiChoice>()
        private var cellSize = 0

        fun isShowing(first: EmojiChoice?) = first == this.first && choices.isNotEmpty()

        @SuppressLint("NotifyDataSetChanged") // everything changes
        fun submit(first: EmojiChoice?, choices: List<EmojiChoice>) {
            this.first = first
            this.choices = choices
            updateColumns()
            notifyDataSetChanged()
        }

        @SuppressLint("NotifyDataSetChanged")
        fun updateColumns() {
            if (gridWidth <= 0) return
            val columns = if (first == null) (gridWidth / dp(44)).coerceAtLeast(MIN_EMOJI_COLUMNS)
                else (gridWidth / dp(80)).coerceAtLeast(MIN_MIX_COLUMNS)
            val size = gridWidth / columns
            if (gridLayout.spanCount != columns) gridLayout.spanCount = columns
            if (cellSize != size) {
                cellSize = size
                notifyDataSetChanged()
            }
        }

        override fun getItemCount() = choices.size

        override fun getItemViewType(position: Int) = if (first == null) TYPE_EMOJI else TYPE_MIX

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            if (viewType == TYPE_EMOJI) EmojiHolder() else MixHolder()

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            holder.itemView.layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, cellSize)
            when (holder) {
                is EmojiHolder -> holder.bind(choices[position], cellSize)
                is MixHolder -> holder.bind(first ?: return, choices[position], cellSize)
            }
        }

        override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
            (holder as? MixHolder)?.cancel()
        }
    }

    private inner class EmojiHolder : RecyclerView.ViewHolder(TextView(context)) {
        private val view = itemView as TextView

        init {
            view.gravity = Gravity.CENTER
            view.setTextColor(textColor)
            view.background = ripple()
            KeyboardTypeface.emojiTypeface()?.let { view.typeface = it }
        }

        fun bind(choice: EmojiChoice, size: Int) {
            view.text = choice.emoji
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * 0.6f)
            view.setOnClickListener { choose(choice) }
        }
    }

    private inner class MixHolder : RecyclerView.ViewHolder(FrameLayout(context)) {
        private val placeholder = TextView(context) // the other emoji, shown until the picture is there
        private val picture = ImageView(context)
        private var pair: EmojiPair? = null
        private var loading: Future<*>? = null

        init {
            val view = itemView as FrameLayout
            placeholder.gravity = Gravity.CENTER
            placeholder.setTextColor(textColor)
            placeholder.alpha = 0.35f
            placeholder.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            KeyboardTypeface.emojiTypeface()?.let { placeholder.typeface = it }
            picture.scaleType = ImageView.ScaleType.FIT_CENTER
            picture.setPadding(dp(4), dp(4), dp(4), dp(4))
            view.addView(placeholder, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            view.addView(picture, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            view.foreground = ripple()
        }

        fun bind(first: EmojiChoice, second: EmojiChoice, size: Int) {
            cancel()
            val mix = EmojiPair(first.codepoints, second.codepoints)
            pair = mix
            picture.setImageDrawable(null)
            placeholder.text = second.emoji
            placeholder.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * 0.4f)
            placeholder.isVisible = true
            itemView.contentDescription =
                context.getString(R.string.emoji_kitchen_mix_description, first.emoji, second.emoji)
            itemView.setOnClickListener {
                kitchen?.insertMix(mix, itemView) {
                    // loading may have failed before
                    if (pair == mix && picture.drawable == null) load(mix)
                    onInserted.run()
                }
            }
            load(mix)
        }

        private fun load(mix: EmojiPair) {
            loading = kitchen?.loadPicture(mix) { bitmap ->
                if (pair != mix || bitmap == null) return@loadPicture
                picture.setImageBitmap(bitmap)
                placeholder.isVisible = false
            }
        }

        fun cancel() {
            loading?.cancel(false)
            loading = null
            pair = null
        }
    }

    private companion object {
        const val TYPE_EMOJI = 0
        const val TYPE_MIX = 1
        const val MIN_EMOJI_COLUMNS = 6
        const val MIN_MIX_COLUMNS = 4
    }
}
