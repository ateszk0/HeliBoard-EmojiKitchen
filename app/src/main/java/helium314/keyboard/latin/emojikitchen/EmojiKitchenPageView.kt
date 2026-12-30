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
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.children
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import helium314.keyboard.keyboard.KeyboardTypeface
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import java.util.concurrent.Future
import kotlin.math.abs

/**
 * The Emoji Kitchen tab of the emoji palette: first an emoji is chosen, then one of its mixes.
 * Tapping a mix inserts it as a sticker, holding it makes it a favorite. Favorite and recent mixes are
 * offered above the first emoji, and a random mix is one tap away.
 */
@SuppressLint("ViewConstructor") // only created in code
class EmojiKitchenPageView(context: Context, private val onInserted: Runnable) : LinearLayout(context) {
    private val textColor = Settings.getValues().mColors.get(ColorType.KEY_TEXT)
    private val backButton = button("←", R.string.emoji_kitchen_back) { goBack() }
    private val chosen = text(20f)
    private val title = text(14f)
    private val viewButton = button("", R.string.emoji_kitchen_show_emoji) { switchView() }
    private val diceButton = button("🎲", R.string.emoji_kitchen_random) { rollDice() }
    private val message = text(14f)
    private val grid = RecyclerView(context)
    private val gridLayout = GridLayoutManager(context, MIN_EMOJI_COLUMNS)
    private val adapter = ChoiceAdapter()

    // a single mix, large
    private val preview = LinearLayout(context)
    private val previewPicture = ImageView(context)
    private val againButton = text(15f)
    private val favoriteButton = text(15f)

    private var kitchen: EmojiKitchenController? = null
    private var request = 0 // to discard lists which arrive too late
    private var gridWidth = 0
    private var firstStepChoices = emptyList<EmojiChoice>()
    private var firstStepPosition: Parcelable? = null
    private var mixes: Pair<EmojiChoice, List<EmojiChoice>>? = null // of the emoji chosen last
    private var favorites = emptySet<EmojiPair>()
    private var previewPair: EmojiPair? = null
    private var previewFailed = false
    private var previewLoading: Future<*>? = null

