// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import java.io.FileNotFoundException

/**
 * Gives the keyboard the sticker for `content://<authority>/<emoji>/<emoji>`, where emoji are
 * hexadecimal codepoints separated by `-`. Nothing but those two ever reaches this app.
 * `content://<authority>/thumbnail/<emoji>/<emoji>` is a small picture of the same, for choosing.
 *
 * Querying `content://<authority>/partners` lists the emoji which can be mixed, and
 * `content://<authority>/partners/<emoji>` those which can be mixed with that one.
 * Lists come from the index in this app, so querying them downloads nothing.
 *
 * For the GIF search, `call("gifs", words, page)` searches on KLIPY, and
 * `content://<authority>/gif?url=<address>` gives a picture of the results.
 */
class StickerProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        checkCaller()
        if (mode != "r") throw SecurityException("read only")
        val segments = uri.pathSegments
        if (segments.size == 1 && segments[0] == "gif") return openGif(uri)
        val thumbnail = segments.size == 3 && segments[0] == "thumbnail"
        if (segments.size != 2 && !thumbnail) throw FileNotFoundException("expected two emoji")
        val (first, second) = segments.takeLast(2)
        val file = try {
            if (thumbnail) StickerStore.thumbnail(context!!, first, second)
            else StickerStore.get(context!!, first, second)
        } catch (e: Exception) {
            Log.w("StickerProvider", "could not create sticker", e)
            throw FileNotFoundException("could not create sticker")
        } ?: throw FileNotFoundException("no such combination")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun openGif(uri: Uri): ParcelFileDescriptor {
        val url = uri.getQueryParameter("url") ?: throw FileNotFoundException("no address")
        val file = try {
            GifStore.media(context!!, url)
        } catch (e: Exception) {
            Log.w("StickerProvider", "could not load GIF: ${e.message}")
            throw FileNotFoundException("could not load GIF")
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        checkCaller() // unlike the other methods, the system does not protect this one in any way
        if (method != "gifs") return null
        return Bundle().apply {
            try {
                val page = GifStore.search(context!!, arg.orEmpty(), extras?.getInt("page", 1) ?: 1)
                putString("status", "ok")
                putBoolean("has_next", page.hasNext)
                putStringArray("previews", page.gifs.map { it.preview }.toTypedArray())
                putStringArray("urls", page.gifs.map { it.url }.toTypedArray())
                putIntArray("widths", page.gifs.map { it.width }.toIntArray())
                putIntArray("heights", page.gifs.map { it.height }.toIntArray())
                putStringArray("titles", page.gifs.map { it.title }.toTypedArray())
            } catch (e: KlipyException) {
                putString("status", e.status)
            } catch (e: Exception) {
                Log.w("StickerProvider", "GIF search failed: ${e.javaClass.simpleName}")
                putString("status", Klipy.NETWORK)
            }
        }
    }

    /** only apps signed with the same key (i.e. the keyboard built together with this app) may ask */
    private fun checkCaller() {
        val caller = Binder.getCallingUid()
        if (caller == Process.myUid()) return
        if (context!!.packageManager.checkSignatures(caller, Process.myUid()) != PackageManager.SIGNATURE_MATCH)
            throw SecurityException("caller is not signed with the same key")
    }

    override fun getType(uri: Uri) = "image/webp"
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?,
                       sortOrder: String?): Cursor? {
        checkCaller()
        val segments = uri.pathSegments
        if (segments.size !in 1..2 || segments[0] != "partners") return null
        val emoji = StickerStore.partners(context!!, segments.getOrNull(1))
        return MatrixCursor(arrayOf("emoji"), emoji.size).apply { emoji.forEach { addRow(arrayOf<Any>(it)) } }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
}
