// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.net.Uri
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** one GIF of a search result: a small picture to choose it, and the file to send */
data class Gif(val preview: String, val url: String, val width: Int, val height: Int, val title: String)

data class GifPage(val gifs: List<Gif>, val hasNext: Boolean)

/** [status] is one of the constants in [Klipy], so the keyboard can show a matching message */
class KlipyException(val status: String, message: String) : IOException(message)

/**
 * The part of the KLIPY API used for the GIF search: https://docs.klipy.com
 * The API key is part of the address, so addresses must never end up in logs or error messages.
 */
object Klipy {
    const val NO_KEY = "no_key"
    const val BAD_KEY = "bad_key"
    const val RATE_LIMITED = "rate_limited"
    const val NETWORK = "network"

    private const val BASE_URL = "https://api.klipy.com/api/v1"
    const val PER_PAGE = 24
    const val MAX_JSON_BYTES = 2 * 1024 * 1024
    const val MAX_GIF_BYTES = 10 * 1024 * 1024
    private val KEY_FORMAT = Regex("[A-Za-z0-9_-]{8,200}")

    /** replaced in tests, where there is no network */
    var fetch: (url: String, maxBytes: Int) -> ByteArray = ::download

    fun isKey(key: String) = key.matches(KEY_FORMAT)

    /** an empty [query] asks for the GIFs which are popular now */
    fun searchUrl(key: String, query: String, page: Int, customerId: String, country: String?): String {
        val builder = Uri.parse(BASE_URL).buildUpon().appendPath(key).appendPath("gifs")
            .appendPath(if (query.isEmpty()) "trending" else "search")
        if (query.isNotEmpty()) builder.appendQueryParameter("q", query)
        builder.appendQueryParameter("page", page.toString())
            .appendQueryParameter("per_page", PER_PAGE.toString())
            .appendQueryParameter("customer_id", customerId) // random, required by KLIPY
            .appendQueryParameter("content_filter", "medium")
        if (country != null) builder.appendQueryParameter("locale", country)
        return builder.build().toString()
    }

    /**
     * Reads the answer of a search. Ads and entries without a usable file are left out.
     * Animated WebP previews are smaller, but Android can only animate them since version 9.
     */
    fun parse(json: String, webpPreviews: Boolean): GifPage {
        val root = try {
            JSONObject(json)
        } catch (e: Exception) {
            throw KlipyException(NETWORK, "unexpected answer")
        }
        val data = root.optJSONObject("data")
        val items = data?.optJSONArray("data")
        if (!root.optBoolean("result", true) || items == null) throw KlipyException(NETWORK, "unexpected answer")
        val gifs = (0 until items.length()).mapNotNull { i -> items.optJSONObject(i)?.let { parse(it, webpPreviews) } }
        return GifPage(gifs, data.optBoolean("has_next"))
    }

    private fun parse(item: JSONObject, webpPreviews: Boolean): Gif? {
        if (item.optString("type") == "ad") return null
        val file = item.optJSONObject("file") ?: return null
        fun media(size: String, format: String) = file.optJSONObject(size)?.optJSONObject(format)
            ?.takeIf { isAllowedUrl(it.optString("url")) }

        val previewFormats = if (webpPreviews) listOf("webp", "gif") else listOf("gif")
        val preview = listOf("sm", "xs", "md", "hd").firstNotNullOfOrNull { size ->
            previewFormats.firstNotNullOfOrNull { media(size, it) }
        } ?: return null
        // medium size is good enough for a chat and does not take long to send
        val full = listOf("md", "hd", "sm", "xs").firstNotNullOfOrNull { size ->
            media(size, "gif")?.takeIf { it.optLong("size") <= MAX_GIF_BYTES }
        } ?: return null
        return Gif(preview.optString("url"), full.optString("url"), preview.optInt("width"),
            preview.optInt("height"), item.optString("title"))
    }

    /** only KLIPY is contacted, so this app can't be made to load anything else */
    fun isAllowedUrl(url: String): Boolean {
        if (url.any { it == '\\' || it.isWhitespace() }) return false
        val parsed = try {
            URL(url)
        } catch (e: Exception) {
            return false
        }
        val host = parsed.host.lowercase()
        return parsed.protocol == "https" && parsed.userInfo == null && (parsed.port == -1 || parsed.port == 443)
                && (host == "klipy.com" || host.endsWith(".klipy.com"))
    }

    private fun download(url: String, maxBytes: Int): ByteArray {
        var address = url
        try {
            repeat(MAX_REDIRECTS + 1) {
                if (!isAllowedUrl(address)) throw KlipyException(NETWORK, "address not allowed")
                val connection = URL(address).openConnection() as HttpsURLConnection
                connection.connectTimeout = 5000
                connection.readTimeout = 10000
                connection.instanceFollowRedirects = false
                var complete = false
                try {
                    val code = connection.responseCode
                    if (code in REDIRECTS) {
                        val location = connection.getHeaderField("Location")
                            ?: throw KlipyException(NETWORK, "HTTP $code")
                        address = URL(URL(address), location).toString()
                    } else if (code != HttpURLConnection.HTTP_OK) {
                        val error = connection.errorStream?.use { String(read(it, MAX_JSON_BYTES)) }.orEmpty()
                        throw httpError(code, error)
                    } else {
                        val result = connection.inputStream.use { read(it, maxBytes) }
                        complete = true
                        return result
                    }
                } finally {
                    // after a complete download the connection stays open for the next one
                    if (!complete) connection.disconnect()
                }
            }
            throw KlipyException(NETWORK, "too many redirects")
        } catch (e: KlipyException) {
            throw e
        } catch (e: Exception) {
            throw KlipyException(NETWORK, e.javaClass.simpleName) // the message may contain the address
        }
    }

    /** KLIPY answers a wrong key with "not found", and says so in the text */
    fun httpError(code: Int, body: String) = KlipyException(
        when {
            code == 429 -> RATE_LIMITED
            code == 401 || code == 403 || (code == 404 && body.contains("key", ignoreCase = true)) -> BAD_KEY
            else -> NETWORK
        }, "HTTP $code"
    )

    private fun read(input: InputStream, maxBytes: Int): ByteArray {
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return result.toByteArray()
            result.write(buffer, 0, count)
            if (result.size() > maxBytes) throw KlipyException(NETWORK, "file too large")
        }
    }

    private const val MAX_REDIRECTS = 3
    private val REDIRECTS = listOf(301, 302, 303, 307, 308)
}
