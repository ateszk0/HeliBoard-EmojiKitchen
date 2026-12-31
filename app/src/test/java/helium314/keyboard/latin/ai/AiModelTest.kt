// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.ai

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.llm.LlamaEngine
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowApplicationPackageManager
import org.robolectric.shadows.ShadowBinder
import java.io.File
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The model file: how the helper app stores it, and picking one's own. */
@RunWith(RobolectricTestRunner::class)
class AiModelTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val content = "GGUF and some more".toByteArray()
    private val state get() = Uri.parse("content://$AUTHORITY/state")
    private val part get() = Uri.parse("content://$AUTHORITY/part")

    @BeforeTest fun setUp() {
        val hash = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
        AiModel.expected = AiModel.Expected(content.size.toLong(), hash)
        Robolectric.buildContentProvider(ModelProvider::class.java).create(AUTHORITY)
    }

    @AfterTest fun tearDown() {
        AiModel.expected = AiModel.Expected(AiModel.SIZE, AiModel.SHA256)
        AiModel.delete(context)
        ShadowBinder.reset()
    }

    private fun write(bytes: ByteArray, mode: String) =
        context.contentResolver.openOutputStream(part, mode)!!.use { it.write(bytes) }

    private fun state() = context.contentResolver.query(state, null, null, null, null)!!.use {
        it.moveToFirst()
        it.getLong(0) to it.getInt(1)
    }

    private fun install() =
        context.contentResolver.call(Uri.parse("content://$AUTHORITY"), "install", null, null)!!
            .getBoolean("installed")

    @Test fun theDownloadIsStoredInPartsAndChecked() {
        assertEquals(0L to 0, state())
        write(content.copyOfRange(0, 5), "wt")
        assertEquals(5L to 0, state())
        assertFalse(install()) // not complete, but kept to continue
        assertEquals(5L to 0, state())
        write(content.copyOfRange(5, content.size), "wa")
        assertTrue(install())
        assertEquals(0L to 1, state())
        assertContentEquals(content, AiModel.current(context)!!.readBytes())
        assertTrue(AiModel.current(context)!!.path.startsWith(context.noBackupFilesDir.path))
        assertTrue(install()) // asking again is fine
    }

    @Test fun startingOverReplacesTheOldPart() {
        write("something else".toByteArray(), "wt")
        write(content, "wt")
        assertTrue(install())
    }

    @Test fun aDamagedDownloadIsNotUsed() {
        write(content.copyOf().also { it[7] = 'x'.code.toByte() }, "wt")
        assertFalse(install())
        assertEquals(0L to 0, state())
        assertNull(AiModel.current(context))
        write(content + content, "wt")
        assertFalse(install())
        assertEquals(0L to 0, state())
    }

    @Test fun nothingButTheDownloadCanBeWritten() {
        assertFailsWith<Exception> { context.contentResolver.openOutputStream(part, "w") }
        assertFailsWith<Exception> {
            context.contentResolver.openOutputStream(Uri.parse("content://$AUTHORITY/imported.gguf"), "wt")
        }
        assertFailsWith<Exception> { context.contentResolver.openInputStream(part) }
        assertNull(AiModel.current(context))
    }

    @Config(shadows = [OtherKey::class])
    @Test fun appsWithAnotherKeyGetNothing() {
        ShadowBinder.setCallingUid(12345)
        assertFailsWith<SecurityException> { write(content, "wt") }
        assertFailsWith<SecurityException> { state() }
        assertFailsWith<SecurityException> { install() }
        assertFalse(AiModel.partial(context).exists())
    }

    @Test fun anOwnModelIsUsedInstead() {
        write(content, "wt")
        assertTrue(install())
        val other = File(context.filesDir, "other.gguf").apply { writeText("GGUF mine") }
        assertTrue(AiModel.import(context, Uri.fromFile(other)))
        assertEquals("GGUF mine", AiModel.current(context)!!.readText())
        other.writeText("not a model")
        assertFalse(AiModel.import(context, Uri.fromFile(other)))
        assertEquals("GGUF mine", AiModel.current(context)!!.readText())
        other.writeText("GG")
        assertFalse(AiModel.import(context, Uri.fromFile(other)))
        assertFalse(AiModel.import(context, Uri.parse("file:///nowhere.gguf")))
        AiModel.delete(context)
        assertNull(AiModel.current(context))
    }

    @Test fun instructionsContainExamplesAndTheText() {
        for (action in AiAction.entries) {
            val messages = action.messages("a szövegem")
            assertEquals("system", messages.first().role)
            assertEquals("user", messages.last().role)
            assertEquals("a szövegem", messages.last().content)
            assertEquals(0, messages.size % 2)
        }
    }

    @Test fun statusesMatchTheNativeCode() {
        // the order is part of the interface of llm_jni.cpp
        assertEquals(listOf("DONE", "CANCELLED", "TOO_LONG", "FAILED", "CUT_OFF"), LlamaEngine.Status.entries.map { it.name })
    }

    /** Robolectric reports matching signatures for any two uids, so make them differ */
    @Implements(className = "android.app.ApplicationPackageManager", isInAndroidSdk = false)
    class OtherKey : ShadowApplicationPackageManager() {
        @Implementation
        override fun checkSignatures(uid1: Int, uid2: Int) = PackageManager.SIGNATURE_NO_MATCH
    }

    private companion object {
        const val AUTHORITY = "helium314.keyboard.emojikitchen.model"
    }
}
