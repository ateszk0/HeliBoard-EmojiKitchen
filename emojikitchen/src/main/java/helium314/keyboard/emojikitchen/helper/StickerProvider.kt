// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import java.io.FileNotFoundException

/**
 * Gives the keyboard the sticker for `content://<authority>/<emoji>/<emoji>`, where emoji are
 * hexadecimal codepoints separated by `-`. Nothing but those two ever reaches this app.
 */
class StickerProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        checkCaller()
        if (mode != "r") throw SecurityException("read only")
        val segments = uri.pathSegments
        if (segments.size != 2) throw FileNotFoundException("expected two emoji")
        val file = try {
            StickerStore.get(context!!, segments[0], segments[1])
        } catch (e: Exception) {
            Log.w("StickerProvider", "could not create sticker", e)
            throw FileNotFoundException("could not create sticker")
        } ?: throw FileNotFoundException("no such combination")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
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
                       sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
}
