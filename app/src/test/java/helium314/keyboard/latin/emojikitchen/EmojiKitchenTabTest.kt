// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.view.children
import androidx.recyclerview.widget.RecyclerView
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.emoji.EmojiCategory
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Uses the Emoji Kitchen tab of the real emoji keyboard, with a fake helper app. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-420dpi", shadows = [
    ShadowInputMethodService::class,
    ShadowInputMethodManager2::class,
    ShadowLocaleManagerCompat::class,
])
class EmojiKitchenTabTest {
    private lateinit var latinIME: LatinIME
    private lateinit var inputView: View

    @BeforeTest fun setUp() {
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
        ShadowInputMethodService.reset()
        EmojiKitchenTest.FakeHelper.reset()
        latinIME = Robolectric.setupService(LatinIME::class.java)
        // no smooth scrolling between the pages, it would not progress in the test
        android.provider.Settings.Global.putFloat(latinIME.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        latinIME.prefs().edit {
            putInt(Settings.PREF_LAST_SHOWN_EMOJI_CATEGORY_ID, EmojiCategory.Category.SMILEYS.ordinal)
            // preferences stay from one test to the next
            remove(Settings.PREF_EMOJI_KITCHEN_RECENT_MIXES)
            remove(Settings.PREF_EMOJI_KITCHEN_FAVORITE_MIXES)
        }
        ShadowInputMethodService.acceptedMimeTypes = arrayOf(MIME_WEBP, MIME_STICKER)
    }

    private fun openEmojiKeyboard() {
        inputView = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        KeyboardSwitcher.getInstance().reloadMainKeyboard()
        latinIME.updateSuggestionStripView(inputView)
        KeyboardSwitcher.getInstance().setEmojiKeyboard()
        layout()
    }

    private fun tab(category: EmojiCategory.Category) =
        inputView.findViewById<ViewGroup>(R.id.emoji_tab_strip).children.firstOrNull { it.tag == category }

    private fun openMixTab() {
        openEmojiKeyboard()
        assertNotNull(tab(EmojiCategory.Category.KITCHEN)).performClick()
        waitFor { page() != null }
    }

    private fun layout() {
        fun force(view: View) {
            view.forceLayout()
            if (view is ViewGroup) view.children.forEach { force(it) }
        }
        repeat(2) {
            force(inputView) // there is no window to do this
            inputView.measure(MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(2000, MeasureSpec.AT_MOST))
            inputView.layout(0, 0, inputView.measuredWidth, inputView.measuredHeight)
            ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS)
        }
    }

    private fun waitFor(condition: () -> Boolean) {
        repeat(50) {
            layout()
            if (condition()) return
            Thread.sleep(10) // for the background threads
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) view.children.forEach { yieldAll(descendants(it)) }
    }

    private fun page() = descendants(inputView).filterIsInstance<EmojiKitchenPageView>().firstOrNull()

    /** what the visible texts of the page say, apart from the grid */
    private fun texts() = descendants(page()!!).filter { it !is RecyclerView }
        .filterIsInstance<TextView>().filter { it.visibleInPage() && it.parent !is RecyclerView }
        .map { it.text.toString() }.toList()

    // View.isShown needs a window
    private fun View.visibleInPage(): Boolean =
        visibility == View.VISIBLE && (this === page() || (parent as View).visibleInPage())

    private fun toast() = (inputView.findViewById<TextView>(R.id.fakeToast))
        .takeIf { it.visibility == View.VISIBLE }?.text?.toString()

    private fun cells(): List<View> {
        val grid = descendants(page()!!).filterIsInstance<RecyclerView>().first()
        return if (grid.visibility != View.VISIBLE) emptyList()
            else grid.children.sortedWith(compareBy({ it.top }, { it.left })).toList()
    }

    private fun emojiCells() = cells().filterIsInstance<TextView>().map { it.text.toString() }

    private fun mixCell(second: String) =
        assertNotNull(cells().firstOrNull { it.contentDescription == "Mix of 😀 and $second" })

