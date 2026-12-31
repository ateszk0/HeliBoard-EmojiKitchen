// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.smart

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.Constants
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Types abbreviations into the real keyboard. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowInputMethodService::class,
    ShadowInputMethodManager2::class,
    ShadowLocaleManagerCompat::class,
])
class SnippetsTest {
    private lateinit var latinIME: LatinIME
    private lateinit var chips: LinearLayout

    private val date = GregorianCalendar(2026, Calendar.DECEMBER, 31, 14, 5).time

    @BeforeTest fun setUp() {
        ShadowInputMethodService.reset()
        latinIME = Robolectric.setupService(LatinIME::class.java)
        val view = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        KeyboardSwitcher.getInstance().reloadMainKeyboard()
        latinIME.updateSuggestionStripView(view)
        chips = view.findViewById(R.id.smart_chips)
        latinIME.onUpdateSelection(-1, -1, 0, 0, -1, -1) // like a text field telling where its cursor is
        Snippets.save(latinIME, listOf(
            Snippet("cim", "Budapest, {kurzor} utca"),
            Snippet("@@", "valaki@example.com"),
            Snippet("vp", "Itt: {vágólap}"),
        ))
    }

    private fun press(text: String) = text.forEach {
        latinIME.onEvent(Event.createSoftwareKeypressEvent(it.code, 0,
            Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false))
    }.also { settle() }

    private fun settle() = ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS)

    private val chip: TextView? get() = chips.findViewById(R.id.smart_chip)

    private fun tapChip() {
        assertNotNull(chip).performClick()
        settle()
    }

    @Test fun findsTheAbbreviationBeforeTheCursor() {
        val snippets = listOf(Snippet("cim", "x"))
        assertEquals(SnippetMatch(snippets[0], 3, false), Snippets.find("az én cim", snippets))
        assertEquals(SnippetMatch(snippets[0], 4, true), Snippets.find("Cim ", snippets)) // capitalized, then space
        assertNull(Snippets.find("cim  ", snippets))
        assertNull(Snippets.find("lakcim", snippets))
        assertNull(Snippets.find("cim.", snippets))
        assertNull(Snippets.find("", snippets))
        assertTrue(Snippets.isValidTrigger("@@"))
        assertTrue(!Snippets.isValidTrigger("a") && !Snippets.isValidTrigger("a b"))
    }

    @Test fun fillsInThePlaceholders() {
        val hungarian = Snippets.expand("{dátum} {nap} {idő}: {vágólap}{kurzor}. {más}", date, Locale("hu")) { "ott" }
        assertEquals("2026. 12. 31. csütörtök 14:05: ott. {más}", hungarian.text)
        assertEquals(". {más}".length, hungarian.cursorFromEnd)
        val english = Snippets.expand("{weekday} {clipboard}", date, Locale.US) { "{date}" }
        assertEquals("Thursday {date}", english.text) // what was copied is not filled in again
        assertEquals(0, english.cursorFromEnd)
    }

    @Test fun chipReplacesTheAbbreviationAndPlacesTheCursor() {
        press("itt a cim")
        assertEquals(View.VISIBLE, chips.visibility)
        assertEquals("Budapest,  utca", assertNotNull(chip).text.toString())
        tapChip()
        assertEquals("itt a Budapest,  utca", ShadowInputMethodService.text)
        assertEquals("itt a Budapest, ".length, ShadowInputMethodService.selectionStart)
        assertEquals(View.GONE, chips.visibility)
    }

    @Test fun chipGoesAwayWithTheAbbreviation() {
        press("@@")
        assertEquals("valaki@example.com", assertNotNull(chip).text.toString())
        press("x")
        assertNull(chip)
        assertEquals(View.GONE, chips.visibility)
    }

    @Test fun abbreviationFollowedBySpaceKeepsTheSpace() {
        press("@@ ")
        tapChip()
        assertEquals("valaki@example.com ", ShadowInputMethodService.text)
    }

    @Test fun clipboardIsOnlyReadWhenInserting() {
        val clipboard = latinIME.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("", "titok"))
        press("vp")
        assertEquals("Itt: 📋", assertNotNull(chip).text.toString())
        tapChip()
        assertEquals("Itt: titok", ShadowInputMethodService.text)
    }

    @Test fun savedSnippetsCanBeLoaded() {
        assertEquals(listOf("cim", "@@", "vp"), Snippets.load(latinIME).map { it.trigger })
        Snippets.save(latinIME, emptyList())
        press("cim")
        assertNull(chip)
    }
}
