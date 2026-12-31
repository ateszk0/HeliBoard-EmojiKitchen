// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.Manifest
import android.content.Context
import android.net.Uri
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.ai.AiModel
import helium314.keyboard.latin.ai.AiRuntime
import helium314.keyboard.latin.ai.ModelProvider
import helium314.keyboard.latin.common.Constants
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Dictates into a field, starting at the real keyboard. Fakes stand in for microphone and model. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowInputMethodService::class,
    ShadowInputMethodManager2::class,
    ShadowLocaleManagerCompat::class,
])
class DictationTest {
    private lateinit var latinIME: LatinIME
    private var controller: ActivityController<DictationActivity>? = null
    private val recognized = mutableListOf<FloatArray>()
    private var answer: String? = " holnap jövök."
    private var speech = true
    private var microphoneFails = false
    private var endless = false // the speaker does not stop
    private var thinking: CountDownLatch? = null // the model takes until this is released
    private val realLoader = SpeechRuntime.loader
    private val realMicrophone = DictationActivity.openMicrophone
    private val realSupported = AiRuntime.isSupported

    @BeforeTest fun setUp() {
        ShadowInputMethodService.reset()
        latinIME = Robolectric.setupService(LatinIME::class.java)
        val view = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        KeyboardSwitcher.getInstance().reloadMainKeyboard()
        latinIME.updateSuggestionStripView(view)
        ShadowInputMethodService.packageName = CHAT
        AiRuntime.isSupported = { true }
        SpeechRuntime.releaseNow()
        SpeechRuntime.loader = { _, _ ->
            object : SpeechRecognition {
                override fun transcribe(samples: FloatArray): String? {
                    recognized.add(samples)
                    thinking?.await(10, TimeUnit.SECONDS)
                    return answer
                }
                override fun cancel() {}
                override fun close() {}
            }
        }
        DictationActivity.openMicrophone = {
            if (microphoneFails) throw IllegalStateException("busy")
            object : AudioSource {
                var pieces = 0
                override fun read(buffer: ShortArray): Int {
                    if (endless) Thread.sleep(5) else if (++pieces > 30) return 0
                    buffer.fill(if (speech && pieces <= 10) 8000 else 0)
                    return buffer.size
                }
                override fun close() {}
            }
        }
        SpeechModel.preparePartial(latinIME)
        SpeechModel.file(latinIME).writeText("model")
        shadowOf(latinIME.application).grantPermissions(Manifest.permission.RECORD_AUDIO)
    }

    @AfterTest fun tearDown() {
        controller?.destroy()
        controller = null
        SpeechRuntime.releaseNow()
        SpeechRuntime.loader = realLoader
        DictationActivity.openMicrophone = realMicrophone
        AiRuntime.isSupported = realSupported
        SpeechModel.delete(latinIME)
        SpeechModel.expected = AiModel.Expected(SpeechModel.SIZE, SpeechModel.SHA256)
    }