    private fun chooseFirst() {
        waitFor { emojiCells().isNotEmpty() }
        cells().first { (it as? TextView)?.text == "😀" }.performClick()
        waitFor { cells().any { it is FrameLayout } && string(R.string.emoji_kitchen_pick_mix) in texts() }
    }

    private fun view(description: Int) =
        descendants(page()!!).first { it.contentDescription == string(description) && it.visibleInPage() }

    private fun textView(text: Int) = descendants(page()!!).filterIsInstance<TextView>()
        .firstOrNull { it.text.toString() == string(text) && it.visibleInPage() }

    private fun hasPicture(cell: View) =
        descendants(cell).filterIsInstance<ImageView>().any { it.drawable != null }

    /** the row of favorite and recent mixes on the first step */
    private fun savedCells(): List<View> = cells().filterIsInstance<RecyclerView>().firstOrNull()
        ?.children?.sortedBy { it.left }?.toList().orEmpty()

    private fun sendFire() {
        mixCell("🔥").performClick()
        waitFor { ShadowInputMethodService.committedContent != null }
        assertNotNull(ShadowInputMethodService.committedContent)
    }

    private fun backToFirstStep() {
        view(R.string.emoji_kitchen_back).performClick()
        waitFor { emojiCells().isNotEmpty() }
    }

    private fun string(id: Int) = latinIME.getString(id)

    @Test fun choosingTwoEmojiInsertsTheirSticker() {
        installFakeHelper(latinIME)
        openMixTab()
        waitFor { emojiCells().isNotEmpty() }
        assertEquals(listOf("😀", "❤️", "🔥"), emojiCells()) // ordered like the emoji palette
        assertEquals(listOf("partners"), EmojiKitchenTest.FakeHelper.listRequests)
        assertTrue(EmojiKitchenTest.FakeHelper.requests.isEmpty()) // nothing loaded before choosing

        chooseFirst()
        assertEquals(listOf("partners", "partners/1f600"), EmojiKitchenTest.FakeHelper.listRequests)
        assertEquals(setOf("1f600/1f600", "1f600/2764", "1f600/1f525"),
            EmojiKitchenTest.FakeHelper.thumbnailRequests.toSet())
        assertTrue(EmojiKitchenTest.FakeHelper.requests.isEmpty()) // no sticker before it gets tapped
        assertEquals(3, cells().size)
        assertTrue(hasPicture(mixCell("🔥")))
        assertFalse(hasPicture(mixCell("❤️")))

        mixCell("🔥").performClick()
        waitFor { ShadowInputMethodService.committedContent != null }
        val content = assertNotNull(ShadowInputMethodService.committedContent)
        assertEquals(MIME_STICKER, content.description.getMimeType(0))
        assertEquals("content://${latinIME.packageName}.sticker/sticker/sticker_1f600_1f525.webp",
            content.contentUri.toString())
        assertEquals("", ShadowInputMethodService.text) // no emoji are typed
        assertNotNull(page()) // the palette stays open for more
    }

    @Test fun backReturnsToTheFirstEmoji() {
        installFakeHelper(latinIME)
        openMixTab()
        chooseFirst()
        backToFirstStep()
        assertEquals(listOf("😀", "❤️", "🔥"), emojiCells())
        assertTrue(string(R.string.emoji_kitchen_pick_first) in texts())
    }

    @Test fun tappingTheTabAgainStartsOver() {
        installFakeHelper(latinIME)
        openMixTab()
        chooseFirst()
        tab(EmojiCategory.Category.KITCHEN)!!.performClick()
        waitFor { emojiCells().isNotEmpty() }
        assertEquals(listOf("😀", "❤️", "🔥"), emojiCells())
    }

