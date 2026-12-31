// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.gif

import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.recyclerview.widget.RecyclerView
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.emojikitchen.EmojiKitchenTest.FakeHelper
import helium314.keyboard.latin.emojikitchen.StickerSource
import helium314.keyboard.latin.emojikitchen.installFakeHelper
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ToolbarKey
import helium314.keyboard.latin.utils.getCodeForToolbarKey
import helium314.keyboard.latin.utils.getEnabledToolbarKeys
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.upgradeToolbarPrefs
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Opens the GIF search from the real keyboard, with a fake helper app providing the GIFs. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowInputMethodService::class,
    ShadowInputMethodManager2::class,
    ShadowLocaleManagerCompat::class,
])
class GifTest {
    private lateinit var latinIME: LatinIME
    private var controller: ActivityController<GifSearchActivity>? = null

    @BeforeTest fun setUp() {
        // FileProvider remembers the cache directory, but Robolectric uses a new one for every test
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
        ShadowInputMethodService.reset()
        FakeHelper.reset()
        latinIME = Robolectric.setupService(LatinIME::class.java)
        val view = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        KeyboardSwitcher.getInstance().reloadMainKeyboard()
        latinIME.updateSuggestionStripView(view)
        chatField()
    }

    @AfterTest fun tearDown() {
        controller?.destroy()
        controller = null
    }

    /** the text field of another app, which accepts GIFs */
    private fun chatField() {
        ShadowInputMethodService.packageName = CHAT
        ShadowInputMethodService.privateImeOptions = null
        ShadowInputMethodService.acceptedMimeTypes = arrayOf("image/gif", "image/png")
    }

    /** what the keyboard types into while the search is open */
    private fun searchField() {
        ShadowInputMethodService.packageName = latinIME.packageName
        ShadowInputMethodService.privateImeOptions = GifSender.SEARCH_FIELD
        ShadowInputMethodService.acceptedMimeTypes = emptyArray()
    }

    private fun installHelper(version: Int = 4) = installFakeHelper(latinIME, version = version)

