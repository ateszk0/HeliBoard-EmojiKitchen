// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.photosticker

import android.app.Activity
import android.widget.CompoundButton
import android.view.ViewGroup
import android.view.View
import android.content.Context
import android.content.ClipboardManager
import android.content.ClipDescription
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.ImageView
import androidx.core.content.FileProvider
import androidx.core.content.edit
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.emojikitchen.StickerSource
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.upgradeToolbarPrefs
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Makes a sticker from a photo, starting at the real keyboard. A fake stands in for the model. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(shadows = [
    ShadowInputMethodService::class,
    ShadowInputMethodManager2::class,
    ShadowLocaleManagerCompat::class,
])
class PhotoStickerTest {
    private lateinit var latinIME: LatinIME
    private lateinit var keyboard: View
    private var controller: ActivityController<PhotoStickerActivity>? = null
    private val segmenter = FakeSegmenter()
    private val realSegmenter = PhotoStickers.createSegmenter

    /** finds a disc around the point */
    private class FakeSegmenter : Segmenter {
        val points = mutableListOf<Pair<Float, Float>>()
        override fun segment(picture: Bitmap, x: Float, y: Float): FloatArray {
            points.add(x to y)
            val size = CutoutMask.SIZE
            return FloatArray(size * size) {
                val dx = it % size - x * size
                val dy = it / size - y * size
                if (dx * dx + dy * dy < 60 * 60) 1f else 0f
            }
        }
        override fun close() {}
    }

    @BeforeTest fun setUp() {
        // FileProvider remembers the cache directory, but Robolectric uses a new one for every test
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
        ShadowInputMethodService.reset()
        latinIME = Robolectric.setupService(LatinIME::class.java)
        val view = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        KeyboardSwitcher.getInstance().reloadMainKeyboard()
        latinIME.updateSuggestionStripView(view)
        keyboard = view
        PhotoStickers.createSegmenter = { segmenter }
        chatField()
    }

    @AfterTest fun tearDown() {
        controller?.destroy()
        controller = null
        PhotoStickers.createSegmenter = realSegmenter
    }

    private fun chatField(vararg types: String = arrayOf("image/webp.wasticker", "image/png")) {
        ShadowInputMethodService.packageName = CHAT
        ShadowInputMethodService.acceptedMimeTypes = arrayOf(*types)
    }

