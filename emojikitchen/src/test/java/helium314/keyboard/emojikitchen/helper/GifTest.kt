// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.net.Uri
import android.os.Bundle
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The GIF search, with answers of the form KLIPY's own demo app expects, as there is no network in tests. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GifTest {
    private val context = RuntimeEnvironment.getApplication()
    private val requests = mutableListOf<String>()
    private val originalFetch = Klipy.fetch
    private var answer: (String) -> ByteArray = { url -> if (url.startsWith(API)) SEARCH.toByteArray() else GIF }

    @BeforeTest fun setUp() {
        Robolectric.buildContentProvider(StickerProvider::class.java).create(AUTHORITY)
        Klipy.fetch = { url, _ -> requests.add(url); answer(url) }
        GifStore.clear(context)
        GifStore.setKey(context, KEY)
    }

    @AfterTest fun tearDown() {
        Klipy.fetch = originalFetch
        ShadowBinder.reset()
    }

    @Test fun addresses() {
        val search = Uri.parse(Klipy.searchUrl(KEY, "cica & kutya/?", 2, "id", "hu"))
        assertEquals("https", search.scheme)
        assertEquals("api.klipy.com", search.host)
        assertEquals(listOf("api", "v1", KEY, "gifs", "search"), search.pathSegments)
        assertEquals("cica & kutya/?", search.getQueryParameter("q"))
        assertEquals("2", search.getQueryParameter("page"))
        assertEquals("24", search.getQueryParameter("per_page"))
        assertEquals("id", search.getQueryParameter("customer_id"))
        assertEquals("hu", search.getQueryParameter("locale"))

        val trending = Uri.parse(Klipy.searchUrl(KEY, "", 1, "id", null))
        assertEquals("trending", trending.lastPathSegment)
        assertEquals(setOf("page", "per_page", "customer_id", "content_filter"), trending.queryParameterNames)
    }

    @Test fun answerIsRead() {
        val page = Klipy.parse(SEARCH, webpPreviews = true)
        assertTrue(page.hasNext)
        assertEquals(listOf(
            Gif("$MEDIA/1-sm.webp", "$MEDIA/1-md.gif", 200, 100, "one"),
            // no medium size, and the large one is too large to send
            Gif("$MEDIA/2-sm.gif", "$MEDIA/2-sm.gif", 90, 90, "two"),
        ), page.gifs) // the ad and the file on another server are left out
        assertEquals("$MEDIA/1-sm.gif", Klipy.parse(SEARCH, webpPreviews = false).gifs.first().preview)
        assertEquals(Klipy.NETWORK, assertFailsWith<KlipyException> { Klipy.parse("<html>", true) }.status)
        assertFailsWith<KlipyException> { Klipy.parse("""{"result":false}""", true) }
    }

    @Test fun onlyKlipyIsContacted() {
        assertTrue(Klipy.isAllowedUrl("https://static.klipy.com/a.gif"))
        assertTrue(Klipy.isAllowedUrl("https://klipy.com:443/a.gif?x=1"))
        listOf("http://static.klipy.com/a.gif", "https://example.com/a.gif", "https://klipy.com.example.com/a",
            "https://notklipy.com/a", "https://user@static.klipy.com/a", "https://static.klipy.com:8080/a",
            "https://example.com\\@static.klipy.com/a", "file:///data/a", "content://x", "")
            .forEach { assertFalse(Klipy.isAllowedUrl(it), it) }
    }

    @Test fun errorsAreTold() {
        assertEquals(Klipy.RATE_LIMITED, Klipy.httpError(429, "").status)
        assertEquals(Klipy.BAD_KEY, Klipy.httpError(401, "").status)
        assertEquals(Klipy.BAD_KEY, Klipy.httpError(404, """{"message":"The provided API key is invalid"}""").status)
        assertEquals(Klipy.NETWORK, Klipy.httpError(404, "").status)
        assertEquals(Klipy.NETWORK, Klipy.httpError(500, "").status)
    }

    @Test fun searchingNeedsAKeyAndResultsAreKept() {
        GifStore.setKey(context, null)
        assertEquals(Klipy.NO_KEY, assertFailsWith<KlipyException> { GifStore.search(context, "cat", 1) }.status)
        assertTrue(requests.isEmpty())

        GifStore.setKey(context, KEY)
        assertEquals(2, GifStore.search(context, "cat", 1).gifs.size)
        GifStore.search(context, " cat ", 1)
        assertEquals(1, requests.size)
        GifStore.search(context, "cat", 2)
        assertEquals(2, requests.size)
        // the same random id for every request
        assertEquals(1, requests.map { Uri.parse(it).getQueryParameter("customer_id") }.toSet().size)
        GifStore.setKey(context, "another-key-12345")
        GifStore.search(context, "cat", 1)
        assertEquals(3, requests.size)
    }

    @Test fun onlyImagesFromKlipyAreStored() {
        val file = GifStore.media(context, "$MEDIA/1-md.gif")
        assertContentEquals(GIF, file.readBytes())
        GifStore.media(context, "$MEDIA/1-md.gif")
        assertEquals(1, requests.size)
        assertFailsWith<IOException> { GifStore.media(context, "https://example.com/a.gif") }
        assertEquals(1, requests.size)
        answer = { "<html>not an image</html>".toByteArray() }
        assertFailsWith<IOException> { GifStore.media(context, "$MEDIA/broken.gif") }
    }

    @Test fun keyboardGetsResultsAndFiles() {
        val resolver = context.contentResolver
        val result = resolver.call(Uri.parse("content://$AUTHORITY"), "gifs", "cat", Bundle().apply { putInt("page", 1) })!!
        assertEquals("ok", result.getString("status"))
        assertTrue(result.getBoolean("has_next"))
        assertContentEquals(arrayOf("$MEDIA/1-md.gif", "$MEDIA/2-sm.gif"), result.getStringArray("urls"))
        assertContentEquals(intArrayOf(200, 90), result.getIntArray("widths"))
        // neither the key nor anything about it reaches the keyboard
        @Suppress("DEPRECATION")
        assertFalse(result.keySet().any { result.get(it).toString().contains(KEY) })

        val uri = Uri.parse("content://$AUTHORITY/gif").buildUpon().appendQueryParameter("url", "$MEDIA/1-md.gif").build()
        assertContentEquals(GIF, resolver.openInputStream(uri)!!.use { it.readBytes() })
        val other = Uri.parse("content://$AUTHORITY/gif").buildUpon()
            .appendQueryParameter("url", "https://example.com/a.gif").build()
        assertFailsWith<FileNotFoundException> { resolver.openInputStream(other) }

        answer = { throw KlipyException(Klipy.RATE_LIMITED, "HTTP 429") }
        val limited = resolver.call(Uri.parse("content://$AUTHORITY"), "gifs", "dog", null)!!
        assertEquals(Klipy.RATE_LIMITED, limited.getString("status"))
    }

    @Config(sdk = [36], shadows = [StickerProviderTest.OtherKey::class])
    @Test fun appsWithAnotherKeyCannotSearch() {
        ShadowBinder.setCallingUid(12345)
        val resolver = context.contentResolver
        assertFails { resolver.call(Uri.parse("content://$AUTHORITY"), "gifs", "cat", null) }
        val uri = Uri.parse("content://$AUTHORITY/gif").buildUpon().appendQueryParameter("url", "$MEDIA/1-md.gif").build()
        assertFails { resolver.openInputStream(uri) }
        assertTrue(requests.isEmpty())
    }

    private companion object {
        const val AUTHORITY = "helium314.keyboard.emojikitchen.helper.source"
        const val API = "https://api.klipy.com/"
        const val MEDIA = "https://static.klipy.com/ii"
        const val KEY = "test-key-0123456789"
        val GIF = "GIF89a-not-really-a-gif".toByteArray()

        val SEARCH = """
            {"result":true,"data":{"has_next":true,"data":[
              {"slug":"one","title":"one","type":"gif","file":{
                "hd":{"gif":{"url":"$MEDIA/1-hd.gif","width":800,"height":400,"size":5000000}},
                "md":{"gif":{"url":"$MEDIA/1-md.gif","width":400,"height":200,"size":900000}},
                "sm":{"gif":{"url":"$MEDIA/1-sm.gif","width":200,"height":100,"size":100000},
                      "webp":{"url":"$MEDIA/1-sm.webp","width":200,"height":100,"size":50000}}}},
              {"type":"ad","content":"<div></div>","width":300,"height":250},
              {"slug":"two","title":"two","file":{
                "hd":{"gif":{"url":"$MEDIA/2-hd.gif","width":900,"height":900,"size":50000000}},
                "sm":{"gif":{"url":"$MEDIA/2-sm.gif","width":90,"height":90,"size":10000}}}},
              {"slug":"three","file":{"sm":{"gif":{"url":"https://example.com/3.gif"}}}}
            ]}}
        """.trimIndent()
    }
}