    @Test fun nothingIsInsertedIfTheDownloadFails() {
        installFakeHelper(latinIME)
        openMixTab()
        chooseFirst()
        mixCell("❤️").performClick()
        waitFor { toast() != null }
        assertEquals(string(R.string.emoji_kitchen_download_failed), toast())
        assertNull(ShadowInputMethodService.committedContent)
    }

    @Test fun nothingIsInsertedIntoAnotherTextField() {
        installFakeHelper(latinIME)
        openMixTab()
        chooseFirst()
        mixCell("🔥").performClick()
        latinIME.emojiKitchen.reset() // what happens when the input starts again
        waitFor { false }
        assertNull(ShadowInputMethodService.committedContent)
    }

    @Test fun fieldWithoutImagesGetsNoRequests() {
        installFakeHelper(latinIME)
        ShadowInputMethodService.acceptedMimeTypes = emptyArray()
        openMixTab()
        waitFor { false }
        assertTrue(string(R.string.emoji_kitchen_no_images) in texts())
        assertTrue(cells().isEmpty())
        assertTrue(EmojiKitchenTest.FakeHelper.listRequests.isEmpty())
        assertTrue(EmojiKitchenTest.FakeHelper.requests.isEmpty())
    }

    @Test fun missingHelperIsExplained() {
        openMixTab()
        waitFor { false }
        assertTrue(string(R.string.emoji_kitchen_no_helper) in texts())
        assertTrue(cells().isEmpty())
    }

    @Test fun outdatedHelperIsExplained() {
        installFakeHelper(latinIME)
        EmojiKitchenTest.FakeHelper.hasLists = false
        openMixTab()
        waitFor { string(R.string.emoji_kitchen_helper_failed) in texts() }
        assertTrue(string(R.string.emoji_kitchen_helper_failed) in texts())
    }

    @Test fun reopeningTheEmojiKeyboardShowsTheSameMixes() {
        installFakeHelper(latinIME)
        openMixTab()
        chooseFirst()
        openEmojiKeyboard() // a new view, the tab and the chosen emoji are remembered
        waitFor { page() != null && cells().isNotEmpty() }
        assertEquals(3, cells().size)
        mixCell("🔥")
    }

    @Test fun returnsToLettersAfterTheStickerIfSetSo() {
        installFakeHelper(latinIME)
        latinIME.prefs().edit { putBoolean(Settings.PREF_ABC_AFTER_EMOJI, true) }
        openMixTab()
        chooseFirst()
        assertEquals(View.VISIBLE, palette().visibility)
        mixCell("🔥").performClick()
        waitFor { ShadowInputMethodService.committedContent != null }
        assertNotNull(ShadowInputMethodService.committedContent)
        assertEquals(View.GONE, palette().visibility)
        latinIME.prefs().edit { putBoolean(Settings.PREF_ABC_AFTER_EMOJI, false) }
    }

    private fun palette() = descendants(inputView).first { it.javaClass.simpleName == "EmojiPalettesView" }

    @Test fun allMixesAreLoadedAheadAndScrollingAsksForNothingMore() {
        installFakeHelper(latinIME)
        // many more than fit on screen
        val partners = (0x1f600..0x1f64f).map { Integer.toHexString(it) } +
            (0x1f400..0x1f43f).map { Integer.toHexString(it) }
        EmojiKitchenTest.FakeHelper.partners = partners
        EmojiKitchenTest.FakeHelper.mixable = partners.toSet()
        openMixTab()
        chooseFirst()
        val loaded = EmojiKitchenTest.FakeHelper.thumbnailRequests
        assertEquals(partners.size, loaded.size)
        assertEquals(partners.map { "1f600/$it" }.toSet(), loaded.toSet())
        assertTrue(cells().size < partners.size / 3)

        val grid = descendants(page()!!).filterIsInstance<RecyclerView>().first()
        listOf(partners.size - 1, 0, partners.size / 2).forEach { position ->
            grid.scrollToPosition(position)
            layout()
            assertTrue(cells().isNotEmpty())
            assertTrue(cells().all { hasPicture(it) }) // there right away
        }
        assertEquals(partners.size, loaded.size)
    }

