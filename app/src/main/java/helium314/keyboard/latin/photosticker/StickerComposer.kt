// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.photosticker

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.os.Build
import helium314.keyboard.latin.emojikitchen.StickerSource
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Turns a picture and the mask of an object in it into a sticker. */
object StickerComposer {
    const val SIZE = 512
    private const val MARGIN = 16
    private const val OUTLINE = 9f
    private const val OUTLINE_STEPS = 32

    /** the object, cut down to its size, and where it was in the picture */
    class CutOut(val bitmap: Bitmap, val left: Int, val top: Int)

    /** [picture] with only what [mask] marks, or null if the mask marks nothing */
    fun cutOut(picture: Bitmap, mask: FloatArray): CutOut? {
        val size = CutoutMask.SIZE
        val bounds = CutoutMask.bounds(mask, size, size) ?: return null
        val scaleX = picture.width.toFloat() / size
        val scaleY = picture.height.toFloat() / size
        val left = floor(bounds[0] * scaleX).toInt()
        val top = floor(bounds[1] * scaleY).toInt()
        val width = (floor((bounds[2] + 1) * scaleX).toInt() - left).coerceIn(1, picture.width - left)
        val height = (floor((bounds[3] + 1) * scaleY).toInt() - top).coerceIn(1, picture.height - top)
        val pixels = IntArray(width * height)
        picture.getPixels(pixels, 0, width, left, top, width, height)
        for (y in 0 until height) {
            // position in the mask, which is interpolated between its pixels
            val maskY = ((top + y + 0.5f) / scaleY - 0.5f).coerceIn(0f, size - 1f)
            val y0 = maskY.toInt()
            val y1 = min(y0 + 1, size - 1)
            val fy = maskY - y0
            for (x in 0 until width) {
                val maskX = ((left + x + 0.5f) / scaleX - 0.5f).coerceIn(0f, size - 1f)
                val x0 = maskX.toInt()
                val x1 = min(x0 + 1, size - 1)
                val fx = maskX - x0
                val upper = mask[y0 * size + x0] * (1 - fx) + mask[y0 * size + x1] * fx
                val lower = mask[y1 * size + x0] * (1 - fx) + mask[y1 * size + x1] * fx
                val pixel = pixels[y * width + x]
                val alpha = (pixel ushr 24) * CutoutMask.alpha(upper * (1 - fy) + lower * fy) / 255
                pixels[y * width + x] = (pixel and 0x00FFFFFF) or (alpha shl 24)
            }
        }
        return CutOut(Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888), left, top)
    }

    /**
     * [cutOut] in the middle of a transparent sticker, optionally with a white outline.
     * A [scale] below 1 leaves more empty space.
     */
    fun compose(cutOut: Bitmap, outline: Boolean, scale: Float = 1f): Bitmap {
        val available = (SIZE - 2 * MARGIN) * scale
        val factor = min(available / cutOut.width, available / cutOut.height)
        val width = (cutOut.width * factor).roundToInt().coerceAtLeast(1)
        val height = (cutOut.height * factor).roundToInt().coerceAtLeast(1)
        val scaled = cutOut.scaledSmoothly(width, height)
        val sticker = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sticker)
        val left = (SIZE - width) / 2f
        val top = (SIZE - height) / 2f
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        if (outline) {
            val white = Paint(Paint.FILTER_BITMAP_FLAG)
            white.colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
            for (step in 0 until OUTLINE_STEPS) {
                val angle = 2 * PI * step / OUTLINE_STEPS
                canvas.drawBitmap(scaled, left + OUTLINE * cos(angle).toFloat(), top + OUTLINE * sin(angle).toFloat(), white)
            }
        }
        canvas.drawBitmap(scaled, left, top, paint)
        return sticker
    }

    /** the sticker as WebP which is small enough to be accepted as sticker, or null if not possible */
    fun encode(cutOut: Bitmap, outline: Boolean): ByteArray? {
        @Suppress("DEPRECATION") // the replacement requires API 30
        val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        for (scale in floatArrayOf(1f, 0.8f, 0.65f, 0.5f)) {
            val sticker = compose(cutOut, outline, scale)
            for (quality in intArrayOf(95, 85, 75, 60, 45, 30)) {
                val output = ByteArrayOutputStream()
                if (sticker.compress(format, quality, output) && output.size() <= StickerSource.MAX_BYTES)
                    return output.toByteArray()
            }
        }
        return null
    }
}