    private fun pressGifKey() {
        latinIME.onEvent(Event.createSoftwareKeypressEvent(KeyCode.GIF_SEARCH, 0,
            Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false))
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** the next activity started by the keyboard, if any */
    private fun startedActivity(): Intent? = shadowOf(latinIME.application).nextStartedActivity

    private fun openSearch(): GifSearchActivity {
        pressGifKey()
        val intent = assertNotNull(startedActivity())
        assertEquals(GifSearchActivity::class.java.name, intent.component!!.className)
        searchField()
        controller = Robolectric.buildActivity(GifSearchActivity::class.java, intent).setup()
        return controller!!.get()
    }

    /** lets the background threads answer, and the UI thread handle the answers */
    private fun await(condition: () -> Boolean = { false }) {
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
    }

    private fun idle(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS)

    private val GifSearchActivity.grid get() = findViewById<RecyclerView>(R.id.gif_grid)!!
    private val GifSearchActivity.field get() = findViewById<EditText>(R.id.gif_field)!!
    private val GifSearchActivity.message get() = findViewById<TextView>(R.id.gif_message)!!
    private val GifSearchActivity.action get() = findViewById<Button>(R.id.gif_action)!!

    private fun GifSearchActivity.tapFirstGif() {
        await { grid.findViewHolderForAdapterPosition(0) != null }
        assertNotNull(grid.findViewHolderForAdapterPosition(0)).itemView.performClick()
        await { isFinishing }
    }

    @Test fun chosenGifIsSentToTheFieldItWasSearchedFor() {
        installHelper()
        val activity = openSearch()
        await { activity.grid.adapter!!.itemCount == 2 }
        assertEquals(listOf("1:"), FakeHelper.gifSearches) // popular ones first
        assertEquals(GifSender.SEARCH_FIELD, activity.field.privateImeOptions)

        activity.tapFirstGif()
        assertTrue(activity.isFinishing)
        assertTrue("https://static.klipy.com/0.gif" in FakeHelper.gifFiles)
        idle(500)
        assertNull(ShadowInputMethodService.committedContent) // the search field is still active

        chatField()
        latinIME.onStartInput(EditorInfo().apply { packageName = CHAT }, false)
        idle(500)
        val content = assertNotNull(ShadowInputMethodService.committedContent)
        assertEquals("image/gif", content.description.getMimeType(0))
        val uri = content.contentUri
        assertEquals("${latinIME.packageName}.gif", uri.authority)
        assertTrue("sticker" !in uri.toString())
        assertEquals("image/gif", latinIME.contentResolver.getType(uri))
        assertContentEquals(FakeHelper.gif, latinIME.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
    }

    @Test fun gifIsNotSentToAnotherApp() {
        installHelper()
        openSearch().tapFirstGif()
        ShadowInputMethodService.packageName = "com.example.other"
        ShadowInputMethodService.privateImeOptions = null
        ShadowInputMethodService.acceptedMimeTypes = arrayOf("image/*")
        idle(20_000)
        // given up, so it is not sent later either
        chatField()
        latinIME.onStartInput(EditorInfo().apply { packageName = CHAT }, false)
        idle(500)
        assertNull(ShadowInputMethodService.committedContent)
    }

    @Test fun searchingWaitsForAPauseAndAtLeastTwoCharacters() {
        installHelper()
        val activity = openSearch()
        await { activity.grid.adapter!!.itemCount == 2 }
        activity.field.setText("c")
        idle(2000)
        activity.field.setText("ca")
        idle(300)
        activity.field.setText("cat")
        idle(1000)
        await { FakeHelper.gifSearches.size > 1 }
        assertEquals(listOf("1:", "1:cat"), FakeHelper.gifSearches)

        activity.field.setText("nothing")
        activity.field.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) // no pause needed
        await { activity.message.visibility == View.VISIBLE }
        assertEquals("1:nothing", FakeHelper.gifSearches.last())
        assertEquals(0, activity.grid.adapter!!.itemCount)
        assertEquals(activity.getString(R.string.gif_no_results), activity.message.text.toString())
    }

    @Test fun missingKeyLeadsToTheHelper() {
        installHelper()
        FakeHelper.gifStatus = "no_key"
        val activity = openSearch()
        await { activity.action.visibility == View.VISIBLE }
        assertEquals(activity.getString(R.string.gif_no_key), activity.message.text.toString())
        assertEquals(activity.getString(R.string.gif_open_helper), activity.action.text.toString())
    }

    @Test fun failedSearchCanBeRepeated() {
        installHelper()
        FakeHelper.gifStatus = "rate_limited"
        val activity = openSearch()
        await { activity.action.visibility == View.VISIBLE }
        assertEquals(activity.getString(R.string.gif_rate_limited), activity.message.text.toString())
        FakeHelper.gifStatus = "ok"
        activity.action.performClick()
        await { activity.grid.adapter!!.itemCount == 2 }
        assertEquals(View.GONE, activity.message.visibility)
        assertEquals(2, activity.grid.adapter!!.itemCount)
    }

    @Test fun notOfferedWhereGifsCannotBeSent() {
        installHelper()
        ShadowInputMethodService.acceptedMimeTypes = arrayOf("image/png")
        pressGifKey()
        assertNull(startedActivity())
        ShadowInputMethodService.acceptedMimeTypes = emptyArray()
        pressGifKey()
        assertNull(startedActivity())
        // and not from the search field itself
        searchField()
        pressGifKey()
        assertNull(startedActivity())
    }

    @Test fun needsANewEnoughHelper() {
        pressGifKey()
        assertNull(startedActivity()) // none at all
        installHelper(version = 3)
        pressGifKey()
        assertNull(startedActivity())
        assertTrue(FakeHelper.gifSearches.isEmpty())
        assertTrue(StickerSource.isHelperAvailable(latinIME))
    }

    @Test fun gifKeyIsAddedToAnExistingToolbar() {
        val prefs = latinIME.prefs()
        assertEquals(KeyCode.GIF_SEARCH, getCodeForToolbarKey(ToolbarKey.GIF))
        fun upgraded(toolbar: String): List<ToolbarKey> {
            prefs.edit { putString(Settings.PREF_TOOLBAR_KEYS, toolbar) }
            upgradeToolbarPrefs(prefs)
            return getEnabledToolbarKeys(prefs)
        }
        // next to the emoji key, everything else stays
        assertEquals(listOf(ToolbarKey.EMOJI, ToolbarKey.GIF, ToolbarKey.PHOTO_STICKER, ToolbarKey.AI_WRITER,
            ToolbarKey.ACCENTS, ToolbarKey.DICTATION, ToolbarKey.CLIPBOARD, ToolbarKey.SETTINGS),
            upgraded("EMOJI:true|CLIPBOARD:true|SETTINGS:true|VOICE:false"))
        // without emoji key after the last shown one
        assertEquals(listOf(ToolbarKey.SETTINGS, ToolbarKey.COPY, ToolbarKey.GIF, ToolbarKey.PHOTO_STICKER, ToolbarKey.AI_WRITER,
            ToolbarKey.ACCENTS, ToolbarKey.DICTATION),
            upgraded("SETTINGS:true|EMOJI:false|COPY:true|VOICE:false"))
        // switched off by the user, so it stays off
        assertEquals(listOf(ToolbarKey.EMOJI), upgraded("EMOJI:true|GIF:false|PHOTO_STICKER:false|AI_WRITER:false|ACCENTS:false|DICTATION:false"))
        prefs.edit { remove(Settings.PREF_TOOLBAR_KEYS) }
        upgradeToolbarPrefs(prefs)
        assertTrue(ToolbarKey.GIF in getEnabledToolbarKeys(prefs)) // part of the default toolbar
    }

    private companion object {
        const val CHAT = "com.example.chat"
    }
}
