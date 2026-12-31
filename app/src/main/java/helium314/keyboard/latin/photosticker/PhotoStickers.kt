// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.photosticker

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import helium314.keyboard.latin.utils.prefs
import java.io.File

/** Reading pictures and writing stickers made of them, for the window and for the copied picture. */
object PhotoStickers {
    const val PREF_OUTLINE = "photo_sticker_outline"
    private const val FILE_PREFIX = "photo_sticker_"
    private const val KEPT = 5
    private const val MAX_PHOTO_SIZE = 1600

    /** replaced in tests, which cannot run the model */
    var createSegmenter: (Context) -> Segmenter = ::MagicTouchSegmenter

    /** the picture in the clipboard, if there is one */
    fun copiedPicture(context: Context): Uri? {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip ?: return null
        if (clip.itemCount == 0 || clip.description?.hasMimeType("image/*") != true) return null
        return clip.getItemAt(0).uri
    }

    /**
     * Makes a sticker file of the picture at [uri] without asking anything: of what is in its middle
     * if [cutOut], else of the whole picture. Takes a moment, so not to be called on the UI thread.
     */
    fun create(context: Context, uri: Uri, cutOut: Boolean): File {
        val picture = decode(context, uri)
        val part = if (cutOut) createSegmenter(context).use { findMiddle(it, picture) } else null
        val outline = part != null && context.prefs().getBoolean(PREF_OUTLINE, true)
        val bytes = StickerComposer.encode(part?.bitmap ?: picture, outline) ?: error("sticker does not get small enough")
        return save(context, bytes)
    }

    private fun findMiddle(segmenter: Segmenter, picture: Bitmap): StickerComposer.CutOut {
        val mask = CutoutMask.clean(segmenter.segment(picture, 0.5f, 0.5f), CutoutMask.SIZE, CutoutMask.SIZE)
        return StickerComposer.cutOut(picture, mask) ?: error("nothing found in the middle of the picture")
    }

    /** writes the sticker next to the other stickers, where the receiving app may read it */
    fun save(context: Context, bytes: ByteArray): File {
        val directory = File(context.cacheDir, "sticker").apply { mkdirs() }
        // keep the last ones, the apps they were sent to may read them later
        directory.listFiles { _, name -> name.startsWith(FILE_PREFIX) }
            ?.sortedByDescending { it.name }?.drop(KEPT - 1)?.forEach { it.delete() }
        return File(directory, "$FILE_PREFIX${System.currentTimeMillis()}.webp").apply { writeBytes(bytes) }
    }

    /** the picture of [uri], upright and not larger than needed */
    fun decode(context: Context, uri: Uri): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val larger = maxOf(info.size.width, info.size.height)
                if (larger > MAX_PHOTO_SIZE)
                    decoder.setTargetSize(info.size.width * MAX_PHOTO_SIZE / larger, info.size.height * MAX_PHOTO_SIZE / larger)
            }
        }
        fun open() = context.contentResolver.openInputStream(uri) ?: error("cannot open the picture")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_PHOTO_SIZE) sample *= 2
        val bitmap = open().use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("not a picture")
        return rotated(bitmap, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) open().use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } else ExifInterface.ORIENTATION_NORMAL)
    }

    private fun rotated(bitmap: Bitmap, orientation: Int): Bitmap {
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return bitmap
        }
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
}
