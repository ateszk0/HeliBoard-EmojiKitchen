// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.ai

import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.llm.LlamaEngine.Message
import helium314.keyboard.llm.LlamaEngine.Status
import helium314.keyboard.llm.TextListener
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Rewrites text of a field, starting at the real keyboard. A fake stands in for the model. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowInputMethodService::class,
    ShadowInputMethodManager2::class,
    ShadowLocaleManagerCompat::class,
])
class AiWriterTest {
    private lateinit var latinIME: LatinIME
    private var controller: ActivityController<AiRewriteActivity>? = null
    private val model = FakeModel()
    private val realLoader = AiRuntime.loader
    private val realSupported = AiRuntime.isSupported

    private class FakeModel : TextModel {
        var pieces = listOf("Szia, ", "holnap ", "nem tudok menni.")
        var status = Status.DONE
        val requests = mutableListOf<List<Message>>()
        override fun generate(messages: List<Message>, maxTokens: Int, listener: TextListener): Status {
            requests.add(messages)
            for (piece in pieces) if (!listener.onText(piece.toByteArray())) return Status.CANCELLED
            return status
        }
        override fun cancel() {}
        override fun close() {}
    }

    @BeforeTest fun setUp() {
        ShadowInputMethodService.reset()
        latinIME = Robolectric.setupService(LatinIME::class.java)
        val view = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        KeyboardSwitcher.getInstance().reloadMainKeyboard()
        latinIME.updateSuggestionStripView(view)
        AiRuntime.releaseNow()
        AiRuntime.loader = { _, _ -> model }
        AiRuntime.isSupported = { true }
        addModel()
        ShadowInputMethodService.packageName = CHAT
    }

    @AfterTest fun tearDown() {
        controller?.destroy()
        controller = null
        AiRuntime.releaseNow()
        AiRuntime.loader = realLoader
        AiRuntime.isSupported = realSupported
        File(latinIME.noBackupFilesDir, "ai").deleteRecursively()
    }

    private fun addModel(choice: AiModel.Choice = AiModel.Choice.QWEN_4B) {
        AiModel.preparePartial(latinIME, choice)
        AiModel.downloaded(latinIME, choice).writeText("GGUF")
    }

    /** the card of a model on the page with all of them */
    private fun AiRewriteActivity.card(id: String) = window.decorView.findViewWithTag<View>(id)!!

