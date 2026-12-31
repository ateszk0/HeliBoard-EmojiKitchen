// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.accents

import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ToolbarKey
import helium314.keyboard.latin.utils.getEnabledToolbarKeys
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.upgradeToolbarPrefs
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The accent key of the real keyboard with the real model. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowInputMethodService::class,
    ShadowInputMethodManager2::class,
    ShadowLocaleManagerCompat::class,
])
class AccentRestorerTest {
    private lateinit var latinIME: LatinIME

    @BeforeTest fun setUp() {
        ShadowInputMethodService.reset()
        latinIME = Robolectric.setupService(LatinIME::class.java)
        val view = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        KeyboardSwitcher.getInstance().reloadMainKeyboard()
        latinIME.updateSuggestionStripView(view)
        ShadowInputMethodService.packageName = "com.example.chat"
    }

    private fun type(text: String, selectionStart: Int = text.length, selectionEnd: Int = selectionStart) {
        ShadowInputMethodService.text = text
        ShadowInputMethodService.selectionStart = selectionStart
        ShadowInputMethodService.selectionEnd = selectionEnd
        latinIME.onUpdateSelection(-1, -1, selectionStart, selectionEnd, -1, -1)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun pressKey() {
        latinIME.onEvent(Event.createSoftwareKeypressEvent(KeyCode.ACCENTS, 0,
            Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false))
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** presses the key and waits until the model is done */
    private fun restore(expected: String) {
        pressKey()
        repeat(1000) {
            shadowOf(Looper.getMainLooper()).idle()
            if (ShadowInputMethodService.text == expected) return
            Thread.sleep(10)
        }
        assertEquals(expected, ShadowInputMethodService.text)
    }

    @Test fun theTextGetsItsAccentsAndASecondPressTakesThemBack() {
        type(PLAIN)
        restore(ACCENTED)
        assertEquals(ACCENTED.length, ShadowInputMethodService.cursor)
        pressKey()
        assertEquals(PLAIN, ShadowInputMethodService.text)
    }

    @Test fun theCursorStaysWhereItWas() {
        type(PLAIN, 8)
        restore(ACCENTED)
        assertEquals(8, ShadowInputMethodService.cursor)
    }

    @Test fun onlyTheSelectionIsChanged() {
        type("szoveg: $PLAIN", 8, 8 + PLAIN.length)
        restore("szoveg: $ACCENTED")
    }

    @Test fun passwordsStay() {
        ShadowInputMethodService.currentInputType =
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val info = EditorInfo().apply { packageName = "com.example.chat"; inputType = ShadowInputMethodService.currentInputType }
        latinIME.onStartInput(info, false)
        latinIME.onStartInputView(info, false)
        shadowOf(Looper.getMainLooper()).idle()
        type(PLAIN)
        pressKey()
        Thread.sleep(300)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(PLAIN, ShadowInputMethodService.text)
    }

    @Test fun keyIsAddedToAnExistingToolbar() {
        val prefs = latinIME.prefs()
        prefs.edit { putString(Settings.PREF_TOOLBAR_KEYS, "SETTINGS:true|AI_WRITER:true|UNDO:false") }
        upgradeToolbarPrefs(prefs)
        assertEquals(listOf(ToolbarKey.SETTINGS, ToolbarKey.AI_WRITER, ToolbarKey.ACCENTS),
            getEnabledToolbarKeys(prefs).take(3))
    }

    private companion object {
        const val PLAIN = "udv, a hetfoi megbeszeles elmarad"
        const val ACCENTED = "üdv, a hétfői megbeszélés elmarad"
    }
}
