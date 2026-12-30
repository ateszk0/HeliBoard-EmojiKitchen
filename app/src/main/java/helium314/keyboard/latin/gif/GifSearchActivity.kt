// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.gif

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.StaggeredGridLayoutManager
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.emojikitchen.StickerSource
import helium314.keyboard.latin.settings.Settings
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/**
 * GIF search, shown above the keyboard over the app the GIF is for. The keyboard types into its search field.
 * A tap on a GIF closes it, and [GifSender] sends the GIF.
 */
class GifSearchActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private val searches = Executors.newSingleThreadExecutor()
    private val pictures = Executors.newFixedThreadPool(6)
    private val previews = object : LruCache<String, ByteArray>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }
    private val adapter = GifAdapter()
    private val typed = Runnable { search(field.text.toString().trim()) }

    private lateinit var root: FrameLayout
    private lateinit var header: View
    private lateinit var content: FrameLayout
    private lateinit var searchRow: View
    private lateinit var grid: RecyclerView
    private lateinit var gridLayout: StaggeredGridLayoutManager
    private lateinit var progress: ProgressBar
    private lateinit var message: TextView
    private lateinit var action: Button
    private lateinit var field: EditText

    private var textColor = 0
    private var query: String? = null
    @Volatile private var generation = 0 // to discard results of an earlier search
    private var page = 0
    private var hasNext = false
    private var loading = false
    private var choosing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = intent.getStringExtra(EXTRA_TARGET) ?: return finish()
        enableEdgeToEdge()
        createViews()
        adapter.target = target
        search("")
        field.requestFocus()
    }

    override fun onDestroy() {
        generation++
        handler.removeCallbacksAndMessages(null)
        searches.shutdownNow()
        pictures.shutdownNow()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        gridLayout.spanCount = columns()
        adapter.notifyDataSetChanged()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun columns() = (resources.displayMetrics.widthPixels / dp(120)).coerceIn(2, 6)

    private fun createViews() {
        val colors = Settings.getValues().mColors
        textColor = colors.get(ColorType.EMOJI_KEY_TEXT)
        val fieldTextColor = colors.get(ColorType.EMOJI_SEARCH_TEXT)

        fun iconButton(icon: Int, color: Int, description: Int, onClick: () -> Unit) = ImageButton(this).apply {
            setImageResource(icon)
            setColorFilter(color)
            val ripple = TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
            setBackgroundResource(ripple.resourceId)
            contentDescription = getString(description)
            setOnClickListener { onClick() }
        }

        fun label(value: CharSequence, size: Float) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(textColor)
        }

        root = FrameLayout(this).apply {
            setBackgroundColor(0x80000000.toInt())
            setOnClickListener { finish() } // a tap outside of the search closes it
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.get(ColorType.MAIN_BACKGROUND))
            isClickable = true
        }
        root.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))

        header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(iconButton(R.drawable.ic_arrow_back, textColor, R.string.spoken_description_action_previous) { finish() },
                dp(48), dp(40))
            addView(label(getString(R.string.gif), 18f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            // KLIPY requires to be named
            addView(label(getString(R.string.gif_powered_by), 12f).apply {
                alpha = 0.7f
                setPadding(0, 0, dp(12), 0)
            })
        }
        panel.addView(header, MATCH_PARENT, WRAP_CONTENT)

        gridLayout = StaggeredGridLayoutManager(columns(), StaggeredGridLayoutManager.VERTICAL)
        grid = RecyclerView(this).apply {
            id = R.id.gif_grid
            layoutManager = gridLayout
            adapter = this@GifSearchActivity.adapter
            setPadding(dp(2), 0, dp(2), 0)
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (!hasNext || loading || dy <= 0) return
                    val last = gridLayout.findLastVisibleItemPositions(null).maxOrNull() ?: return
                    if (last >= this@GifSearchActivity.adapter.itemCount - 2 * gridLayout.spanCount) load(page + 1)
                }
            })
        }
        progress = ProgressBar(this).apply { indeterminateTintList = ColorStateList.valueOf(textColor) }
        message = label("", 15f).apply {
            id = R.id.gif_message
            gravity = Gravity.CENTER
            setPadding(dp(16), 0, dp(16), dp(4))
        }
        action = Button(this).apply { id = R.id.gif_action }
        content = FrameLayout(this).apply {
            addView(grid, MATCH_PARENT, MATCH_PARENT)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                addView(progress, WRAP_CONTENT, WRAP_CONTENT)
                addView(message, WRAP_CONTENT, WRAP_CONTENT)
                addView(action, WRAP_CONTENT, WRAP_CONTENT)
            }, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
        }
        panel.addView(content, MATCH_PARENT, dp(280))

        field = EditText(this).apply {
            id = R.id.gif_field
            background = null
            setTextColor(fieldTextColor)
            setHintTextColor(ColorUtils.setAlphaComponent(fieldTextColor, 0x99))
            setHint(R.string.gif_search_hint)
            textSize = 16f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            privateImeOptions = GifSender.SEARCH_FIELD
            setOnEditorActionListener { _, _, _ ->
                handler.removeCallbacks(typed)
                search(text.toString().trim())
                true
            }
        }
        val clear = iconButton(R.drawable.ic_close, fieldTextColor, android.R.string.cancel) { field.text.clear() }
        clear.isVisible = false
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) {
                clear.isVisible = s.isNotEmpty()
                handler.removeCallbacks(typed)
                // search when typing pauses, as the free key allows only 100 searches per hour
                if (s.trim().length != 1) handler.postDelayed(typed, TYPING_PAUSE_MS)
            }
        })
        searchRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(colors.get(ColorType.EMOJI_SEARCH_BACKGROUND))
                cornerRadius = dp(20).toFloat()
            }
            addView(ImageView(context).apply {
                setImageResource(R.drawable.sym_keyboard_search_lxx)
                setColorFilter(fieldTextColor)
            }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(12) })
            addView(field, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
            addView(clear, dp(40), dp(40))
        }
        panel.addView(searchRow, LinearLayout.LayoutParams(MATCH_PARENT, dp(44)).apply {
            setMargins(dp(8), dp(4), dp(8), dp(6))
        })

        // keep clear of status bar, navigation bar and keyboard
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                    or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        root.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ -> view.post { fitResults() } }
        setContentView(root)
    }

    /** gives the results as much of the space above the keyboard as there is, within reason */
    private fun fitResults() {
        val available = root.height - root.paddingTop - root.paddingBottom - header.height - searchRow.height - dp(10)
        val height = available.coerceIn(dp(96), dp(360))
        if (content.layoutParams.height == height) return
        content.layoutParams = content.layoutParams.apply { this.height = height }
    }

    private fun search(words: String, again: Boolean = false) {
        if (words == query && !again) return
        query = words
        generation++
        page = 0
        hasNext = false
        adapter.clear()
        load(1)
    }

    private fun load(number: Int) {
        val words = query ?: return
        val current = generation
        loading = true
        if (number == 1) showStatus(busy = true)
        searches.execute {
            if (current != generation) return@execute
            val result = GifSource.search(applicationContext, words, number)
            handler.post { if (current == generation) show(result, number) }
        }
    }

    private fun show(result: GifPage, number: Int) {
        loading = false
        when {
            result.status == GifSource.OK -> {
                page = number
                hasNext = result.hasNext && result.gifs.isNotEmpty()
                adapter.add(result.gifs)
                if (number == 1) grid.scrollToPosition(0)
                showStatus(if (adapter.itemCount == 0) R.string.gif_no_results else null)
            }
            number > 1 -> hasNext = false // keep what is there
            result.status == GifSource.NO_KEY || result.status == GifSource.BAD_KEY -> showStatus(
                if (result.status == GifSource.NO_KEY) R.string.gif_no_key else R.string.gif_bad_key,
                R.string.gif_open_helper) { openHelper() }
            else -> showStatus(
                if (result.status == GifSource.RATE_LIMITED) R.string.gif_rate_limited else R.string.gif_network,
                R.string.gif_retry) { search(query.orEmpty(), again = true) }
        }
    }

    private fun showStatus(text: Int? = null, button: Int? = null, busy: Boolean = false, onClick: () -> Unit = {}) {
        progress.isVisible = busy
        message.isVisible = text != null
        if (text != null) message.setText(text)
        action.isVisible = button != null
        if (button != null) action.setText(button)
        action.setOnClickListener { onClick() }
    }

    private fun openHelper() {
        val intent = packageManager.getLaunchIntentForPackage(StickerSource.HELPER_PACKAGE) ?: return
        startActivity(intent)
        finish()
    }

    private inner class GifViewHolder(val frame: FrameLayout, val image: ImageView, val spinner: ProgressBar)
        : RecyclerView.ViewHolder(frame)

    private inner class GifAdapter : RecyclerView.Adapter<GifViewHolder>() {
        /** package of the app the GIF is for */
        var target = ""
        private val gifs = ArrayList<Gif>()

        fun clear() {
            gifs.clear()
            notifyDataSetChanged()
        }

        fun add(more: List<Gif>) {
            gifs.addAll(more)
            notifyItemRangeInserted(gifs.size - more.size, more.size)
        }

        override fun getItemCount() = gifs.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): GifViewHolder {
            val image = ImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(ColorUtils.setAlphaComponent(textColor, 0x1f)) // shown while loading
            }
            val spinner = ProgressBar(parent.context).apply { indeterminateTintList = ColorStateList.valueOf(-1) }
            val frame = FrameLayout(parent.context).apply {
                addView(image, MATCH_PARENT, MATCH_PARENT)
                addView(spinner, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER))
            }
            frame.layoutParams = StaggeredGridLayoutManager.LayoutParams(MATCH_PARENT, dp(100))
            return GifViewHolder(frame, image, spinner)
        }

        override fun onBindViewHolder(holder: GifViewHolder, position: Int) {
            val gif = gifs[position]
            // as high as needed to show all of it, but no extreme shapes
            val ratio = if (gif.width > 0 && gif.height > 0) (gif.height.toFloat() / gif.width).coerceIn(0.5f, 1.8f) else 1f
            val width = (resources.displayMetrics.widthPixels - dp(4)) / gridLayout.spanCount
            holder.frame.layoutParams = StaggeredGridLayoutManager.LayoutParams(MATCH_PARENT, (width * ratio).toInt())
                .apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
            holder.spinner.isVisible = false
            holder.frame.contentDescription = gif.title.ifEmpty { getString(R.string.gif) }
            holder.frame.setOnClickListener { choose(gif, holder, target) }
            holder.image.setImageDrawable(null)
            holder.image.tag = gif.preview
            showPreview(gif.preview, holder.image)
        }
    }

    private fun showPreview(url: String, view: ImageView) {
        pictures.execute {
            val bytes = previews.get(url)
                ?: GifSource.load(applicationContext, url)?.also { previews.put(url, it) }
                ?: return@execute
            val drawable = decode(bytes) ?: return@execute
            handler.post {
                if (view.tag != url) return@post // the view shows another GIF by now
                view.setImageDrawable(drawable)
                (drawable as? Animatable)?.start()
            }
        }
    }

    /** animated since Android 9, a still picture before */
    private fun decode(bytes: ByteArray): Drawable? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes)))
        else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { BitmapDrawable(resources, it) }
    } catch (e: Exception) {
        null
    }

    private fun choose(gif: Gif, holder: GifViewHolder, target: String) {
        if (choosing) return
        choosing = true
        holder.spinner.isVisible = true
        AudioAndHapticFeedbackManager.getInstance()
            .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, holder.frame, HapticEvent.KEY_PRESS)
        // not on the threads of the previews, so the tap does not wait for those still loading
        searches.execute {
            val file = GifSource.fetch(applicationContext, gif.url)
            handler.post {
                choosing = false
                holder.spinner.isVisible = false
                if (isFinishing || isDestroyed) return@post // the user has moved on
                val sender = GifSender.current
                if (file == null || sender == null) {
                    Toast.makeText(this, R.string.gif_load_failed, Toast.LENGTH_SHORT).show()
                    return@post
                }
                sender.chosen(file, target)
                finish()
            }
        }
    }

    companion object {
        const val EXTRA_TARGET = "target_package"
        private const val TYPING_PAUSE_MS = 800L
    }
}
