// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlin.math.min

/** Turns an Emoji Kitchen image into a sticker: transparent 512x512 WebP of at most 100 kB. */
object StickerFactory {
    const val SIZE = 512
    const val MAX_BYTES = 100_000
    /** size of the small pictures the keyboard shows for choosing */
    const val THUMBNAIL_SIZE = 192
    private const val MAX_DOWNLOAD_BYTES = 4 * 1024 * 1024
    private const val MAX_SOURCE_SIZE = 2048

    fun download(url: String): ByteArray {
        val connection = URL(url).openConnection() as HttpsURLConnection
        connection.connectTimeout = 5000
        connection.readTimeout = 8000
        connection.instanceFollowRedirects = false
        var complete = false
        try {
            if (connection.responseCode != HttpsURLConnection.HTTP_OK)
                throw IOException("HTTP ${connection.responseCode} for $url")
            connection.inputStream.use { input ->
                val result = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) {
                        complete = true
                        return result.toByteArray()
                    }
                    result.write(buffer, 0, read)
                    if (result.size() > MAX_DOWNLOAD_BYTES) throw IOException("image too large")
                }
            }
        } finally {
            // after a complete download the connection stays open for the next one, many follow each other
            if (!complete) connection.disconnect()
        }
    }

    fun toSticker(image: ByteArray): ByteArray {
        val sticker = scaled(image, SIZE)
        try {
            return compress(sticker)
        } finally {
            sticker.recycle()
        }
    }

    /** a small transparent WebP, much faster to make than a sticker */
    fun toThumbnail(image: ByteArray): ByteArray {
        val thumbnail = scaled(image, THUMBNAIL_SIZE)
        try {
            return compress(thumbnail, 80)
        } finally {
            thumbnail.recycle()
        }
    }

    /** the [image] centered in a transparent square of [size] pixels */
    private fun scaled(image: ByteArray, size: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(image, 0, image.size, bounds)
        if (bounds.outWidth !in 1..MAX_SOURCE_SIZE || bounds.outHeight !in 1..MAX_SOURCE_SIZE)
            throw IOException("unusable image of size ${bounds.outWidth}x${bounds.outHeight}")
        val source = BitmapFactory.decodeByteArray(image, 0, image.size) ?: throw IOException("cannot decode image")

        // new bitmaps are fully transparent
        val result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val scale = min(size.toFloat() / source.width, size.toFloat() / source.height)
        val width = source.width * scale
        val height = source.height * scale
        val left = (size - width) / 2
        val top = (size - height) / 2
        Canvas(result).drawBitmap(source, null, RectF(left, top, left + width, top + height),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        source.recycle()
        return result
    }

    /** lossy WebP keeps transparency, reduce quality until the size limit is met */
    private fun compress(bitmap: Bitmap, startQuality: Int = 95): ByteArray {
        @Suppress("DEPRECATION")
        val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        for (quality in startQuality downTo 5 step 5) {
            val output = ByteArrayOutputStream()
            if (!bitmap.compress(format, quality, output)) throw IOException("cannot encode WebP")
            if (output.size() <= MAX_BYTES) return output.toByteArray()
        }
        throw IOException("sticker does not fit into $MAX_BYTES bytes")
    }
}
