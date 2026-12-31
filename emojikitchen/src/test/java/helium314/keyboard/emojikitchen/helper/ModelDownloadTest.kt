// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ApplicationInfo
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.sun.net.httpserver.HttpServer
import helium314.keyboard.emojikitchen.helper.ModelDownloadService.Stage
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowApplicationPackageManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Downloading the model of the writing assistant, from a small server on this computer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [ModelDownloadTest.SameKey::class])
class ModelDownloadTest {
    private val content = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private lateinit var server: HttpServer
    private val ranges = mutableListOf<String?>()

    private var ignoreRange = false
    private var wrongRange = false
    private var cutAfter = -1 // the connection ends after this many bytes, once

    private val address get() = "http://127.0.0.1:${server.address.port}/start"

    @BeforeTest fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/start") { exchange ->
            exchange.responseHeaders.add("Location", "/file") // like the redirect to a file server
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/file") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            synchronized(ranges) { ranges.add(range) }
            val from = if (ignoreRange) 0 else range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            if (from > 0) {
                val first = if (wrongRange) 0 else from
                exchange.responseHeaders.add("Content-Range", "bytes $first-${content.size - 1}/${content.size}")
            }
            exchange.sendResponseHeaders(if (from > 0) 206 else 200, (content.size - from).toLong())
            val length = if (cutAfter >= 0) cutAfter.also { cutAfter = -1 } else content.size - from
            runCatching {
                exchange.responseBody.write(content, from, length)
                exchange.responseBody.flush()
            }
            exchange.close()
        }
        server.start()
        for (model in DownloadModel.entries) {
            model.url = address
            model.size = content.size.toLong()
        }
        ModelDownloadService.state = ModelDownloadService.State(Stage.IDLE)
    }

    @AfterTest fun tearDown() {
        server.stop(0)
        for ((model, original) in originals) {
            model.url = original.first
            model.size = original.second
        }
    }

    private val originals = DownloadModel.entries.associateWith { it.url to it.size }

    private class Target(start: ByteArray = ByteArray(0)) {
        var bytes = ByteArrayOutputStream().apply { write(start) }
        fun open(append: Boolean): ByteArrayOutputStream {
            if (!append) bytes = ByteArrayOutputStream()
            return bytes
        }
    }

    private fun download(target: Target, cancelled: () -> Boolean = { false }) = ModelDownload.download(
        address, content.size.toLong(), target.bytes.size().toLong(), target::open, {}, cancelled)

    @Test fun downloadsTheWholeFile() {
        val target = Target()
        assertTrue(download(target))
        assertContentEquals(content, target.bytes.toByteArray())
        assertEquals(listOf<String?>(null), ranges)
    }

    @Test fun continuesWhereItStopped() {
        val target = Target(content.copyOf(100_000))
        assertTrue(download(target))
        assertContentEquals(content, target.bytes.toByteArray())
        assertEquals(listOf<String?>("bytes=100000-"), ranges)
    }

    @Test fun startsOverIfTheServerSendsEverything() {
        ignoreRange = true
        val target = Target(ByteArray(1000))
        assertTrue(download(target))
        assertContentEquals(content, target.bytes.toByteArray())
    }

    @Test fun startsOverIfMoreThanTheFileIsThere() {
        val target = Target(ByteArray(content.size + 1))
        assertTrue(download(target))
        assertContentEquals(content, target.bytes.toByteArray())
    }

    @Test fun refusesAnotherPartThanAsked() {
        wrongRange = true
        val target = Target(content.copyOf(100_000))
        assertFailsWith<IOException> { download(target) }
        assertContentEquals(content.copyOf(100_000), target.bytes.toByteArray())
    }

    @Test fun aBrokenConnectionCanBeContinued() {
        cutAfter = 50_000
        val target = Target()
        assertFailsWith<IOException> { download(target) }
        assertTrue(target.bytes.size() < content.size)
        assertTrue(download(target))
        assertContentEquals(content, target.bytes.toByteArray())
    }

    @Test fun stopsWhenAsked() {
        val target = Target()
        var reads = 0
        assertFalse(download(target) { ++reads > 2 })
        assertTrue(target.bytes.size() < content.size)
    }

    @Test fun refusesAServerError() {
        assertFailsWith<IOException> {
            ModelDownload.download("http://127.0.0.1:${server.address.port}/nothing", 10, 0,
                { ByteArrayOutputStream() }, {}, { false })
        }
    }

    /** stands for the keyboard's ModelProvider */
    class FakeKeyboard : ContentProvider() {
        override fun onCreate() = true
        private fun part() = File(context!!.filesDir, "keyboard.part")
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?,
                           sortOrder: String?): Cursor {
            // older keyboards don't say which model they answer for
            val columns = if (knowsModels) arrayOf("partial", "installed", "model") else arrayOf("partial", "installed")
            return MatrixCursor(columns).apply {
                val row = listOf<Any>(part().length(), if (installed != null) 1 else 0, uri.lastPathSegment!!)
                addRow(row.take(columns.size))
            }
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            modes.add(mode)
            paths.add(uri.path!!)
            return ParcelFileDescriptor.open(part(), ParcelFileDescriptor.parseMode(mode))
        }
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
            argument = arg
            installed = part().readBytes()
            part().delete()
            return Bundle().apply { putBoolean("installed", true) }
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0

        companion object {
            var installed: ByteArray? = null
            var knowsModels = true
            var argument: String? = null
            val modes = mutableListOf<String>()
            val paths = mutableListOf<String>()
        }
    }

    private fun installKeyboard() {
        val context = RuntimeEnvironment.getApplication()
        val keyboard = "helium314.keyboard.emojikitchen"
        val info = ProviderInfo().apply {
            authority = ModelDownloadService.AUTHORITY
            name = FakeKeyboard::class.java.name
            packageName = keyboard
            exported = true
            applicationInfo = ApplicationInfo().apply { packageName = keyboard }
        }
        shadowOf(context.packageManager).installPackage(PackageInfo().apply {
            packageName = keyboard
            applicationInfo = info.applicationInfo
            providers = arrayOf(info)
        })
        FakeKeyboard.installed = null
        FakeKeyboard.knowsModels = true
        FakeKeyboard.modes.clear()
        FakeKeyboard.paths.clear()
        FakeKeyboard.argument = null
        File(context.filesDir, "keyboard.part").delete()
        Robolectric.buildContentProvider(FakeKeyboard::class.java).create(info)
    }

    private fun runService(model: String? = null): Stage {
        val service = Robolectric.buildService(ModelDownloadService::class.java,
            Intent(RuntimeEnvironment.getApplication(), ModelDownloadService::class.java)
                .apply { if (model != null) putExtra(DownloadModel.EXTRA, model) }).create()
        service.startCommand(0, 1)
        repeat(1000) {
            shadowOf(Looper.getMainLooper()).idle()
            val stage = ModelDownloadService.state.stage
            if (stage != Stage.DOWNLOADING && stage != Stage.CHECKING) return stage
            Thread.sleep(20)
        }
        return ModelDownloadService.state.stage
    }

    @Test fun theServiceWritesIntoTheKeyboard() {
        installKeyboard()
        assertEquals(Stage.DONE, runService())
        assertContentEquals(content, FakeKeyboard.installed)
        assertEquals(listOf("wt"), FakeKeyboard.modes)
        assertEquals(listOf("/part"), FakeKeyboard.paths)
        assertNull(FakeKeyboard.argument)
    }

    @Test fun theSpeechModelGoesToItsOwnPlace() {
        installKeyboard()
        assertEquals(Stage.DONE, runService("speech"))
        assertEquals(DownloadModel.SPEECH, ModelDownloadService.state.model)
        assertContentEquals(content, FakeKeyboard.installed)
        assertEquals(listOf("/part/speech"), FakeKeyboard.paths)
        assertEquals("speech", FakeKeyboard.argument)
    }

    @Test fun theOtherWritingModelsGoToTheirOwnPlaces() {
        for (model in DownloadModel.entries - DownloadModel.WRITING - DownloadModel.SPEECH) {
            installKeyboard()
            ModelDownloadService.state = ModelDownloadService.State(Stage.IDLE)
            assertEquals(Stage.DONE, runService(model.id))
            assertContentEquals(content, FakeKeyboard.installed)
            assertEquals(listOf("/part/${model.id}"), FakeKeyboard.paths)
            assertEquals(model.id, FakeKeyboard.argument)
        }
    }

    @Test fun anOlderKeyboardIsNotGivenTheOtherModels() {
        installKeyboard()
        FakeKeyboard.knowsModels = false
        assertEquals(Stage.FAILED, runService("qwen9b"))
        ModelDownloadService.state = ModelDownloadService.State(Stage.IDLE)
        assertEquals(Stage.FAILED, runService("qwen4bopen"))
        assertTrue(FakeKeyboard.modes.isEmpty())
        assertNull(FakeKeyboard.installed)
        // but still gets the one it knows
        ModelDownloadService.state = ModelDownloadService.State(Stage.IDLE)
        assertEquals(Stage.DONE, runService())
    }

    @Test fun theAddressesAreFixedRevisions() {
        for (model in originals.keys) {
            val (url, size) = originals.getValue(model)
            assertTrue(Regex("https://huggingface.co/[^/]+/[^/]+/resolve/[0-9a-f]{40}/.+").matches(url), url)
            assertTrue(size > 0)
        }
    }

    @Test fun theServiceTriesAgainAfterABrokenConnection() {
        installKeyboard()
        cutAfter = 70_000
        assertEquals(Stage.DONE, runService())
        assertContentEquals(content, FakeKeyboard.installed)
        assertEquals("wa", FakeKeyboard.modes.last())
    }

    @Test fun theServiceNeedsTheKeyboard() {
        assertEquals(Stage.FAILED, runService())
    }

    @Config(sdk = [36], shadows = [OtherKey::class])
    @Test fun theServiceWritesNothingIntoAKeyboardOfAnotherKey() {
        installKeyboard()
        assertEquals(Stage.FAILED, runService())
        assertTrue(FakeKeyboard.modes.isEmpty())
    }

    /** Robolectric knows nothing about the signatures of installed packages */
    @Implements(className = "android.app.ApplicationPackageManager", isInAndroidSdk = false)
    class SameKey : ShadowApplicationPackageManager() {
        @Implementation
        override fun checkSignatures(pkg1: String?, pkg2: String?) = PackageManager.SIGNATURE_MATCH
    }

    @Implements(className = "android.app.ApplicationPackageManager", isInAndroidSdk = false)
    class OtherKey : ShadowApplicationPackageManager() {
        @Implementation
        override fun checkSignatures(pkg1: String?, pkg2: String?) = PackageManager.SIGNATURE_NO_MATCH
    }
}