    private fun type(text: String) {
        ShadowInputMethodService.text = text
        ShadowInputMethodService.selectionStart = text.length
        ShadowInputMethodService.selectionEnd = text.length
        latinIME.onUpdateSelection(-1, -1, text.length, text.length, -1, -1)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun pressKey() {
        latinIME.onEvent(Event.createSoftwareKeypressEvent(KeyCode.DICTATION, 0,
            Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun open(): DictationActivity {
        pressKey()
        val intent = assertNotNull(shadowOf(latinIME.application).nextStartedActivity)
        assertEquals(DictationActivity::class.java.name, intent.component!!.className)
        controller = Robolectric.buildActivity(DictationActivity::class.java, intent).setup()
        return controller!!.get()
    }

    private fun await(condition: () -> Boolean) {
        repeat(300) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
    }

    private fun DictationActivity.button(id: Int) = findViewById<Button>(id)!!
    private val DictationActivity.message get() = findViewById<TextView>(R.id.dictation_message)!!.text.toString()
    private val View.shown get() = visibility == View.VISIBLE

    private fun backToChat() {
        latinIME.onStartInput(EditorInfo().apply { packageName = CHAT; inputType = InputType.TYPE_CLASS_TEXT }, true)
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
    }

    @Test fun whatIsSaidIsInserted() {
        type("Szia!")
        val window = open()
        await { window.isFinishing }
        assertTrue(window.isFinishing)
        backToChat()
        assertEquals("Szia! Holnap jövök.", ShadowInputMethodService.text)
        // one second of speech with a little around it
        assertEquals(Recorder.SAMPLE_RATE * 14 / 10, recognized.single().size)
    }

    @Test fun silenceIsNotTranscribed() {
        speech = false
        type("Szia!")
        val window = open()
        await { window.message == window.getString(R.string.dictation_nothing) }
        assertEquals(window.getString(R.string.dictation_nothing), window.message)
        assertTrue(recognized.isEmpty())
        assertFalse(window.isFinishing)
        // try again, this time with something
        speech = true
        window.button(R.id.dictation_done).performClick()
        await { window.isFinishing }
        backToChat()
        assertEquals("Szia! Holnap jövök.", ShadowInputMethodService.text)
    }

    @Test fun failuresAreTold() {
        answer = null
        val window = open()
        await { window.message == window.getString(R.string.dictation_failed) }
        assertEquals(window.getString(R.string.dictation_failed), window.message)
        controller!!.destroy()
        microphoneFails = true
        val second = open()
        await { second.message == second.getString(R.string.dictation_failed) }
        assertEquals(second.getString(R.string.dictation_failed), second.message)
    }

    @Test fun cancelWhileListeningInsertsNothing() {
        endless = true
        type("Szia!")
        val window = open()
        assertEquals(window.getString(R.string.dictation_listening), window.message)
        window.button(R.id.dictation_cancel).performClick()
        assertTrue(window.isFinishing)
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        backToChat()
        assertEquals("Szia!", ShadowInputMethodService.text)
        assertTrue(recognized.isEmpty())
    }

    @Test fun cancelWhileWritingDownInsertsNothing() {
        val latch = CountDownLatch(1)
        thinking = latch
        type("Szia!")
        val window = open()
        await { recognized.isNotEmpty() }
        assertEquals(window.getString(R.string.dictation_transcribing), window.message)
        window.button(R.id.dictation_cancel).performClick()
        latch.countDown()
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        backToChat()
        assertEquals("Szia!", ShadowInputMethodService.text)
    }

    @Test fun doneStopsListening() {
        endless = true
        type("Szia!")
        val window = open()
        Thread.sleep(100)
        window.button(R.id.dictation_done).performClick()
        await { window.isFinishing }
        assertTrue(window.isFinishing)
        backToChat()
        assertEquals("Szia! Holnap jövök.", ShadowInputMethodService.text)
    }

    @Test fun withoutPermissionItAsksForIt() {
        shadowOf(latinIME.application).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val window = open()
        assertEquals(window.getString(R.string.dictation_no_permission), window.message)
        assertTrue(window.button(R.id.dictation_permission).shown)
        assertEquals(Manifest.permission.RECORD_AUDIO,
            assertNotNull(shadowOf(window).lastRequestedPermission).requestedPermissions.single())
        assertTrue(recognized.isEmpty())
    }

    @Test fun withoutModelItOffersToGetOne() {
        SpeechModel.delete(latinIME)
        val window = open()
        assertEquals(window.getString(R.string.dictation_no_model), window.message)
        assertTrue(window.button(R.id.dictation_download).shown)
        assertFalse(window.button(R.id.dictation_done).shown)
        window.button(R.id.dictation_download).performClick() // there is no helper app here
        assertEquals(window.getString(R.string.emoji_kitchen_no_helper), window.message)
    }

    @Test fun passwordsCanNotBeDictated() {
        ShadowInputMethodService.currentInputType =
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val info = EditorInfo().apply { packageName = CHAT; inputType = ShadowInputMethodService.currentInputType }
        latinIME.onStartInput(info, false)
        latinIME.onStartInputView(info, false)
        shadowOf(Looper.getMainLooper()).idle()
        while (shadowOf(latinIME.application).nextStartedActivity != null) { /* anything from before */ }
        pressKey()
        assertNull(shadowOf(latinIME.application).nextStartedActivity)
    }

    @Test fun theSpeechModelIsStoredAndCheckedByTheProvider() {
        SpeechModel.delete(latinIME)
        val content = "speech model".toByteArray()
        val hash = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
        SpeechModel.expected = AiModel.Expected(content.size.toLong(), hash)
        val context: Context = ApplicationProvider.getApplicationContext()
        val authority = "helium314.keyboard.emojikitchen.model"
        Robolectric.buildContentProvider(ModelProvider::class.java).create(authority)
        fun uri(path: String) = Uri.parse("content://$authority/$path")
        fun state(path: String) = context.contentResolver.query(uri(path), null, null, null, null)!!.use {
            it.moveToFirst()
            it.getLong(0) to it.getInt(1)
        }
        context.contentResolver.openOutputStream(uri("part/speech"), "wt")!!.use { it.write(content, 0, 6) }
        assertEquals(6L to 0, state("state/speech"))
        assertEquals(0L to 0, state("state")) // the writing assistant's model is another one
        context.contentResolver.openOutputStream(uri("part/speech"), "wa")!!
            .use { it.write(content, 6, content.size - 6) }
        assertTrue(context.contentResolver.call(uri(""), "install", "speech", null)!!.getBoolean("installed"))
        assertContentEquals(content, SpeechModel.file(context).readBytes())
        assertEquals(0L to 1, state("state/speech"))
        assertNull(AiModel.current(context))
        assertFalse(AiModel.downloaded(context, AiModel.Choice.QWEN_4B).exists())
    }
    private companion object {
        const val CHAT = "com.example.chat"
    }
}