    /** opens the list of models, picks one and returns */
    private fun AiRewriteActivity.pickModel(id: String) {
        button(R.id.ai_model).performClick()
        card(id).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        button(R.id.ai_models_back).performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun type(text: String, selectionStart: Int = text.length, selectionEnd: Int = selectionStart) {
        ShadowInputMethodService.text = text
        ShadowInputMethodService.selectionStart = selectionStart
        ShadowInputMethodService.selectionEnd = selectionEnd
        latinIME.onUpdateSelection(-1, -1, selectionStart, selectionEnd, -1, -1)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun pressKey() {
        latinIME.onEvent(Event.createSoftwareKeypressEvent(KeyCode.AI_WRITER, 0,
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

    /** presses the key and shows the window it asks for */
    private fun open(): AiRewriteActivity {
        pressKey()
        val intent = assertNotNull(shadowOf(latinIME.application).nextStartedActivity)
        assertEquals(AiRewriteActivity::class.java.name, intent.component!!.className)
        controller = Robolectric.buildActivity(AiRewriteActivity::class.java, intent).setup()
        return controller!!.get()
    }

    private fun AiRewriteActivity.button(id: Int) = findViewById<Button>(id)!!
    private fun AiRewriteActivity.label(id: Int) = findViewById<TextView>(id)!!
    private val View.shown get() = generateSequence(this) { it.parent as? View }.all { it.visibility == View.VISIBLE }

    private fun AiRewriteActivity.choose(action: AiAction) {
        button(action.buttonId).performClick()
        await { button(action.buttonId).isEnabled && !button(R.id.ai_stop).shown }
    }

    /** types an own instruction and sends it */
    private fun AiRewriteActivity.ask(instruction: String) {
        findViewById<EditText>(R.id.ai_own).setText(instruction)
        button(R.id.ai_send).performClick()
        await { !button(R.id.ai_stop).shown && button(R.id.ai_send).isEnabled }
    }

    /** the buttons of the last used instructions */
    private fun AiRewriteActivity.recent() = findViewById<LinearLayout>(R.id.ai_recent)
        .let { row -> List(row.childCount) { row.getChildAt(it) as Button } }

    /** presses replace and returns to the chat */
    private fun AiRewriteActivity.replace() {
        assertTrue(button(R.id.ai_replace).isEnabled)
        button(R.id.ai_replace).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(isFinishing)
        latinIME.onStartInput(EditorInfo().apply { packageName = CHAT; inputType = InputType.TYPE_CLASS_TEXT }, true)
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
    }

    private fun clipboard() = (latinIME.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
        .primaryClip?.getItemAt(0)?.text?.toString()

    @Test fun theWholeTextIsRewritten() {
        type("szia holnap nem tudok menni")
        val window = open()
        assertEquals("szia holnap nem tudok menni", window.label(R.id.ai_original).text.toString())
        window.choose(AiAction.FIX)
        assertEquals("szia holnap nem tudok menni", model.requests.single().last().content)
        assertEquals("Szia, holnap nem tudok menni.", window.label(R.id.ai_result).text.toString())
        assertEquals(window.getString(R.string.ai_check_result), window.label(R.id.ai_message).text.toString())
        assertFalse(window.label(R.id.ai_warning).shown)
        window.replace()
        assertEquals("Szia, holnap nem tudok menni.", ShadowInputMethodService.text)
    }

    @Test fun aCursorInTheMiddleStillReplacesAll() {
        type("szia holnap nem tudok menni", 5)
        val window = open()
        window.choose(AiAction.FIX)
        window.replace()
        assertEquals("Szia, holnap nem tudok menni.", ShadowInputMethodService.text)
    }

    @Test fun onlyTheSelectionIsRewritten() {
        type("Anna! nem jo. Üdv", 6, 12)
        model.pieces = listOf("Nem jó")
        val window = open()
        assertEquals("nem jo", window.label(R.id.ai_original).text.toString())
        window.choose(AiAction.FIX)
        window.replace()
        assertEquals("Anna! Nem jó. Üdv", ShadowInputMethodService.text)
    }

    @Test fun aChangedTextIsNotOverwritten() {
        type("az eredeti szöveg")
        val window = open()
        window.choose(AiAction.FORMAL)
        type("valami egészen más")
        window.replace()
        assertEquals("valami egészen más", ShadowInputMethodService.text)
        assertEquals("Szia, holnap nem tudok menni.", clipboard())
    }

    @Test fun theResultCanBeCopied() {
        type("szoveg")
        val window = open()
        window.choose(AiAction.TO_ENGLISH)
        window.button(R.id.ai_copy).performClick()
        assertEquals("Szia, holnap nem tudok menni.", clipboard())
    }

    @Test fun aChangedDayGivesAWarning() {
        type("The meeting is on Thursday")
        model.pieces = listOf("A találkozó hétfőn lesz")
        val window = open()
        window.choose(AiAction.TO_HUNGARIAN)
        assertTrue(window.label(R.id.ai_warning).shown)
        assertEquals(window.getString(R.string.ai_differs), window.label(R.id.ai_warning).text.toString())
    }

    @Test fun anIncompleteAnswerCanNotReplaceTheText() {
        type("egy szöveg")
        model.status = Status.CUT_OFF
        val window = open()
        window.choose(AiAction.SHORT)
        assertFalse(window.button(R.id.ai_replace).isEnabled)
        assertTrue(window.button(R.id.ai_copy).isEnabled)
        assertEquals(window.getString(R.string.ai_cut_off), window.label(R.id.ai_warning).text.toString())
    }

    @Test fun aModelWhichDoesNotLoadIsReported() {
        type("egy szöveg")
        AiRuntime.loader = { _, _ -> null }
        val window = open()
        window.choose(AiAction.FIX)
        assertEquals(window.getString(R.string.ai_failed), window.label(R.id.ai_message).text.toString())
        assertFalse(window.button(R.id.ai_replace).isEnabled)
    }

    @Test fun aCrashingModelIsReported() {
        type("egy szöveg")
        AiRuntime.loader = { _, _ -> throw OutOfMemoryError() }
        val window = open()
        window.choose(AiAction.FIX)
        assertEquals(window.getString(R.string.ai_failed), window.label(R.id.ai_message).text.toString())
    }

    @Test fun withoutAModelTheWindowOffersToGetOne() {
        File(latinIME.noBackupFilesDir, "ai").deleteRecursively()
        type("egy szöveg")
        val window = open()
        assertFalse(window.button(R.id.ai_fix).shown)
        assertTrue(window.button(R.id.ai_download).shown)
        assertFalse(window.button(R.id.ai_import).shown) // on the page of the models
        assertEquals(window.getString(R.string.ai_no_model), window.label(R.id.ai_message).text.toString())
        window.button(R.id.ai_model).performClick()
        assertTrue(window.button(R.id.ai_import).shown)
        for (choice in AiModel.Choice.entries)
            assertFalse(window.card(choice.id).findViewById<View>(R.id.ai_delete).shown)
        window.button(R.id.ai_models_back).performClick()
        assertFalse(window.button(R.id.ai_import).shown)
        // no helper app in this test
        window.button(R.id.ai_download).performClick()
        assertEquals(window.getString(R.string.emoji_kitchen_no_helper), window.label(R.id.ai_message).text.toString())
        assertNull(shadowOf(window).nextStartedActivityForResult?.intent?.component?.takeIf {
            it.packageName != latinIME.packageName
        })
    }

    @Test fun theModelCanBeChosen() {
        addModel(AiModel.Choice.QWEN_9B)
        val loaded = mutableListOf<String>()
        AiRuntime.loader = { _, file -> loaded.add(file.name); model }
        type("egy szöveg")
        val window = open()
        assertTrue("Qwen3.5 4B" in window.button(R.id.ai_model).contentDescription)
        window.choose(AiAction.FIX)
        window.pickModel("qwen9b")
        assertTrue("Qwen3.5 9B" in window.button(R.id.ai_model).contentDescription)
        assertFalse(window.label(R.id.ai_result).shown) // that was the other model's answer
        window.choose(AiAction.FIX)
        assertEquals(listOf("model.gguf", "qwen9b.gguf"), loaded)
    }

    @Test fun aChosenModelWhichIsMissingCanBeDownloaded() {
        type("egy szöveg")
        val window = open()
        assertFalse(window.button(R.id.ai_download).shown)
        window.pickModel("nemotron")
        assertFalse(window.button(R.id.ai_fix).shown)
        assertTrue(window.button(R.id.ai_download).shown)
        assertEquals(window.getString(R.string.ai_model_missing), window.label(R.id.ai_message).text.toString())
        window.pickModel("llm")
        assertTrue(window.button(R.id.ai_fix).shown)
        assertFalse(window.button(R.id.ai_download).shown)
        assertEquals("llm", AiModel.selected(latinIME))
    }

    @Test fun theModelsPageShowsWhatIsThereAndDeletes() {
        type("egy szöveg")
        AiModel.preparePartial(latinIME, AiModel.Choice.NEMOTRON).writeText("GG")
        val window = open()
        window.button(R.id.ai_model).performClick()
        fun shown(id: String, view: Int) = window.card(id).findViewById<View>(view).shown
        assertTrue(shown("llm", R.id.ai_delete))
        assertFalse(shown("llm", R.id.ai_get))
        assertFalse(shown("qwen9b", R.id.ai_delete))
        assertTrue(shown("qwen9b", R.id.ai_get))
        assertTrue(shown("nemotron", R.id.ai_delete)) // the unfinished download
        assertFalse(window.card(AiModel.OWN).shown)
        window.card("llm").findViewById<View>(R.id.ai_delete).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(AiModel.downloaded(latinIME, AiModel.Choice.QWEN_4B).isFile)
        assertTrue(shown("llm", R.id.ai_get))
        window.onBackPressedDispatcher.onBackPressed() // leaves the page, not the assistant
        assertFalse(window.isFinishing)
        assertTrue(window.button(R.id.ai_download).shown)
    }

    @Test fun tooLongTextsAreRefused() {
        type("a".repeat(AiAction.MAX_CHARACTERS + 100))
        val window = open()
        assertFalse(window.button(R.id.ai_fix).isEnabled)
        assertEquals(window.getString(R.string.ai_too_long, AiAction.MAX_CHARACTERS),
            window.label(R.id.ai_message).text.toString())
    }

    @Test fun anEmptyFieldOnlyExplains() {
        type("")
        val window = open()
        assertFalse(window.button(R.id.ai_fix).shown)
        assertEquals(window.getString(R.string.ai_no_text), window.label(R.id.ai_message).text.toString())
    }

    @Test fun anOwnInstructionIsCarriedOutOnTheText() {
        type("The meeting is on Thursday")
        model.pieces = listOf("A találkozó hétfőn lesz")
        val window = open()
        val own = window.findViewById<EditText>(R.id.ai_own)
        assertEquals(OwnPrompt.FIELD, own.privateImeOptions)
        assertFalse(window.button(R.id.ai_send).isEnabled)
        own.setText("  Írd át magyarra, de legyen hétfő ")
        own.onEditorAction(EditorInfo.IME_ACTION_SEND) // the key of the keyboard
        await { !window.button(R.id.ai_stop).shown && window.button(R.id.ai_replace).isEnabled }
        assertEquals("Írd át magyarra, de legyen hétfő\n\nText:\nThe meeting is on Thursday",
            model.requests.single().last().content)
        assertFalse(window.label(R.id.ai_warning).shown) // the change was asked for
        assertEquals(window.getString(R.string.ai_replace), window.button(R.id.ai_replace).text.toString())
        window.replace()
        assertEquals("A találkozó hétfőn lesz", ShadowInputMethodService.text)
    }

    @Test fun anEmptyFieldTakesAnOwnInstruction() {
        type("")
        model.pieces = listOf("Boldog születésnapot!")
        val window = open()
        window.ask("Írj születésnapi köszöntőt")
        assertEquals("Írj születésnapi köszöntőt", model.requests.single().last().content)
        assertEquals(window.getString(R.string.ai_check_result), window.label(R.id.ai_message).text.toString())
        assertEquals(window.getString(R.string.ai_insert), window.button(R.id.ai_replace).text.toString())
        window.button(R.id.ai_redo).performClick()
        await { !window.button(R.id.ai_stop).shown && window.button(R.id.ai_replace).isEnabled }
        assertEquals(List(2) { "Írj születésnapi köszöntőt" }, model.requests.map { it.last().content })
        window.replace()
        assertEquals("Boldog születésnapot!", ShadowInputMethodService.text)
    }

    @Test fun theLastInstructionsAreOneTapAway() {
        type("egy szöveg")
        var window = open()
        assertTrue(window.recent().isEmpty())
        window.ask("Legyen vers")
        window.ask("Legyen rövidebb")
        window.ask("Legyen vers") // moves to the front, no second button
        assertEquals(listOf("Legyen vers", "Legyen rövidebb"), window.recent().map { it.text.toString() })
        assertFalse(window.recent().first().shown) // the answer needs the room
        controller!!.destroy()

        window = open()
        assertTrue(window.recent().first().shown)
        model.requests.clear()
        window.recent()[1].performClick()
        await { !window.button(R.id.ai_stop).shown && window.button(R.id.ai_replace).isEnabled }
        assertEquals("Legyen rövidebb\n\nText:\negy szöveg", model.requests.single().last().content)
        window.recent()[1].performLongClick()
        assertEquals(listOf("Legyen rövidebb"), window.recent().map { it.text.toString() })
        assertEquals(listOf("Legyen rövidebb"), OwnPrompt.recent(latinIME))
    }

    @Test fun theAssistantDoesNotOpenFromItsOwnField() {
        type("egy szöveg")
        while (shadowOf(latinIME.application).nextStartedActivity != null) { /* anything from before */ }
        ShadowInputMethodService.privateImeOptions = OwnPrompt.FIELD
        pressKey()
        assertNull(shadowOf(latinIME.application).nextStartedActivity)
    }

    @Test fun otherPhonesAreToldSo() {
        AiRuntime.isSupported = { false }
        type("egy szöveg")
        val window = open()
        assertFalse(window.button(R.id.ai_fix).shown)
        assertFalse(window.button(R.id.ai_download).shown)
        assertEquals(window.getString(R.string.ai_not_supported), window.label(R.id.ai_message).text.toString())
    }

    @Test fun passwordsAreNotRead() {
        ShadowInputMethodService.currentInputType =
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val info = EditorInfo().apply { packageName = CHAT; inputType = ShadowInputMethodService.currentInputType }
        latinIME.onStartInput(info, false)
        latinIME.onStartInputView(info, false)
        shadowOf(Looper.getMainLooper()).idle()
        type("titkos")
        while (shadowOf(latinIME.application).nextStartedActivity != null) { /* anything from before */ }
        pressKey()
        val started: Intent? = shadowOf(latinIME.application).nextStartedActivity
        assertNull(started)
    }

    private companion object {
        const val CHAT = "com.example.chat"
    }
}
