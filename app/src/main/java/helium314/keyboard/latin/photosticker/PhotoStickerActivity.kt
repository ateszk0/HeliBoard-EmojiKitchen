// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.photosticker

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import helium314.keyboard.latin.R
import helium314.keyboard.latin.panel.Kind
import helium314.keyboard.latin.panel.PanelButton
import helium314.keyboard.latin.panel.PanelColors
import helium314.keyboard.latin.panel.PanelSheet
import helium314.keyboard.latin.panel.PanelUi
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

    private lateinit var ui: PanelUi
    private lateinit var message: TextView
    private lateinit var body: LinearLayout
    private lateinit var photoArea: FrameLayout
    private lateinit var controls: ScrollView
    private lateinit var photo: ImageView
    private lateinit var result: ImageView
    private lateinit var progress: ProgressBar
    private lateinit var outline: CompoundButton
    private lateinit var cut: RadioButton
    private lateinit var whole: RadioButton
    private lateinit var reset: PanelButton
    private lateinit var send: PanelButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = intent.getStringExtra(EXTRA_TARGET) ?: return finish()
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

    private fun createViews(target: String) {
        ui = PanelUi(this, PanelColors.fromTheme(Settings.getValues().mColors))
        val colors = ui.colors
        // no outside tap closes this: taps next to the photo are easy, and would lose the selection
        val sheet = PanelSheet(this, ui, fill = true) {}

        val close = ui.iconButton(R.drawable.ic_panel_close, getString(R.string.dialog_close)).apply {
            setOnClickListener { finish() }
        }
        sheet.add(ui.header(getString(R.string.photo_sticker), ui.badge(R.drawable.ic_panel_image), close), 0)

        photo = ImageView(this).apply {
            id = R.id.photo_sticker_photo
            contentDescription = getString(R.string.photo_sticker_hint)
            background = ui.shape(colors.surface, 20)
            clipToOutline = true
        }
        @SuppressLint("ClickableViewAccessibility") // the position of the tap matters
        fun listenForTaps() = photo.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) tap(event.x, event.y)
            true
        }
        listenForTaps()
        progress = ProgressBar(this).apply { indeterminateTintList = ColorStateList.valueOf(colors.accent) }
        photoArea = FrameLayout(this).apply {
            addView(photo, MATCH_PARENT, MATCH_PARENT)
            addView(progress, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        }
        val below = ui.column()
        fun addBelow(view: View, gap: Int) = below.addView(view, ui.matchWidth().apply { topMargin = ui.dp(gap) })

        // how the sticker looks, on a background which shows its transparent parts
        result = ImageView(this).apply {
            id = R.id.photo_sticker_result
            // a middle tone, so that the white outline shows with light themes too
            background = ui.shape(ColorUtils.blendARGB(colors.surface, colors.text, 0.22f), 16, colors.accent)
            val padding = ui.dp(6)
            setPadding(padding, padding, padding, padding)
            contentDescription = getString(R.string.photo_sticker_preview)
        }
        outline = ui.switch(getString(R.string.photo_sticker_outline)).apply {
            id = R.id.photo_sticker_outline
            isChecked = prefs().getBoolean(PhotoStickers.PREF_OUTLINE, true)
            setOnCheckedChangeListener { _, checked ->
                prefs().edit { putBoolean(PhotoStickers.PREF_OUTLINE, checked) }
                showSticker()
            }
        }
        message = ui.text("", 13f, colors.muted).apply {
            id = R.id.photo_sticker_message
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        addBelow(ui.row(14).apply {
            addView(result, LinearLayout.LayoutParams(ui.dp(96), ui.dp(96)))
            addView(ui.column().apply {
                addView(ui.text(getString(R.string.photo_sticker_preview), 15f, bold = true))
                addView(message, ui.matchWidth())
                addView(outline, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }, 0)

        cut = ui.segment(getString(R.string.photo_sticker_cut)).apply { id = R.id.photo_sticker_cut }
        whole = ui.segment(getString(R.string.photo_sticker_whole)).apply { id = R.id.photo_sticker_whole }
        val segments = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            background = ui.shape(colors.surface, 26)
            setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
            addView(cut, RadioGroup.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(whole, RadioGroup.LayoutParams(0, WRAP_CONTENT, 1f))
            check(R.id.photo_sticker_cut)
        }
        whole.setOnCheckedChangeListener { _, _ ->
            showPreview()
            update()
        }
        addBelow(segments, 10)

        fun small(label: Int, icon: Int, id: Int, onClick: () -> Unit) =
            ui.button(getString(label), icon, Kind.TONAL, 48, 13f).apply {
                this.id = id
                setOnClickListener { onClick() }
            }
        val choose = small(R.string.photo_sticker_other_photo, R.drawable.ic_panel_image, R.id.photo_sticker_choose) { pickPhoto() }
        val paste = small(R.string.photo_sticker_paste, R.drawable.ic_panel_paste, R.id.photo_sticker_paste) {
            PhotoStickers.copiedPicture(this)?.let { load(it) }
        }
        paste.visibility = if (PhotoStickers.copiedPicture(this) == null) View.GONE else View.VISIBLE
        reset = small(R.string.photo_sticker_reset, R.drawable.ic_panel_target, R.id.photo_sticker_reset) { selectMiddle() }
        addBelow(ui.shareRow(choose, paste, reset), 10)

        send = ui.button(getString(R.string.photo_sticker_send), R.drawable.ic_panel_send, Kind.PRIMARY, 52, 16f).apply {
            id = R.id.photo_sticker_send
            setOnClickListener { sendSticker(target) }
        }
        addBelow(send, 12)

        controls = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(below)
        }
        body = LinearLayout(this).apply {
            addView(photoArea)
            addView(controls)
        }
        sheet.add(body, 8, 0, 1f)
        arrange()
        setContentView(sheet.root)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::body.isInitialized) arrange()
    }

    /** the photo above what is done with it, or beside it where the screen is wider than high */
    private fun arrange() {
        val configuration = resources.configuration
        val wide = configuration.screenWidthDp > configuration.screenHeightDp
        body.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        photoArea.layoutParams =
            LinearLayout.LayoutParams(if (wide) 0 else MATCH_PARENT, if (wide) MATCH_PARENT else 0, 1f)
        controls.layoutParams =
            LinearLayout.LayoutParams(if (wide) 0 else MATCH_PARENT, WRAP_CONTENT, if (wide) 1f else 0f).apply {
                if (wide) marginStart = ui.dp(12) else topMargin = ui.dp(12)
            }
        val preview = ui.dp(if (ui.shortScreen) 64 else 96)
        result.layoutParams = LinearLayout.LayoutParams(preview, preview)
    }

    /** shows the state: which buttons work and what to do next */
    private fun update(notice: Int? = null) {
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        send.isEnabled = !busy && picture != null && (whole.isChecked || cutOut != null)
        reset.isEnabled = !busy && picture != null && !whole.isChecked
        outline.isEnabled = !whole.isChecked
        outline.alpha = if (outline.isEnabled) 1f else 0.38f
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
        result.visibility = if (selected == null) View.INVISIBLE else View.VISIBLE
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
