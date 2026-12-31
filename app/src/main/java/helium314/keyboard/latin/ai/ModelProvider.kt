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
import helium314.keyboard.latin.dictation.SpeechModel
import java.io.FileNotFoundException

/**
 * Lets the helper app, which has internet access, store the downloaded models in the keyboard. Only that can
 * be done here, and a model is only used if it is exactly the expected file.
 *
 * Querying `content://<authority>/state` gives the size of the unfinished download and whether the model is
 * there. The download is written to `content://<authority>/part`, and `call("install")` turns it into the model.
 * That is the recommended model of the writing assistant. For its other models (see [AiModel.Choice]) and for
 * the speech recognition model of dictation the paths end in `/` and their id, and `call` gets that as argument.
 */
class ModelProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?,
                       sortOrder: String?): Cursor? {
        checkCaller()
        val context = context!!
        val segments = uri.pathSegments
        if (segments.firstOrNull() != "state" || segments.size > 2) return null
        val id = segments.getOrNull(1)
        val choice = choice(id)
        val (partial, model) = when {
            id == SPEECH -> SpeechModel.partial(context) to SpeechModel.file(context)
            choice != null -> AiModel.partial(context, choice) to AiModel.downloaded(context, choice)
            else -> return null
        }
        // the helper app tells from the last column that this keyboard knows the model it asked for
        return MatrixCursor(arrayOf("partial", "installed", "model")).apply {
            addRow(arrayOf<Any>(partial.length(), if (model.isFile) 1 else 0, id ?: choice!!.id))
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        checkCaller()
        val segments = uri.pathSegments
        val id = segments.getOrNull(1)
        val choice = choice(id)
        if (segments.firstOrNull() != "part" || segments.size > 2 || (id != SPEECH && choice == null))
            throw FileNotFoundException("only the download can be written")
        // appending continues the download, truncating starts it again
        if (mode != "wa" && mode != "wt") throw SecurityException("write only")
        val partial = if (choice == null) SpeechModel.preparePartial(context!!)
            else AiModel.preparePartial(context!!, choice)
        return ParcelFileDescriptor.open(partial, ParcelFileDescriptor.parseMode(mode))
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        checkCaller() // unlike the other methods, the system does not protect this one in any way
        if (method != "install") return null
        val installed = if (arg == SPEECH) SpeechModel.install(context!!)
            else choice(arg)?.let { AiModel.install(context!!, it) } == true
        return Bundle().apply { putBoolean("installed", installed) }
    }

    /** only apps signed with the same key, i.e. the helper app built together with this one */
    private fun checkCaller() {
        val caller = Binder.getCallingUid()
        if (caller == Process.myUid()) return
        if (context!!.packageManager.checkSignatures(caller, Process.myUid()) != PackageManager.SIGNATURE_MATCH)
            throw SecurityException("caller is not signed with the same key")
    }

    /** the writing assistant's model with this id, without one the recommended model */
    private fun choice(id: String?) = if (id == null) AiModel.Choice.QWEN_4B else AiModel.Choice.of(id)

    private companion object {
        const val SPEECH = "speech"
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
}
