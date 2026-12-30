// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import helium314.keyboard.latin.utils.Log
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Gets stickers from the helper app, which does the downloading because the keyboard has no internet
 * permission. Only the emoji are passed to the helper.
 */
object StickerSource {
    private const val TAG = "StickerSource"
    const val HELPER_PACKAGE = "helium314.keyboard.emojikitchen.helper"
    internal const val HELPER_AUTHORITY = "$HELPER_PACKAGE.source"
    const val MAX_BYTES = 100_000
    /** version 1.2 of the helper, which makes thumbnails */
    private const val MIN_HELPER_VERSION = 3
    private const val MAX_CACHED = 300
    val CODEPOINTS = Regex("[0-9a-f]+(-[0-9a-f]+)*")

    /** must match res/xml/sticker_provider_path.xml */
    fun directory(context: Context) = File(context.cacheDir, "sticker")

    /** the helper must be signed with our key, so no other app can pose as it */
    fun isHelperAvailable(context: Context): Boolean {
        val packageManager = context.packageManager
        return packageManager.resolveContentProvider(HELPER_AUTHORITY, 0)?.packageName == HELPER_PACKAGE
                && packageManager.checkSignatures(context.packageName, HELPER_PACKAGE) == PackageManager.SIGNATURE_MATCH
    }

    /** whether the installed helper is too old for the tab of the emoji keyboard */
    @Suppress("DEPRECATION") // longVersionCode requires API 28
    fun isHelperOutdated(context: Context) = try {
        context.packageManager.getPackageInfo(HELPER_PACKAGE, 0).versionCode < MIN_HELPER_VERSION
    } catch (e: PackageManager.NameNotFoundException) {
        true
    }

    /**
     * The emoji which can be mixed with [first], or all which can be mixed if [first] is null, as
     * hexadecimal codepoints. Returns null if the helper can't tell. Nothing gets downloaded for this.
     */
    fun mixableEmoji(context: Context, first: String?): List<String>? {
        if (!isHelperAvailable(context)) return null
        val uri = Uri.Builder().scheme("content").authority(HELPER_AUTHORITY).appendPath("partners")
            .apply { if (first != null) appendPath(first) }.build()
        val client = context.contentResolver.acquireUnstableContentProviderClient(HELPER_AUTHORITY) ?: return null
        return try {
            // the helper of version 1.0 returns no cursor
            client.query(uri, arrayOf("emoji"), null, null, null)?.use { cursor ->
                val result = ArrayList<String>(cursor.count)
                while (cursor.moveToNext())
                    cursor.getString(0)?.takeIf { it.matches(CODEPOINTS) }?.let { result.add(it) }
                result
            }
        } catch (e: Exception) {
            Log.w(TAG, "no list of emoji: ${e.message}")
            null
        } finally {
            @Suppress("DEPRECATION") // close() requires API 24
            client.release()
        }
    }

    /** Blocks while the helper is downloading. Returns null if there is no sticker for [pair]. */
    fun fetch(context: Context, pair: EmojiPair): File? {
        if (!isHelperAvailable(context)) return null
        val file = File(directory(context), "sticker_${pair.first}_${pair.second}.webp")
        if (file.isFile) {
            file.setLastModified(System.currentTimeMillis())
            return file
        }
        return try {
            // recent and favorite mixes are kept, so they don't need the helper to download anything
            val bytes = (SavedMixes.file(context, pair).takeIf { it.isFile }?.readBytes()
                ?: read(context, listOf(pair.first, pair.second)))?.takeIf { isSticker(it) } ?: return null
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
            Log.i(TAG, "no sticker: ${e.message}") // also happens for combinations that don't exist
            null
        }
    }

    /** a small picture of [pair] to choose it from, or null. Blocks while the helper is downloading. */
    fun thumbnail(context: Context, pair: EmojiPair): ByteArray? {
        if (!isHelperAvailable(context)) return null
        return try {
            read(context, listOf("thumbnail", pair.first, pair.second))?.takeIf { isSticker(it) }
        } catch (e: Exception) {
            Log.i(TAG, "no thumbnail: ${e.message}")
            null
        }
    }

    private fun read(context: Context, path: List<String>): ByteArray? {
        val uri = Uri.Builder().scheme("content").authority(HELPER_AUTHORITY)
            .apply { path.forEach { appendPath(it) } }.build()
        // unstable, so the keyboard does not get killed if the helper dies
        val client = context.contentResolver.acquireUnstableContentProviderClient(HELPER_AUTHORITY) ?: return null
        try {
            val descriptor = client.openFile(uri, "r") ?: return null
            return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
                val result = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (result.size() <= MAX_BYTES) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    result.write(buffer, 0, count)
                }
                result.toByteArray()
            }
        } finally {
            @Suppress("DEPRECATION") // close() requires API 24
            client.release()
        }
    }

    /** a WebP file of allowed size */
    fun isSticker(bytes: ByteArray) = bytes.size in 13..MAX_BYTES
            && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF"
            && String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP"

    private fun trim(context: Context) {
        directory(context).listFiles()
            ?.filter { it.extension == "webp" } // leave files which are being written alone
            ?.sortedByDescending { it.lastModified() }
            ?.drop(MAX_CACHED)
            ?.forEach { it.delete() }
    }
}
