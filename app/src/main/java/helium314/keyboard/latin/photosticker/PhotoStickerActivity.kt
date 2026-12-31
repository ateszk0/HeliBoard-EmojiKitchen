// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.photosticker

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.prefs
import java.util.concurrent.Executors

/**
 * Cuts an object out of a photo and hands it to [PhotoStickerSender] as sticker. Everything happens on the
 * device, the keyboard has no internet access.
 */
class PhotoStickerActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var segmenter: Segmenter? = null // only used on the worker thread
    @SuppressLint("InvalidFragmentVersionForActivityResult") // about FragmentActivity, which this is not
    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) load(uri)
        else if (picture == null && PhotoStickers.copiedPicture(this) == null) finish()
    }

    private var picture: Bitmap? = null
    private var mask: FloatArray? = null
    private var cutOut: StickerComposer.CutOut? = null
    /** whether the mask is the guess for the middle of the photo, which the first tap replaces */
    private var automatic = true
    private var busy = false
    private var generation = 0 // to discard results for an earlier photo

    private lateinit var message: TextView
    private lateinit var photo: ImageView
    private lateinit var result: ImageView
    private lateinit var progress: ProgressBar
    private lateinit var outline: CheckBox
    private lateinit var whole: CheckBox
    private lateinit var reset: Button
    private lateinit var send: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = intent.getStringExtra(EXTRA_TARGET) ?: return finish()
        enableEdgeToEdge()
        createViews(target)
        update()
        if (savedInstanceState != null) return
        val given = intent.getStringExtra(EXTRA_PICTURE)
        if (given != null) load(Uri.parse(given))
        // with a copied picture the user chooses between it and another one
        else if (PhotoStickers.copiedPicture(this) == null) pickPhoto()
    }

    override fun onDestroy() {
        generation++
        handler.removeCallbacksAndMessages(null)
        worker.execute { segmenter?.close() }
        worker.shutdown()
        super.onDestroy()
    }

    private fun pickPhoto() =
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun createViews(target: String) {
        val colors = Settings.getValues().mColors
        val textColor = colors.get(ColorType.EMOJI_KEY_TEXT)

        fun label(value: CharSequence, size: Float) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(textColor)
        }

        fun button(text: Int, id: Int, onClick: () -> Unit) = Button(this).apply {
            this.id = id
            setText(text)
            setOnClickListener { onClick() }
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
            addView(label(getString(R.string.photo_sticker), 18f))
        }
        message = label("", 14f).apply {
            id = R.id.photo_sticker_message
            gravity = Gravity.CENTER
            setPadding(dp(16), 0, dp(16), dp(8))
        }
        photo = ImageView(this).apply {
            id = R.id.photo_sticker_photo
            contentDescription = getString(R.string.photo_sticker_hint)
        }
        @SuppressLint("ClickableViewAccessibility") // the position of the tap matters
        fun listenForTaps() = photo.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) tap(event.x, event.y)
            true
        }
        listenForTaps()
        result = ImageView(this).apply {
            id = R.id.photo_sticker_result
            setBackgroundColor(0x80808080.toInt())
        }
        progress = ProgressBar(this).apply { indeterminateTintList = ColorStateList.valueOf(textColor) }
        val content = FrameLayout(this).apply {
            addView(photo, MATCH_PARENT, MATCH_PARENT)
            addView(result, FrameLayout.LayoutParams(dp(128), dp(128), Gravity.BOTTOM or Gravity.END)
                .apply { setMargins(dp(8), dp(8), dp(8), dp(8)) })
            addView(progress, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        }
        fun checkBox(text: Int, id: Int) = CheckBox(this).apply {
            this.id = id
            setText(text)
            setTextColor(textColor)
            buttonTintList = ColorStateList.valueOf(textColor)
        }
        outline = checkBox(R.string.photo_sticker_outline, R.id.photo_sticker_outline).apply {
            isChecked = prefs().getBoolean(PhotoStickers.PREF_OUTLINE, true)
            setOnCheckedChangeListener { _, checked ->
                prefs().edit { putBoolean(PhotoStickers.PREF_OUTLINE, checked) }
                showSticker()
            }
        }
        whole = checkBox(R.string.photo_sticker_whole, R.id.photo_sticker_whole).apply {
            setOnCheckedChangeListener { _, _ ->
                showPreview()
                update()
            }
        }
        reset = button(R.string.photo_sticker_reset, R.id.photo_sticker_reset) { selectMiddle() }
        send = button(R.string.photo_sticker_send, R.id.photo_sticker_send) { sendSticker(target) }
        val options = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(outline)
            addView(whole)
        }
        val buttons = LinearLayout(this).apply {
            val choose = button(R.string.photo_sticker_other_photo, R.id.photo_sticker_choose) { pickPhoto() }
            val paste = button(R.string.photo_sticker_paste, R.id.photo_sticker_paste) {
                PhotoStickers.copiedPicture(context)?.let { load(it) }
            }
            paste.visibility = if (PhotoStickers.copiedPicture(context) == null) View.GONE else View.VISIBLE
            listOf(choose, paste, reset, send).forEach { addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.get(ColorType.MAIN_BACKGROUND))
            addView(header, MATCH_PARENT, WRAP_CONTENT)
            addView(message, MATCH_PARENT, WRAP_CONTENT)
            addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(options, MATCH_PARENT, WRAP_CONTENT)
            addView(buttons, MATCH_PARENT, WRAP_CONTENT)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)
    }

    /** shows the state: which buttons work and what to do next */
    private fun update(notice: Int? = null) {
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        send.isEnabled = !busy && picture != null && (whole.isChecked || cutOut != null)
        reset.isEnabled = !busy && picture != null && !whole.isChecked
        outline.isEnabled = !whole.isChecked
        val text = notice
            ?: if (picture == null) R.string.photo_sticker_choose_photo
            else if (whole.isChecked) R.string.photo_sticker_whole_hint
            else if (cutOut == null && !busy) R.string.photo_sticker_nothing
            else R.string.photo_sticker_hint
        message.setText(text)
    }

    /** runs [work] on the background thread, and [then] with its result on the UI thread, unless it is outdated */
    private fun <T> inBackground(work: () -> T, then: (T) -> Unit) {
        busy = true
        update()
        val started = generation
        worker.execute {
            val outcome = runCatching(work)
            handler.post {
                if (started != generation) return@post
                busy = false
                outcome.onSuccess(then).onFailure {
                    Log.e(TAG, "cannot make the sticker", it)
                    update(R.string.photo_sticker_failed)
                }
            }
        }
    }

    private fun load(uri: Uri) {
        generation++
        picture = null
        mask = null
        cutOut = null
        photo.setImageDrawable(null)
        result.setImageDrawable(null)
        inBackground({ PhotoStickers.decode(this, uri) }) {
            picture = it
            showPreview()
            selectMiddle()
        }
    }

    /** selects what is in the middle of the photo, typically the subject */
    private fun selectMiddle() {
        automatic = true
        segment(0.5f, 0.5f)
    }

    private fun tap(x: Float, y: Float) {
        // the preview shows the whole picture, but its size may differ by the density of the screen
        val shown = photo.drawable ?: return
        if (busy || picture == null || whole.isChecked) return
        val toPicture = Matrix()
        if (!photo.imageMatrix.invert(toPicture)) return
        val point = floatArrayOf(x - photo.paddingLeft, y - photo.paddingTop)
        toPicture.mapPoints(point)
        val relativeX = point[0] / shown.intrinsicWidth
        val relativeY = point[1] / shown.intrinsicHeight
        if (relativeX !in 0f..1f || relativeY !in 0f..1f) return
        val replace = automatic
        automatic = false
        segment(relativeX, relativeY, if (replace) null else mask)
    }

    private fun segment(x: Float, y: Float, addTo: FloatArray? = null) {
        val bitmap = picture ?: return
        inBackground({
            val model = segmenter ?: PhotoStickers.createSegmenter(applicationContext).also { segmenter = it }
            val found = CutoutMask.clean(model.segment(bitmap, x, y), CutoutMask.SIZE, CutoutMask.SIZE)
            val combined = if (addTo == null) found else CutoutMask.union(addTo, found)
            combined to StickerComposer.cutOut(bitmap, combined)
        }) { (combined, newCutOut) ->
            mask = combined
            cutOut = newCutOut
            showPreview()
            update()
        }
    }

    private fun showPreview() {
        val bitmap = picture ?: return
        photo.setImageBitmap(preview(bitmap, if (whole.isChecked) null else cutOut))
        showSticker()
    }

    /** the photo, darkened where it does not belong to the sticker */
    private fun preview(bitmap: Bitmap, cutOut: StickerComposer.CutOut?): Bitmap {
        val preview = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(preview)
        canvas.drawBitmap(bitmap, 0f, 0f, null)
        if (cutOut == null) return preview
        canvas.drawColor(0xB0000000.toInt())
        canvas.drawBitmap(cutOut.bitmap, cutOut.left.toFloat(), cutOut.top.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
        return preview
    }

    /** what becomes the sticker, and whether it gets an outline */
    private fun selected(): Pair<Bitmap, Boolean>? =
        if (whole.isChecked) picture?.let { it to false }
        else cutOut?.let { it.bitmap to outline.isChecked }

    private fun showSticker() {
        val selected = selected()
        result.setImageBitmap(selected?.let { StickerComposer.compose(it.first, it.second) })
        result.visibility = if (selected == null) View.GONE else View.VISIBLE
    }

    private fun sendSticker(target: String) {
        val (bitmap, withOutline) = selected() ?: return
        if (busy) return
        inBackground({
            val bytes = StickerComposer.encode(bitmap, withOutline) ?: error("sticker does not get small enough")
            PhotoStickers.save(this, bytes)
        }) { file ->
            PhotoStickerSender.current?.chosen(file, target)
            finish()
        }
    }

    companion object {
        const val EXTRA_TARGET = "target"
        /** a picture to start with instead of asking for one */
        const val EXTRA_PICTURE = "picture"
        private const val TAG = "PhotoSticker"
    }
}