    @Test fun loadingIsGivenUpWithoutInternet() {
        installFakeHelper(latinIME)
        val partners = (0x1f600..0x1f64f).map { Integer.toHexString(it) }
        EmojiKitchenTest.FakeHelper.partners = partners
        openMixTab()
        waitFor { emojiCells().isNotEmpty() }
        EmojiKitchenTest.FakeHelper.offline = true
        cells().first { (it as? TextView)?.text == "😀" }.performClick()
        waitFor { string(R.string.emoji_kitchen_incomplete) in texts() }
        assertTrue(string(R.string.emoji_kitchen_incomplete) in texts())
        // not all of them were tried
        assertTrue(EmojiKitchenTest.FakeHelper.thumbnailRequests.size < partners.size)
    }

    @Test fun sentMixesAreOfferedOnTheFirstStepAndCanBeSentOffline() {
        installFakeHelper(latinIME)
        openMixTab()
        waitFor { emojiCells().isNotEmpty() }
        assertTrue(savedCells().isEmpty())
        chooseFirst()
        sendFire()
        backToFirstStep()
        assertEquals(listOf("Mix of 😀 and 🔥"), savedCells().map { it.contentDescription })
        assertTrue(hasPicture(savedCells().single()))

        // without internet and with the caches cleared the sticker is still there
        EmojiKitchenTest.FakeHelper.offline = true
        StickerSource.directory(latinIME).listFiles()!!.forEach { it.delete() }
        ShadowInputMethodService.committedContent = null
        savedCells().single().performClick()
        waitFor { ShadowInputMethodService.committedContent != null }
        assertEquals("content://${latinIME.packageName}.sticker/sticker/sticker_1f600_1f525.webp",
            ShadowInputMethodService.committedContent!!.contentUri.toString())
    }