    private fun pressKey() {
        latinIME.onEvent(Event.createSoftwareKeypressEvent(KeyCode.PHOTO_STICKER, 0,
            Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun await(condition: () -> Boolean) {
        repeat(300) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
    }

    /** a photo of 900 x 600 pixels: blue with a red square in the middle */
    private fun photo(): Uri {
        val bitmap = Bitmap.createBitmap(900, 600, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLUE)
        for (x in 375 until 525) for (y in 225 until 375) bitmap.setPixel(x, y, Color.RED)
        val file = File(latinIME.filesDir, "photo.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.fromFile(file)
    }

    private val PhotoStickerActivity.send get() = findViewById<Button>(R.id.photo_sticker_send)!!
    private val PhotoStickerActivity.photoView get() = findViewById<ImageView>(R.id.photo_sticker_photo)!!

    /** the request for a photo the window made, if any */
    private fun photoPicker(activity: PhotoStickerActivity) =
        generateSequence { shadowOf(activity).nextStartedActivityForResult }
            .firstOrNull { it.intent.component?.className != PhotoStickerActivity::class.java.name }

    /** opens the window from the keyboard and picks the photo */
    private fun openWithPhoto(): PhotoStickerActivity {
        pressKey()
        val intent = assertNotNull(shadowOf(latinIME.application).nextStartedActivity)
        assertEquals(PhotoStickerActivity::class.java.name, intent.component!!.className)
        ShadowInputMethodService.packageName = latinIME.packageName
        ShadowInputMethodService.acceptedMimeTypes = emptyArray()
        controller = Robolectric.buildActivity(PhotoStickerActivity::class.java, intent).setup()
        val activity = controller!!.get()
        val picker = assertNotNull(photoPicker(activity))
        shadowOf(activity).receiveResult(picker.intent, Activity.RESULT_OK, Intent().setData(photo()))
        await { activity.send.isEnabled }
        assertTrue(activity.send.isEnabled)
        return activity
    }

    /** taps the photo at [x], [y], given as parts of width and height */
    private fun PhotoStickerActivity.tap(x: Float, y: Float) {
        val shown = photoView.drawable
        val point = floatArrayOf(x * shown.intrinsicWidth, y * shown.intrinsicHeight)
        photoView.imageMatrix.mapPoints(point)
        val count = segmenter.points.size
        photoView.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_UP, point[0], point[1], 0))
        await { segmenter.points.size > count && send.isEnabled }
    }

    private fun sendAndReceive(activity: PhotoStickerActivity): Bitmap {
        activity.send.performClick()
        await { activity.isFinishing }
        assertTrue(activity.isFinishing)
        chatField()
        latinIME.onStartInput(EditorInfo().apply { packageName = CHAT }, false)
        return receive()
    }

    /** the sticker which arrives in the text field */
    private fun receive(): Bitmap {
        await {
            shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
            ShadowInputMethodService.committedContent != null
        }
        val content = assertNotNull(ShadowInputMethodService.committedContent)
        assertEquals("image/webp.wasticker", content.description.getMimeType(0))
        val uri = content.contentUri
        assertEquals("${latinIME.packageName}.sticker", uri.authority)
        assertEquals("image/webp", latinIME.contentResolver.getType(uri))
        val bytes = latinIME.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        assertTrue(StickerSource.isSticker(bytes))
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    private fun isRed(color: Int) = Color.alpha(color) > 250 && Color.red(color) > 200 && Color.blue(color) < 60

    @Test fun middleOfThePhotoBecomesASticker() {
        val activity = openWithPhoto()
        assertEquals(listOf(0.5f to 0.5f), segmenter.points)
        val sticker = sendAndReceive(activity)
        assertEquals(512, sticker.width)
        assertEquals(512, sticker.height)
        assertEquals(0, Color.alpha(sticker.getPixel(2, 2)))
        assertTrue(isRed(sticker.getPixel(256, 256)))
    }

    @Test fun firstTapReplacesTheGuessAndFurtherTapsAdd() {
        val activity = openWithPhoto()
        activity.tap(0.2f, 0.5f)
        activity.tap(0.8f, 0.5f)
        assertEquals(3, segmenter.points.size)
        val (x, y) = segmenter.points[1]
        assertTrue(abs(x - 0.2f) < 0.01f && abs(y - 0.5f) < 0.01f, "tapped $x $y")
        val sticker = sendAndReceive(activity)
        // both discs, and nothing of the middle: wide, with nothing in the center
        assertEquals(0, Color.alpha(sticker.getPixel(256, 256)))
        assertTrue(Color.alpha(sticker.getPixel(60, 256)) > 250)
        assertTrue(Color.alpha(sticker.getPixel(450, 256)) > 250)
    }

    private fun copy(uri: Uri) {
        val manager = latinIME.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData(ClipDescription("", arrayOf("image/png")), ClipData.Item(uri)))
        // the simulated clipboard stamps the time since the start of the test, the keyboard would take that as old
        ClipDescription::class.java.getDeclaredMethod("setTimestamp", Long::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .invoke(manager.primaryClip!!.description, System.currentTimeMillis())
    }

    private fun views(parent: View): List<View> =
        listOf(parent) + if (parent is ViewGroup) (0 until parent.childCount).flatMap { views(parent.getChildAt(it)) } else emptyList()

    /** the buttons of the suggestion for the copied picture */
    private fun stickerChips(): List<View> {
        latinIME.setNeutralSuggestionStrip()
        shadowOf(Looper.getMainLooper()).idle()
        return views(keyboard).filter { it.id == R.id.clip_sticker_cut || it.id == R.id.clip_sticker_whole }
    }

    @Test fun copiedPictureIsSentCutOutWithOneTap() {
        copy(photo())
        val chips = stickerChips()
        assertEquals(listOf(R.id.clip_sticker_cut, R.id.clip_sticker_whole), chips.map { it.id })
        chips[0].performClick()
        val sticker = receive()
        assertEquals(listOf(0.5f to 0.5f), segmenter.points)
        assertTrue(isRed(sticker.getPixel(256, 256)))
        assertEquals(0, Color.alpha(sticker.getPixel(30, 120))) // outside of the round part
        assertNull(shadowOf(latinIME.application).nextStartedActivity)
    }

    @Test fun copiedPictureIsSentAsAWholeWithOneTap() {
        copy(photo())
        stickerChips()[1].performClick()
        val sticker = receive()
        assertTrue(segmenter.points.isEmpty())
        assertTrue(isRed(sticker.getPixel(256, 256)))
        assertTrue(Color.blue(sticker.getPixel(30, 256)) > 200)
        assertEquals(0, Color.alpha(sticker.getPixel(256, 40))) // above the wide picture
    }

    @Test fun longPressOpensTheWindowWithTheCopiedPicture() {
        copy(photo())
        stickerChips()[0].performLongClick()
        val intent = assertNotNull(shadowOf(latinIME.application).nextStartedActivity)
        controller = Robolectric.buildActivity(PhotoStickerActivity::class.java, intent).setup()
        val activity = controller!!.get()
        await { activity.send.isEnabled }
        assertTrue(activity.send.isEnabled)
        assertNull(photoPicker(activity)) // no other picture asked for
        assertNull(ShadowInputMethodService.committedContent)
        activity.findViewById<CompoundButton>(R.id.photo_sticker_whole).performClick()
        val sticker = sendAndReceive(activity)
        assertTrue(Color.blue(sticker.getPixel(30, 256)) > 200)
    }

    @Test fun windowOffersTheCopiedPicture() {
        copy(photo())
        pressKey()
        val intent = assertNotNull(shadowOf(latinIME.application).nextStartedActivity)
        controller = Robolectric.buildActivity(PhotoStickerActivity::class.java, intent).setup()
        val activity = controller!!.get()
        assertNull(photoPicker(activity))
        activity.findViewById<Button>(R.id.photo_sticker_paste).performClick()
        await { activity.send.isEnabled }
        assertTrue(activity.send.isEnabled)
    }

    @Test fun noStickerOfferedForAFieldWithoutStickers() {
        chatField("image/gif")
        copy(photo())
        assertEquals(emptyList(), stickerChips())
    }

    @Test fun notOpenedForAFieldWithoutStickers() {
        chatField("image/gif")
        pressKey()
        assertNull(shadowOf(latinIME.application).nextStartedActivity)
    }

    @Test fun keyIsAddedToAnExistingToolbarNextToTheGifKey() {
        val prefs = latinIME.prefs()
        prefs.edit { putString(Settings.PREF_TOOLBAR_KEYS, "SETTINGS:true|GIF:true|UNDO:false") }
        upgradeToolbarPrefs(prefs)
        val keys = prefs.getString(Settings.PREF_TOOLBAR_KEYS, "")!!
        assertTrue(keys.startsWith("SETTINGS:true|GIF:true|PHOTO_STICKER:true|AI_WRITER:true|ACCENTS:true|DICTATION:true|UNDO:false"), keys)
    }

    @Test fun maskIsCleanedUp() {
        val size = 20
        val mask = FloatArray(size * size)
        fun fill(left: Int, top: Int, width: Int, height: Int, value: Float) {
            for (y in top until top + height) for (x in left until left + width) mask[y * size + x] = value
        }
        fill(2, 2, 12, 12, 1f)
        fill(4, 4, 1, 1, 0f) // pinhole
        fill(8, 8, 4, 4, 0f) // a real hole
        fill(18, 18, 1, 1, 1f) // speck
        CutoutMask.clean(mask, size, size)
        assertEquals(1f, mask[4 * size + 4])
        assertEquals(0f, mask[9 * size + 9])
        assertEquals(0f, mask[18 * size + 18])
        assertEquals(listOf(2, 2, 13, 13), CutoutMask.bounds(mask, size, size)!!.toList())
        assertNull(CutoutMask.bounds(FloatArray(size * size) { 0.4f }, size, size))
        assertEquals(0, CutoutMask.alpha(0f))
        assertEquals(128, CutoutMask.alpha(0.5f))
        assertEquals(255, CutoutMask.alpha(1f))
    }

    @Test fun modelGetsColorsAndThePoint() {
        val picture = Bitmap.createBitmap(100, 50, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(255, 0, 51)) }
        val input = MagicTouchSegmenter.input(picture, 0.25f, 0.5f)
        val floats = input.asFloatBuffer()
        assertEquals(512 * 512 * 4, floats.capacity())
        fun channels(x: Int, y: Int) = FloatArray(4) { floats.get((y * 512 + x) * 4 + it) }.toList()
        assertEquals(listOf(1f, 0f, 0.2f, 0f), channels(0, 0))
        assertEquals(1f, channels(128, 256)[3])
        assertEquals(0f, channels(128, 260)[3])
    }

    private companion object {
        const val CHAT = "com.example.chat"
    }
}
