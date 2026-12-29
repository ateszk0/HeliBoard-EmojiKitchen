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
    private const val MAX_DOWNLOAD_BYTES = 4 * 1024 * 1024
    private const val MAX_SOURCE_SIZE = 2048

    fun download(url: String): ByteArray {
        val connection = URL(url).openConnection() as HttpsURLConnection
        connection.connectTimeout = 5000
        connection.readTimeout = 8000
        connection.instanceFollowRedirects = false
        try {
            if (connection.responseCode != HttpsURLConnection.HTTP_OK)
                throw IOException("HTTP ${connection.responseCode} for $url")
            connection.inputStream.use { input ->
                val result = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) return result.toByteArray()
                    result.write(buffer, 0, read)
                    if (result.size() > MAX_DOWNLOAD_BYTES) throw IOException("image too large")
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    fun toSticker(image: ByteArray): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(image, 0, image.size, bounds)
        if (bounds.outWidth !in 1..MAX_SOURCE_SIZE || bounds.outHeight !in 1..MAX_SOURCE_SIZE)
            throw IOException("unusable image of size ${bounds.outWidth}x${bounds.outHeight}")
        val source = BitmapFactory.decodeByteArray(image, 0, image.size) ?: throw IOException("cannot decode image")

        // new bitmaps are fully transparent
        val sticker = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val scale = min(SIZE.toFloat() / source.width, SIZE.toFloat() / source.height)
        val width = source.width * scale
        val height = source.height * scale
        val left = (SIZE - width) / 2
        val top = (SIZE - height) / 2
        Canvas(sticker).drawBitmap(source, null, RectF(left, top, left + width, top + height),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        source.recycle()

        try {
            return compress(sticker)
        } finally {
            sticker.recycle()
        }
    }

    /** lossy WebP keeps transparency, reduce quality until the size limit is met */
    private fun compress(bitmap: Bitmap): ByteArray {
        @Suppress("DEPRECATION")
        val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        for (quality in 95 downTo 5 step 5) {
            val output = ByteArrayOutputStream()
            if (!bitmap.compress(format, quality, output)) throw IOException("cannot encode WebP")
            if (output.size() <= MAX_BYTES) return output.toByteArray()
        }
        throw IOException("sticker does not fit into $MAX_BYTES bytes")
    }
}