    init {
        // the pager only accepts pages of this size
        layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        orientation = VERTICAL

        chosen.gravity = Gravity.CENTER
        title.gravity = Gravity.CENTER_VERTICAL
        title.setPadding(dp(8), 0, dp(8), 0)
        title.maxLines = 2
        val header = LinearLayout(context)
        header.addView(backButton, LayoutParams(dp(44), MATCH_PARENT))
        header.addView(chosen, LayoutParams(WRAP_CONTENT, MATCH_PARENT))
        header.addView(title, LayoutParams(0, MATCH_PARENT, 1f))
        header.addView(viewButton, LayoutParams(dp(44), MATCH_PARENT))
        header.addView(diceButton, LayoutParams(dp(44), MATCH_PARENT))
        addView(header, LayoutParams(MATCH_PARENT, dp(36)))

        grid.layoutManager = gridLayout
        grid.adapter = adapter
        grid.itemAnimator = null
        gridLayout.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) =
                if (adapter.getItemViewType(position) == TYPE_SAVED) gridLayout.spanCount else 1
        }

        previewPicture.scaleType = ImageView.ScaleType.FIT_CENTER
        previewPicture.contentDescription = context.getString(R.string.emoji_kitchen_insert)
        previewPicture.setOnClickListener { view -> previewPair?.let { send(it, view) } }
        previewPicture.setOnLongClickListener { view ->
            previewPair?.let { toggleFavorite(it, view) }
            true
        }
        againButton.setText(R.string.emoji_kitchen_again)
        againButton.setOnClickListener { rollDice() }
        favoriteButton.setOnClickListener { view -> previewPair?.let { toggleFavorite(it, view) } }
        val previewButtons = LinearLayout(context)
        previewButtons.gravity = Gravity.CENTER
        listOf(againButton, favoriteButton).forEach {
            it.gravity = Gravity.CENTER
            it.background = ripple()
            it.setPadding(dp(16), 0, dp(16), 0)
            previewButtons.addView(it, LayoutParams(WRAP_CONTENT, MATCH_PARENT))
        }
        preview.orientation = VERTICAL
        preview.addView(previewPicture, LayoutParams(MATCH_PARENT, 0, 1f))
        preview.addView(previewButtons, LayoutParams(MATCH_PARENT, dp(40)))
        preview.isVisible = false

        message.gravity = Gravity.CENTER
        message.setPadding(dp(16), 0, dp(16), 0)
        val content = FrameLayout(context)
        content.addView(grid, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        content.addView(preview, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        content.addView(message, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(content, LayoutParams(MATCH_PARENT, 0, 1f))
    }

    fun show(kitchen: EmojiKitchenController?) {
        this.kitchen = kitchen
        kitchen?.thumbnails?.listener = ::onThumbnail
        refresh()
    }

    // the controller lives longer than this view, so it must not keep it while it is off screen
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        kitchen?.thumbnails?.listener = ::onThumbnail
        updateMixCells { it.showPicture() }
        updateTitle()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        kitchen?.thumbnails?.listener = null
    }

    fun showFirstStep() {
        val kitchen = kitchen ?: return
        kitchen.chosenEmoji = null
        previewPair = null
        refresh()
    }

    private fun goBack() {
        if (previewPair == null) return showFirstStep()
        previewPair = null // back to where the preview was opened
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
        if (problem != null) {
            kitchen.thumbnails.preload(emptyList())
            previewPair = null
            listOf(backButton, chosen, title, viewButton, diceButton, preview).forEach { it.isVisible = false }
            showMessage(problem)
            return
        }
        favorites = kitchen.favorites().toSet()
        val first = kitchen.chosenEmoji
        val byEmoji = first != null && kitchen.chooseByEmoji
        val known = if (first == null) firstStepChoices else mixes?.takeIf { it.first == first }?.second.orEmpty()
        // nothing to load ahead on the first step, or while the list of mixes is not there yet
        if (first == null || known.isEmpty()) kitchen.thumbnails.preload(emptyList())
        updateHeader()
        if (adapter.isShowing(first, byEmoji)) {
            adapter.updateSaved()
            if (first != null) preload(first, known)
            updateMixCells { it.showPicture(); it.showFavorite() } // both may have changed while away
            showContent()
        } else if (known.isNotEmpty()) {
            showChoices(first, known)
        } else {
            showMessage(R.string.emoji_kitchen_loading)
            kitchen.loadChoices(first) { choices ->
                if (current != request) return@loadChoices
                if (choices.isNullOrEmpty()) showMessage(R.string.emoji_kitchen_helper_failed)
                else showChoices(first, choices)
            }
        }
    }

    private fun showChoices(first: EmojiChoice?, choices: List<EmojiChoice>) {
        val byEmoji = first != null && kitchen?.chooseByEmoji == true
        val sameMixes = first != null && adapter.first == first
        val position = gridLayout.findFirstVisibleItemPosition()
        if (first == null) firstStepChoices = choices
        else mixes = first to choices
        adapter.submit(first, byEmoji, choices)
        if (first == null) {
            firstStepPosition?.let { gridLayout.onRestoreInstanceState(it) }
            firstStepPosition = null
        } else {
            preload(first, choices)
            // when switching between pictures and emoji, stay at the same place
            gridLayout.scrollToPositionWithOffset(if (sameMixes && position > 0) position else 0, 0)
        }
        showContent()
        updateHeader()
    }

    private fun preload(first: EmojiChoice, choices: List<EmojiChoice>) {
        kitchen?.thumbnails?.preload(choices.map { EmojiPair(first.codepoints, it.codepoints) })
        updateTitle()
    }

    private fun updateHeader() {
        val first = kitchen?.chosenEmoji
        val pair = previewPair
        backButton.isVisible = first != null || pair != null
        chosen.text = if (pair != null) EmojiCatalog.toEmoji(pair.first) + EmojiCatalog.toEmoji(pair.second)
            else first?.emoji
        chosen.isVisible = first != null || pair != null
        KeyboardTypeface.emojiTypeface()?.let { chosen.typeface = it }
        val byEmoji = kitchen?.chooseByEmoji == true
        viewButton.text = if (byEmoji) "🖼️" else "😀"
        viewButton.contentDescription = context.getString(
            if (byEmoji) R.string.emoji_kitchen_show_pictures else R.string.emoji_kitchen_show_emoji)
        viewButton.isVisible = first != null && pair == null
        diceButton.isVisible = pair == null
        title.isVisible = true
        updateTitle()
    }

    private fun updateTitle() {
        val kitchen = kitchen ?: return
        val thumbnails = kitchen.thumbnails
        title.text = when {
            previewPair != null -> context.getString(
                if (previewFailed) R.string.emoji_kitchen_download_failed else R.string.emoji_kitchen_tap_to_send)
            kitchen.chosenEmoji == null -> context.getString(R.string.emoji_kitchen_pick_first)
            thumbnails.givenUp -> context.getString(R.string.emoji_kitchen_incomplete)
            thumbnails.done < thumbnails.total -> context.getString(
                R.string.emoji_kitchen_loading_progress, thumbnails.done, thumbnails.total)
            else -> context.getString(R.string.emoji_kitchen_pick_mix)
        }
    }

    private fun showMessage(text: Int) {
        message.setText(text)
        message.isVisible = true
        grid.isVisible = false
        preview.isVisible = false
    }

    /** the grid, or the preview over it */
    private fun showContent() {
        message.isVisible = false
        grid.isInvisible = previewPair != null // invisible keeps its scroll position
        preview.isVisible = previewPair != null
    }

    private fun switchView() {
        val kitchen = kitchen ?: return
        kitchen.chooseByEmoji = !kitchen.chooseByEmoji
        refresh()
    }

    /** a random mix, of the chosen emoji if there is one */
    private fun rollDice() {
        val kitchen = kitchen ?: return
        val first = kitchen.chosenEmoji
        if (first != null) {
            val second = mixes?.takeIf { it.first == first }?.second?.randomOrNull() ?: return
            showPreview(EmojiPair(first.codepoints, second.codepoints))
            return
        }
        val randomFirst = firstStepChoices.randomOrNull() ?: return
        val current = ++request
        kitchen.loadChoices(randomFirst) { choices ->
            if (current != request) return@loadChoices
            val second = choices?.randomOrNull() ?: return@loadChoices
            showPreview(EmojiPair(randomFirst.codepoints, second.codepoints))
        }
    }

    private fun showPreview(pair: EmojiPair) {
        val kitchen = kitchen ?: return
        previewPair = pair
        previewFailed = false
        previewPicture.setImageBitmap(kitchen.thumbnails.get(pair)) // until the large one is there
        updateFavoriteButton()
        updateHeader()
        showContent()
        previewLoading?.cancel(false)
        previewLoading = kitchen.loadSticker(pair) { bitmap ->
            if (previewPair != pair) return@loadSticker
            if (bitmap != null) previewPicture.setImageBitmap(bitmap)
            previewFailed = bitmap == null
            updateTitle()
        }
    }

    private fun updateFavoriteButton() {
        favoriteButton.setText(if (previewPair in favorites) R.string.emoji_kitchen_remove_favorite
            else R.string.emoji_kitchen_add_favorite)
    }

    private fun send(pair: EmojiPair, view: View) {
        kitchen?.insertMix(pair, view) {
            if (kitchen?.chosenEmoji == null) adapter.updateSaved()
            onInserted.run()
        }
    }

    private fun toggleFavorite(pair: EmojiPair, view: View) {
        val kitchen = kitchen ?: return
        kitchen.toggleFavorite(pair, view)
        favorites = kitchen.favorites().toSet()
        updateFavoriteButton()
        if (kitchen.chosenEmoji == null) adapter.updateSaved()
        else updateMixCells { it.showFavorite() }
    }

    private fun onThumbnail(pair: EmojiPair) {
        updateMixCells { if (it.pair == pair) it.showPicture() }
        updateTitle()
    }

    /** the mixes on screen, in the grid and in the row of saved ones */
    private fun updateMixCells(update: (MixHolder) -> Unit) {
        fun RecyclerView.update() {
            children.forEach { child ->
                when (val holder = getChildViewHolder(child)) {
                    is MixHolder -> update(holder)
                    is SavedHolder -> holder.row.update()
                }
            }
        }
        grid.update()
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

    private fun button(label: String, description: Int, action: () -> Unit) = text(20f).apply {
        text = label
        contentDescription = context.getString(description)
        gravity = Gravity.CENTER
        background = ripple()
        setOnClickListener { action() }
    }

    private fun ripple() = RippleDrawable(ColorStateList.valueOf(0x40808080), null, ColorDrawable(Color.WHITE))

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    /** shows either the emoji to choose from, or the mixes of the chosen one */
    private inner class ChoiceAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var first: EmojiChoice? = null
            private set
        private var byEmoji = false
        private var choices = emptyList<EmojiChoice>()
        private var saved = emptyList<EmojiPair>() // in a row above the first emoji
        private var cellSize = 0

        private val rowCount get() = if (saved.isEmpty()) 0 else 1

        fun isShowing(first: EmojiChoice?, byEmoji: Boolean) =
            first == this.first && byEmoji == this.byEmoji && choices.isNotEmpty()

        @SuppressLint("NotifyDataSetChanged") // everything changes
        fun submit(first: EmojiChoice?, byEmoji: Boolean, choices: List<EmojiChoice>) {
            this.first = first
            this.byEmoji = byEmoji
            this.choices = choices
            saved = if (first == null) kitchen?.savedMixes().orEmpty() else emptyList()
            updateColumns()
            notifyDataSetChanged()
        }

        @SuppressLint("NotifyDataSetChanged")
        fun updateSaved() {
            if (first != null) return
            saved = kitchen?.savedMixes().orEmpty()
            notifyDataSetChanged()
        }

        @SuppressLint("NotifyDataSetChanged")
        fun updateColumns() {
            if (gridWidth <= 0) return
            val columns = if (first == null || byEmoji) (gridWidth / dp(44)).coerceAtLeast(MIN_EMOJI_COLUMNS)
                else (gridWidth / dp(80)).coerceAtLeast(MIN_MIX_COLUMNS)
            val size = gridWidth / columns
            if (gridLayout.spanCount != columns) gridLayout.spanCount = columns
            if (cellSize != size) {
                cellSize = size
                notifyDataSetChanged()
            }
        }

        override fun getItemCount() = rowCount + choices.size

        override fun getItemViewType(position: Int) = when {
            position < rowCount -> TYPE_SAVED
            first == null || byEmoji -> TYPE_EMOJI
            else -> TYPE_MIX
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = when (viewType) {
            TYPE_SAVED -> SavedHolder()
            TYPE_EMOJI -> EmojiHolder()
            else -> MixHolder()
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            holder.itemView.layoutParams =
                RecyclerView.LayoutParams(MATCH_PARENT, if (holder is SavedHolder) dp(68) else cellSize)
            val choice = choices.getOrNull(position - rowCount)
            val chosenFirst = first
            when (holder) {
                is SavedHolder -> holder.bind(saved)
                is EmojiHolder -> holder.bind(chosenFirst, choice ?: return, cellSize)
                is MixHolder -> {
                    if (chosenFirst == null || choice == null) return
                    holder.bind(EmojiPair(chosenFirst.codepoints, choice.codepoints), choice.emoji, cellSize * 0.4f,
                        context.getString(R.string.emoji_kitchen_mix_description, chosenFirst.emoji, choice.emoji))
                }
            }
        }

        override fun onViewAttachedToWindow(holder: RecyclerView.ViewHolder) {
            (holder as? MixHolder)?.showPicture() // it may have been loaded while off screen
        }
    }

    /** an emoji to choose, as first or second one */
    private inner class EmojiHolder : RecyclerView.ViewHolder(TextView(context)) {
        private val view = itemView as TextView

        init {
            view.gravity = Gravity.CENTER
            view.setTextColor(textColor)
            view.background = ripple()
            KeyboardTypeface.emojiTypeface()?.let { view.typeface = it }
        }

        fun bind(first: EmojiChoice?, choice: EmojiChoice, size: Int) {
            view.text = choice.emoji
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * 0.6f)
            if (first == null) {
                view.setOnClickListener { choose(choice) }
                view.setOnLongClickListener(null)
                view.isLongClickable = false
            } else {
                val pair = EmojiPair(first.codepoints, choice.codepoints)
                view.setOnClickListener { showPreview(pair) }
                view.setOnLongClickListener {
                    toggleFavorite(pair, it)
                    true
                }
            }
        }
    }

    private inner class MixHolder : RecyclerView.ViewHolder(FrameLayout(context)) {
        private val placeholder = TextView(context) // the emoji, shown until the picture is there
        private val picture = ImageView(context)
        private val star = text(12f)
        var pair: EmojiPair? = null
            private set

        init {
            val view = itemView as FrameLayout
            placeholder.gravity = Gravity.CENTER
            placeholder.setTextColor(textColor)
            placeholder.alpha = 0.35f
            placeholder.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            KeyboardTypeface.emojiTypeface()?.let { placeholder.typeface = it }
            picture.scaleType = ImageView.ScaleType.FIT_CENTER
            picture.setPadding(dp(4), dp(4), dp(4), dp(4))
            star.text = "★"
            view.addView(placeholder, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            view.addView(picture, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            view.addView(star, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END))
            view.foreground = ripple()
        }

        fun bind(mix: EmojiPair, emoji: String, textSize: Float, description: String) {
            pair = mix
            picture.setImageDrawable(null)
            placeholder.text = emoji
            placeholder.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize)
            placeholder.isVisible = true
            itemView.contentDescription = description
            itemView.setOnClickListener { send(mix, it) }
            itemView.setOnLongClickListener {
                toggleFavorite(mix, it)
                true
            }
            showFavorite()
            showPicture()
            if (picture.drawable == null) kitchen?.thumbnails?.prioritize(mix)
        }

        fun showPicture() {
            val bitmap = pair?.let { kitchen?.thumbnails?.get(it) } ?: return
            picture.setImageBitmap(bitmap)
            placeholder.isVisible = false
        }

        fun showFavorite() {
            star.isVisible = pair in favorites
        }
    }

    /** the favorite and recent mixes, in a row which scrolls sideways */
    private inner class SavedHolder : RecyclerView.ViewHolder(RecyclerView(context)) {
        val row = itemView as RecyclerView
        private var mixes = emptyList<EmojiPair>()
        private val rowAdapter = object : RecyclerView.Adapter<MixHolder>() {
            override fun getItemCount() = mixes.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = MixHolder()

            override fun onBindViewHolder(holder: MixHolder, position: Int) {
                val pair = mixes[position]
                val first = EmojiCatalog.toEmoji(pair.first)
                val second = EmojiCatalog.toEmoji(pair.second)
                holder.itemView.layoutParams = RecyclerView.LayoutParams(dp(68), MATCH_PARENT)
                holder.bind(pair, first + second, dp(68) * 0.3f,
                    context.getString(R.string.emoji_kitchen_mix_description, first, second))
            }

            override fun onViewAttachedToWindow(holder: MixHolder) = holder.showPicture()
        }

        init {
            row.layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
            row.adapter = rowAdapter
            row.itemAnimator = null
            row.contentDescription = context.getString(R.string.emoji_kitchen_saved)
            row.addOnItemTouchListener(SidewaysSwipeKeeper())
            // tinted, so it is not taken for a part of the emoji below
            row.setBackgroundColor((textColor and 0x00FFFFFF) or 0x14000000)
        }

        @SuppressLint("NotifyDataSetChanged")
        fun bind(saved: List<EmojiPair>) {
            mixes = saved
            rowAdapter.notifyDataSetChanged()
        }
    }

    /**
     * The pager would take the sideways swipes of a row inside it, so keep them for the row as long as it
     * can scroll that way. Up and down stays with the grid.
     */
    private class SidewaysSwipeKeeper : RecyclerView.SimpleOnItemTouchListener() {
        private var downX = 0f
        private var downY = 0f

        override fun onInterceptTouchEvent(view: RecyclerView, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    view.parent.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val x = event.x - downX
                    val y = event.y - downY
                    val slop = ViewConfiguration.get(view.context).scaledTouchSlop / 2
                    if ((abs(y) > abs(x) && abs(y) > slop) || (abs(x) > slop && !view.canScrollHorizontally(if (x > 0) -1 else 1)))
                        view.parent.requestDisallowInterceptTouchEvent(false)
                }
            }
            return false
        }
    }

    private companion object {
        const val TYPE_EMOJI = 0
        const val TYPE_MIX = 1
        const val TYPE_SAVED = 2
        const val MIN_EMOJI_COLUMNS = 6
        const val MIN_MIX_COLUMNS = 4
    }
}
