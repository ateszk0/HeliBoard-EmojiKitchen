// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.gif

import android.content.ContentProviderClient
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import helium314.keyboard.latin.R
import helium314.keyboard.latin.emojikitchen.StickerSource
import helium314.keyboard.latin.utils.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/** [preview] and [url] are addresses only the helper app can load */
data class Gif(val preview: String, val url: String, val width: Int, val height: Int, val title: String)

data class GifPage(val status: String, val gifs: List<Gif> = emptyList(), val hasNext: Boolean = false)

/**
 * Gets GIFs from the helper app, which does the searching and downloading because the keyboard has no
 * internet permission. Only the words typed into the GIF search are passed to the helper.
 */
object GifSource {
    private const val TAG = "GifSource"
    const val OK = "ok"
    const val NO_KEY = "no_key"
    const val BAD_KEY = "bad_key"
    const val RATE_LIMITED = "rate_limited"
    const val NETWORK = "network"

    /** version 1.3 of the helper, which can search GIFs */
    private const val MIN_HELPER_VERSION = 4
    private const val MAX_BYTES = 10 * 1024 * 1024
    private const val MAX_SENT_FILES = 10

    /** must match res/xml/gif_provider_path.xml */
    fun directory(context: Context) = File(context.cacheDir, "gif")

    /** the string resource telling why GIFs can't be searched, null if they can */
    @Suppress("DEPRECATION") // longVersionCode requires API 28
    fun helperProblem(context: Context): Int? {
        if (!StickerSource.isHelperAvailable(context)) return R.string.emoji_kitchen_no_helper
        val version = try {
            context.packageManager.getPackageInfo(StickerSource.HELPER_PACKAGE, 0).versionCode
        } catch (e: PackageManager.NameNotFoundException) {
            0
        }
        return if (version < MIN_HELPER_VERSION) R.string.emoji_kitchen_update_helper else null
    }

    /** Blocks while searching. An empty [query] gives what is popular now, pages start at 1. */
    fun search(context: Context, query: String, page: Int): GifPage {
        val result = withHelper(context) {
            it.call("gifs", query, Bundle().apply { putInt("page", page) })
        } ?: return GifPage(NETWORK)
        val status = result.getString("status") ?: return GifPage(NETWORK)
        if (status != OK) return GifPage(status)
        val previews = result.getStringArray("previews") ?: return GifPage(NETWORK)
        val urls = result.getStringArray("urls") ?: return GifPage(NETWORK)
        val widths = result.getIntArray("widths")
        val heights = result.getIntArray("heights")
        val titles = result.getStringArray("titles")
        val gifs = (0 until minOf(previews.size, urls.size)).map {
            Gif(previews[it], urls[it], widths?.getOrNull(it) ?: 0, heights?.getOrNull(it) ?: 0,
                titles?.getOrNull(it).orEmpty())
        }
        return GifPage(OK, gifs, result.getBoolean("has_next"))
    }

    /** the GIF or WebP picture at [url], or null. Blocks while the helper is downloading. */
    fun load(context: Context, url: String): ByteArray? {
        val uri = Uri.Builder().scheme("content").authority(StickerSource.HELPER_AUTHORITY).appendPath("gif")
            .appendQueryParameter("url", url).build()
        return withHelper(context) { client ->
            client.openFile(uri, "r")?.let { descriptor ->
                ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
                    val result = ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    while (result.size() <= MAX_BYTES) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        result.write(buffer, 0, count)
                    }
                    result.toByteArray().takeIf { it.size <= MAX_BYTES }
                }
            }
        }
    }

    /** the GIF at [url] as file which can be given to another app, or null. Blocks while downloading. */
    fun fetch(context: Context, url: String): File? {
        val name = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
            .take(12).joinToString("") { "%02x".format(it) }
        val file = File(directory(context), "$name.gif")
        if (file.isFile) {
            file.setLastModified(System.currentTimeMillis())
            return file
        }
        val bytes = load(context, url)?.takeIf { isGif(it) } ?: return null
        return try {
            directory(context).mkdirs()
            val temporary = File.createTempFile("receive", ".tmp", directory(context))
            temporary.writeBytes(bytes)
            if (!temporary.renameTo(file)) {
                temporary.delete()
                return null
            }
            trim(context)
            file
        } catch (e: Exception) {
            Log.w(TAG, "cannot store GIF: ${e.message}")
            null
        }
    }

    private fun isGif(bytes: ByteArray) = bytes.size > 6 && String(bytes, 0, 4, Charsets.US_ASCII) == "GIF8"

    /** keeps the last sent GIFs, as the receiving app may read them a bit later */
    private fun trim(context: Context) {
        directory(context).listFiles()
            ?.filter { it.extension == "gif" }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(MAX_SENT_FILES)
            ?.forEach { it.delete() }
    }

    private fun <T> withHelper(context: Context, block: (ContentProviderClient) -> T): T? {
        if (!StickerSource.isHelperAvailable(context)) return null
        // unstable, so the keyboard does not get killed if the helper dies
        val client = context.contentResolver.acquireUnstableContentProviderClient(StickerSource.HELPER_AUTHORITY)
            ?: return null
        return try {
            block(client)
        } catch (e: Exception) {
            Log.i(TAG, "no answer of the helper: ${e.javaClass.simpleName}")
            null
        } finally {
            @Suppress("DEPRECATION") // close() requires API 24
            client.release()
        }
    }
}
