// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ProviderInfo
import android.content.pm.Signature
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.View
import android.widget.ImageButton
import androidx.core.content.FileProvider
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileNotFoundException
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Types into the real keyboard, with a fake helper app providing the sticker. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowInputMethodService::class,
    ShadowInputMethodManager2::class,
    ShadowLocaleManagerCompat::class,
])
class EmojiKitchenTest {
    private lateinit var latinIME: LatinIME
    private lateinit var button: ImageButton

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
        button = view.findViewById(R.id.emoji_kitchen_sticker)
        ShadowInputMethodService.acceptedMimeTypes = arrayOf(MIME_WEBP, MIME_STICKER)
    }

    private fun installHelper(key: String = KEY) = installFakeHelper(latinIME, key)

    private fun type(text: String) {
        latinIME.onTextInput(text)
        waitForSticker()
    }

    private fun waitForSticker() {
        // debounce on the UI thread, then download on a background thread, then back to UI thread
        repeat(40) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            if (button.visibility == View.VISIBLE) return
            Thread.sleep(10)
        }
    }

    @Test fun stickerIsOfferedAndInserted() {
        installHelper()
        type("😀🔥")
        assertEquals(View.VISIBLE, button.visibility)
        assertEquals(listOf("1f600/1f525"), FakeHelper.requests)

        button.performClick()
        val content = assertNotNull(ShadowInputMethodService.committedContent)
        assertEquals(1, content.description.mimeTypeCount)
        assertEquals(MIME_STICKER, content.description.getMimeType(0))
        val uri = content.contentUri
        assertEquals("content://${latinIME.packageName}.sticker/sticker/sticker_1f600_1f525.webp", uri.toString())
        assertEquals(MIME_WEBP, latinIME.contentResolver.getType(uri))
        assertContentEquals(FakeHelper.sticker, latinIME.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
        assertEquals("😀🔥", ShadowInputMethodService.text) // typed emoji stay
    }

    @Test fun plainWebpIfStickerTypeNotAccepted() {
        installHelper()
        ShadowInputMethodService.acceptedMimeTypes = arrayOf("image/*")
        type("😀🔥")
        button.performClick()
        assertEquals(MIME_WEBP, ShadowInputMethodService.committedContent!!.description.getMimeType(0))
    }

    @Test fun nothingRequestedIfFieldDoesNotAcceptImages() {
        installHelper()
        ShadowInputMethodService.acceptedMimeTypes = emptyArray()
        type("😀🔥")
        assertEquals(View.GONE, button.visibility)
        assertTrue(FakeHelper.requests.isEmpty())
    }

    @Test fun onlyTheEmojiReachTheHelper() {
        installHelper()
        type("my secret 😀🔥")
        assertEquals(listOf("1f600/1f525"), FakeHelper.requests)
    }

    @Test fun suggestionDisappearsWhenTextChanges() {
        installHelper()
        type("😀🔥")
        assertEquals(View.VISIBLE, button.visibility)
        latinIME.onTextInput("a")
        ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS)
        assertEquals(View.GONE, button.visibility)
    }

    @Test fun helperSignedWithAnotherKeyIsIgnored() {
        installHelper(OTHER_KEY)
        type("😀🔥")
        assertEquals(View.GONE, button.visibility)
        assertTrue(FakeHelper.requests.isEmpty())
        assertNull(ShadowInputMethodService.committedContent)
    }

    class FakeHelper : ContentProvider() {
        override fun onCreate() = true
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val segments = uri.pathSegments
            if (segments[0] == "gif") return openGif(uri.getQueryParameter("url")!!)
            val thumbnail = segments[0] == "thumbnail"
            (if (thumbnail) thumbnailRequests else requests).add(segments.takeLast(2).joinToString("/"))
            // there is no picture of 2764, like when a download fails
            if (offline || segments[segments.size - 2] != "1f600" || segments.last() !in mixable)
                throw FileNotFoundException()
            val file = File.createTempFile("fake", ".webp", context!!.cacheDir)
            file.writeBytes(sticker)
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        private fun openGif(url: String): ParcelFileDescriptor {
            gifFiles.add(url)
            if (offline) throw FileNotFoundException()
            val file = File.createTempFile("fake", ".gif", context!!.cacheDir)
            file.writeBytes(gif)
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
            assertEquals("gifs", method)
            val page = extras!!.getInt("page")
            gifSearches.add("$page:$arg")
            return Bundle().apply {
                putString("status", gifStatus)
                if (gifStatus != "ok") return@apply
                putBoolean("has_next", false)
                // nothing found for "nothing"
                val count = if (arg == "nothing") 0 else 2
                putStringArray("previews", Array(count) { "https://static.klipy.com/$it-small.gif" })
                putStringArray("urls", Array(count) { "https://static.klipy.com/$it.gif" })
                putIntArray("widths", IntArray(count) { 200 })
                putIntArray("heights", IntArray(count) { 100 + it * 100 })
                putStringArray("titles", Array(count) { "gif $it" })
            }
        }
        override fun getType(uri: Uri) = MIME_WEBP
        override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? {
            listRequests.add(uri.pathSegments.joinToString("/"))
            if (!hasLists) return null // the helper of version 1.0
            return MatrixCursor(arrayOf("emoji")).apply { partners.forEach { addRow(arrayOf<Any>(it)) } }
        }
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

        companion object {
            // filled from several threads
            val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())
            val thumbnailRequests: MutableList<String> = Collections.synchronizedList(mutableListOf())
            val listRequests: MutableList<String> = Collections.synchronizedList(mutableListOf())
            var hasLists = true
            var offline = false
            val gifSearches: MutableList<String> = Collections.synchronizedList(mutableListOf())
            val gifFiles: MutableList<String> = Collections.synchronizedList(mutableListOf())
            var gifStatus = "ok"
            // 1x1 GIF
            val gif: ByteArray = java.util.Base64.getDecoder()
                .decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7")
            // not in the order of the emoji palette
            var partners = listOf("1f525", "2764-fe0f", "1f600")
            // the second emoji there are pictures for, with 1f600 as first one
            var mixable = setOf("1f600", "1f525")
            fun reset() {
                requests.clear()
                thumbnailRequests.clear()
                listRequests.clear()
                gifSearches.clear()
                gifFiles.clear()
                gifStatus = "ok"
                hasLists = true
                offline = false
                partners = listOf("1f525", "2764-fe0f", "1f600")
                mixable = setOf("1f600", "1f525")
            }
            // 1x1 WebP
            val sticker: ByteArray = java.util.Base64.getDecoder()
                .decode("UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==")
        }
    }

    private companion object {
        const val OTHER_KEY = "05060708"
    }
}

private const val AUTHORITY = "${StickerSource.HELPER_PACKAGE}.source"
private const val KEY = "01020304"

/** installs [EmojiKitchenTest.FakeHelper] as the helper app, signed with [key] */
fun installFakeHelper(keyboard: Context, key: String = KEY, version: Int = 3) {
    val packageManager = shadowOf(keyboard.packageManager)
    packageManager.getInternalMutablePackageInfo(keyboard.packageName).signatures = arrayOf(Signature(KEY))
    packageManager.installPackage(PackageInfo().apply {
        packageName = StickerSource.HELPER_PACKAGE
        signatures = arrayOf(Signature(key))
        @Suppress("DEPRECATION")
        versionCode = version
        applicationInfo = ApplicationInfo().also { it.packageName = StickerSource.HELPER_PACKAGE }
        providers = arrayOf(ProviderInfo().also {
            it.name = EmojiKitchenTest.FakeHelper::class.java.name
            it.packageName = StickerSource.HELPER_PACKAGE
            it.authority = AUTHORITY
            it.applicationInfo = applicationInfo
        })
    })
    Robolectric.buildContentProvider(EmojiKitchenTest.FakeHelper::class.java).create(AUTHORITY)
}
