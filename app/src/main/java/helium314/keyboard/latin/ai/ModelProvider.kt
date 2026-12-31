// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.ai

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
import java.io.FileNotFoundException

/**
 * Lets the helper app, which has internet access, store the downloaded model in the keyboard. Only that can
 * be done here, and the model is only used if it is exactly the expected file.
 *
 * Querying gives the size of the unfinished download and whether the model is there. The download is
 * written to `content://<authority>/part`, and `call("install")` turns it into the model.
 */
class ModelProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?,
                       sortOrder: String?): Cursor {
        checkCaller()
        val context = context!!
        return MatrixCursor(arrayOf("partial", "installed")).apply {
            addRow(arrayOf<Any>(AiModel.partial(context).length(), if (AiModel.downloaded(context).isFile) 1 else 0))
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        checkCaller()
        if (uri.pathSegments != listOf("part")) throw FileNotFoundException("only the download can be written")
        // appending continues the download, truncating starts it again
        if (mode != "wa" && mode != "wt") throw SecurityException("write only")
        return ParcelFileDescriptor.open(AiModel.preparePartial(context!!), ParcelFileDescriptor.parseMode(mode))
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        checkCaller() // unlike the other methods, the system does not protect this one in any way
        if (method != "install") return null
        return Bundle().apply { putBoolean("installed", AiModel.install(context!!)) }
    }

    /** only apps signed with the same key, i.e. the helper app built together with this one */
    private fun checkCaller() {
        val caller = Binder.getCallingUid()
        if (caller == Process.myUid()) return
        if (context!!.packageManager.checkSignatures(caller, Process.myUid()) != PackageManager.SIGNATURE_MATCH)
            throw SecurityException("caller is not signed with the same key")
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
}