    @Test fun nothingIsRememberedInIncognitoMode() {
        installFakeHelper(latinIME)
        latinIME.prefs().edit { putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, true) }
        try {
            openMixTab()
            chooseFirst()
            sendFire()
            backToFirstStep()
            assertTrue(savedCells().isEmpty())
            assertTrue(SavedMixes.recents(latinIME).isEmpty())
        } finally {
            latinIME.prefs().edit { putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, false) }
        }
    }

    @Test fun holdingAMixMakesItAFavorite() {
        installFakeHelper(latinIME)
        openMixTab()
        chooseFirst()
        mixCell("🔥").performLongClick()
        assertEquals(string(R.string.emoji_kitchen_favorite_added), toast())
        assertEquals(listOf(EmojiPair("1f600", "1f525")), SavedMixes.favorites(latinIME))
        waitFor { SavedMixes.file(latinIME, EmojiPair("1f600", "1f525")).isFile }
        assertTrue(SavedMixes.file(latinIME, EmojiPair("1f600", "1f525")).isFile)
        assertNull(ShadowInputMethodService.committedContent) // holding sends nothing

        backToFirstStep()
        assertEquals(1, savedCells().size)
        // a new message is only shown after the last one is gone, which needs a window to happen on its own
        inputView.findViewById<TextView>(R.id.fakeToast).visibility = View.GONE
        savedCells().single().performLongClick()
        layout()
        assertEquals(string(R.string.emoji_kitchen_favorite_removed), toast())
        assertTrue(SavedMixes.favorites(latinIME).isEmpty())
        assertTrue(savedCells().isEmpty())
        assertFalse(SavedMixes.file(latinIME, EmojiPair("1f600", "1f525")).isFile)
    }

    @Test fun favoritesComeBeforeRecents() {
        installFakeHelper(latinIME)
        openMixTab()
        chooseFirst()
        mixCell("😀").performLongClick()
        sendFire()
        backToFirstStep()
        assertEquals(listOf("Mix of 😀 and 😀", "Mix of 😀 and 🔥"), savedCells().map { it.contentDescription })
    }

    @Test fun secondEmojiCanBeChosenByItsCharacter() {
        installFakeHelper(latinIME)
        openMixTab()
        chooseFirst()
        view(R.string.emoji_kitchen_show_emoji).performClick()
        waitFor { emojiCells().isNotEmpty() }
        assertEquals(listOf("😀", "❤️", "🔥"), emojiCells())

        cells().first { (it as TextView).text == "🔥" }.performClick()
        waitFor { textView(R.string.emoji_kitchen_add_favorite) != null }
        assertTrue(string(R.string.emoji_kitchen_tap_to_send) in texts())
        assertNull(ShadowInputMethodService.committedContent) // first it is shown
        view(R.string.emoji_kitchen_insert).performClick()
        waitFor { ShadowInputMethodService.committedContent != null }
        assertEquals("content://${latinIME.packageName}.sticker/sticker/sticker_1f600_1f525.webp",
            ShadowInputMethodService.committedContent!!.contentUri.toString())

        view(R.string.emoji_kitchen_back).performClick() // closes the preview only
        waitFor { emojiCells().isNotEmpty() }
        view(R.string.emoji_kitchen_show_pictures).performClick()
        waitFor { cells().any { it.contentDescription == "Mix of 😀 and 🔥" } }
        mixCell("🔥")
    }

    @Test fun diceShowsARandomMixOfTheChosenEmoji() {
        installFakeHelper(latinIME)
        EmojiKitchenTest.FakeHelper.partners = listOf("1f600", "1f525")
        openMixTab()
        chooseFirst()
        view(R.string.emoji_kitchen_random).performClick()
        waitFor { textView(R.string.emoji_kitchen_again) != null }
        val shown = texts().single { it == "😀🔥" || it == "😀😀" }
        val pair = EmojiPair("1f600", if (shown == "😀🔥") "1f525" else "1f600")
        textView(R.string.emoji_kitchen_add_favorite)!!.performClick()
        assertEquals(listOf(pair), SavedMixes.favorites(latinIME))
        assertNotNull(textView(R.string.emoji_kitchen_remove_favorite))
        repeat(10) { // sooner or later the other one
            textView(R.string.emoji_kitchen_again)!!.performClick()
        }
        layout()
        assertTrue(texts().any { it == "😀🔥" || it == "😀😀" })
        view(R.string.emoji_kitchen_insert).performClick()
        waitFor { ShadowInputMethodService.committedContent != null }
        assertNotNull(ShadowInputMethodService.committedContent)
    }

    @Test fun diceWorksWithoutChoosingAnything() {
        installFakeHelper(latinIME)
        EmojiKitchenTest.FakeHelper.partners = listOf("1f600")
        openMixTab()
        waitFor { emojiCells().isNotEmpty() }
        view(R.string.emoji_kitchen_random).performClick()
        waitFor { textView(R.string.emoji_kitchen_again) != null }
        assertNotNull(textView(R.string.emoji_kitchen_again))
        view(R.string.emoji_kitchen_back).performClick()
        waitFor { emojiCells().isNotEmpty() }
        assertTrue(string(R.string.emoji_kitchen_pick_first) in texts())
    }

    @Test fun helperWithoutThumbnailsNeedsAnUpdate() {
        installFakeHelper(latinIME, version = 2)
        openMixTab()
        waitFor { false }
        assertTrue(string(R.string.emoji_kitchen_update_helper) in texts())
        assertTrue(EmojiKitchenTest.FakeHelper.listRequests.isEmpty())
    }

    @Test fun noTabIfSwitchedOff() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_EMOJI_KITCHEN_STICKERS, false) }
        openEmojiKeyboard()
        assertNull(tab(EmojiCategory.Category.KITCHEN))
        assertNotNull(tab(EmojiCategory.Category.EMOTICONS))
        latinIME.prefs().edit { putBoolean(Settings.PREF_EMOJI_KITCHEN_STICKERS, true) }
    }
}
