// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.smart

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.smart.ClipEntity.Type
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowInputMethodService::class,
    ShadowInputMethodManager2::class,
    ShadowLocaleManagerCompat::class,
])
class SmartClipboardTest {
    private lateinit var latinIME: LatinIME
    private lateinit var view: View

    @BeforeTest fun setUp() {
        ShadowInputMethodService.reset()
        latinIME = Robolectric.setupService(LatinIME::class.java)
        view = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        KeyboardSwitcher.getInstance().reloadMainKeyboard()
        latinIME.updateSuggestionStripView(view)
        latinIME.onUpdateSelection(-1, -1, 0, 0, -1, -1)
    }

    private fun parts(text: String) = ClipEntities.find(text).map { it.type to it.value }

    @Test fun findsTheParts() {
        assertEquals(listOf(Type.CODE to "482913"), parts("Az OTP Bank belépési kódja: 482913. 5 percig érvényes."))
        assertEquals(listOf(Type.CODE to "482913"), parts("G-482913 is your verification code."))
        assertEquals(listOf(Type.CODE to "123456"), parts("123 456 a kódod"))
        assertEquals(
            listOf(Type.PHONE to "+36 30 123 4567", Type.EMAIL to "kiss.anna@example.co.hu"),
            parts("Írj ide: kiss.anna@example.co.hu, vagy hívj: +36 30 123 4567.")
        )
        assertEquals(listOf(Type.PHONE to "06-1/234-5678"), parts("Tel.: 06-1/234-5678"))
        assertEquals(listOf(Type.PHONE to "30/123-4567"), parts("a számom 30/123-4567"))
        assertEquals(listOf(Type.LINK to "https://example.com/a_(b)?q=1234"), parts("(lásd https://example.com/a_(b)?q=1234)."))
        assertEquals(listOf(Type.ACCOUNT to "11773016-01234567"), parts("Számlaszám: 11773016-01234567"))
        assertEquals(listOf(Type.ACCOUNT to "HU42 1177 3016 1111 1018 0000 0000"),
            parts("IBAN: HU42 1177 3016 1111 1018 0000 0000"))
        assertEquals(listOf(Type.ADDRESS to "1051 Budapest, Kossuth Lajos utca 12/b"),
            parts("Cím: 1051 Budapest, Kossuth Lajos utca 12/b, 2. emelet"))
    }

    @Test fun ordinaryNumbersAreLeftAlone() {
        assertEquals(emptyList(), parts("2026-ban 12500 Ft volt, 10:30-kor."))
        assertEquals(emptyList(), parts("A kód ára 12500 Ft"))
        assertEquals(emptyList(), parts("IBAN: HU00 1177 3016 1111 1018 0000 0000")) // wrong check digits
        assertEquals(emptyList(), parts("Semmi különös."))
    }

    private fun copy(text: String) {
        val clip = ClipData.newPlainText("", text)
        val manager = latinIME.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(clip)
        // the simulated clipboard stamps the time since the start of the test, the keyboard would take that as old
        ClipDescription::class.java.getDeclaredMethod("setTimestamp", Long::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .invoke(manager.primaryClip!!.description, System.currentTimeMillis())
    }

    private fun showSuggestion() {
        latinIME.setNeutralSuggestionStrip()
        ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS)
    }

    private fun views(parent: View): List<View> =
        listOf(parent) + if (parent is ViewGroup) (0 until parent.childCount).flatMap { views(parent.getChildAt(it)) } else emptyList()

    private fun chips() = views(view).filter { it.id == R.id.smart_clip_chip }.map { it as TextView }

    private fun wholeText() = views(view).filter { it.id == R.id.clipboard_suggestion_text }

    @Test fun partsAreOfferedAndInsertedOnTheirOwn() {
        copy("A kódod 482913, info: https://www.example.com/x")
        showSuggestion()
        assertEquals(listOf("🔑 482913", "🔗 example.com/x"), chips().map { it.text.toString() })
        assertEquals(1, wholeText().size)
        chips().first().performClick()
        assertEquals("482913", ShadowInputMethodService.text)
    }

    @Test fun numberFieldGetsTheNumberOnly() {
        ShadowInputMethodService.currentInputType = InputType.TYPE_CLASS_NUMBER
        copy("A kódod 482913, info: https://www.example.com/x")
        showSuggestion()
        assertEquals(listOf("🔑 482913"), chips().map { it.text.toString() })
        assertTrue(wholeText().isEmpty())
    }

    @Test fun noChipIfTheWholeTextIsThePart() {
        copy("+36 30 123 4567")
        showSuggestion()
        assertEquals(emptyList(), chips())
        assertEquals(1, wholeText().size)
    }
}
