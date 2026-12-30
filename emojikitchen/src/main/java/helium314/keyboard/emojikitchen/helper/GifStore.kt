// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.content.Context
import android.os.Build
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/** Searches GIFs and keeps the downloaded files, so the same GIF is loaded only once. */
object GifStore {
    private const val PREFERENCES = "gif"
    private const val API_KEY = "api_key"
    private const val CUSTOMER_ID = "customer_id"
    private const val MAX_CACHE_BYTES = 150L * 1024 * 1024
    private const val TRIM_INTERVAL = 20
    private const val MAX_SEARCHES = 50
    private const val SEARCH_TTL_MS = 10 * 60 * 1000L
    private var writes = 0

    /** results of recent searches, as the free key allows only 100 per hour */
    private val searches = object : LinkedHashMap<String, Pair<Long, GifPage>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, GifPage>>?) =
            size > MAX_SEARCHES
    }

    private fun preferences(context: Context) = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun key(context: Context): String? = preferences(context).getString(API_KEY, null)

    /** stores [key], or removes it if null */
    fun setKey(context: Context, key: String?) {
        preferences(context).edit().putString(API_KEY, key).apply()
        forgetSearches()
    }

    fun forgetSearches() = synchronized(searches) { searches.clear() }

    @Synchronized
    private fun customerId(context: Context) = preferences(context).getString(CUSTOMER_ID, null)
        ?: UUID.randomUUID().toString().also { preferences(context).edit().putString(CUSTOMER_ID, it).apply() }

    /** Blocks while searching. An empty [query] gives what is popular now, pages start at 1. */
    fun search(context: Context, query: String, page: Int): GifPage {
        val key = key(context) ?: throw KlipyException(Klipy.NO_KEY, "no API key")
        val words = query.trim().take(100)
        val cacheKey = "$page:$words"
        val now = System.currentTimeMillis()
        synchronized(searches) {
            searches[cacheKey]?.let { (time, result) -> if (now - time in 0..SEARCH_TTL_MS) return result }
        }
        val country = Locale.getDefault().country.lowercase(Locale.ROOT).takeIf { it.length == 2 }
        val url = Klipy.searchUrl(key, words, page.coerceAtLeast(1), customerId(context), country)
        val result = Klipy.parse(String(Klipy.fetch(url, Klipy.MAX_JSON_BYTES)),
            webpPreviews = Build.VERSION.SDK_INT >= 28)
        if (result.gifs.isNotEmpty()) synchronized(searches) { searches[cacheKey] = now to result }
        return result
    }

    fun directory(context: Context) = File(context.cacheDir, "gif")

    /** the file at [url], which must be on a KLIPY server. Blocks while downloading. */
    fun media(context: Context, url: String): File {
        if (!Klipy.isAllowedUrl(url)) throw IOException("address not allowed")
        val name = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
            .joinToString("") { "%02x".format(it) }
        val file = File(directory(context), name)
        if (file.isFile) {
            file.setLastModified(System.currentTimeMillis())
            return file
        }
        val content = Klipy.fetch(url, Klipy.MAX_GIF_BYTES)
        if (!isImage(content)) throw IOException("not a GIF or WebP image")
        directory(context).mkdirs()
        // write to a temporary file first, so parallel requests never see a partial file
        val temporary = File.createTempFile("download", ".tmp", directory(context))
        temporary.writeBytes(content)
        if (!temporary.renameTo(file)) {
            temporary.delete()
            throw IOException("cannot store the file")
        }
        trim(directory(context))
        return file
    }

    private fun isImage(content: ByteArray): Boolean {
        if (content.size < 13) return false
        val start = String(content, 0, 12, Charsets.ISO_8859_1)
        return start.startsWith("GIF8") || (start.startsWith("RIFF") && start.endsWith("WEBP"))
    }

    /** removes the files unused for the longest time, looking at all of them only every now and then */
    @Synchronized
    private fun trim(directory: File) {
        if (writes++ % TRIM_INTERVAL != 0) return
        val files = directory.listFiles()?.filter { it.extension != "tmp" } ?: return
        var total = 0L
        files.map { it to it.lastModified() } // the time is read once, as it may change while sorting
            .sortedByDescending { it.second }
            .forEach { (file, _) ->
                total += file.length()
                if (total > MAX_CACHE_BYTES) file.delete()
            }
    }

    fun clear(context: Context) {
        directory(context).listFiles()?.forEach { it.delete() }
        forgetSearches()
    }
}
