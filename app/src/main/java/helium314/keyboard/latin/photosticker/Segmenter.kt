// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.photosticker

import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Finds the object at a point of a picture. */
interface Segmenter : Closeable {
    /**
     * How much each of the [CutoutMask.SIZE]² pixels of the stretched picture belongs to the object at [x], [y],
     * given as parts of width and height.
     */
    fun segment(picture: Bitmap, x: Float, y: Float): FloatArray
}

/** Google's MagicTouch model, run on the device by LiteRT. Nothing leaves the device. */
class MagicTouchSegmenter(context: Context) : Segmenter {
    private val interpreter: Interpreter

    init {
        val bytes = context.assets.open(MODEL).use { it.readBytes() }
        val model = directBuffer(bytes.size).put(bytes)
        model.rewind()
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        interpreter = Interpreter(model, Interpreter.Options().setNumThreads(threads))
    }

    override fun segment(picture: Bitmap, x: Float, y: Float): FloatArray {
        val output = directBuffer(CutoutMask.SIZE * CutoutMask.SIZE * Float.SIZE_BYTES)
        interpreter.run(input(picture, x, y), output)
        output.rewind()
        return FloatArray(CutoutMask.SIZE * CutoutMask.SIZE).also { output.asFloatBuffer().get(it) }
    }

    override fun close() = interpreter.close()

    companion object {
        private const val MODEL = "segmentation/magic_touch.tflite"
        private const val POINT_RADIUS = 2

        private fun directBuffer(size: Int) = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())

        /**
         * The picture stretched to the size of the model, as red, green, blue and a fourth channel marking
         * the point, all from 0 to 1.
         */
        fun input(picture: Bitmap, x: Float, y: Float): ByteBuffer {
            val size = CutoutMask.SIZE
            val small = picture.scaledSmoothly(size, size)
            val pixels = IntArray(size * size)
            small.getPixels(pixels, 0, size, 0, 0, size, size)
            val pointX = (x * size).toInt().coerceIn(0, size - 1)
            val pointY = (y * size).toInt().coerceIn(0, size - 1)
            val buffer = directBuffer(size * size * 4 * Float.SIZE_BYTES)
            val floats = buffer.asFloatBuffer()
            val values = FloatArray(size * 4)
            for (row in 0 until size) {
                for (column in 0 until size) {
                    val pixel = pixels[row * size + column]
                    val dx = column - pointX
                    val dy = row - pointY
                    values[column * 4] = (pixel shr 16 and 0xFF) / 255f
                    values[column * 4 + 1] = (pixel shr 8 and 0xFF) / 255f
                    values[column * 4 + 2] = (pixel and 0xFF) / 255f
                    values[column * 4 + 3] = if (dx * dx + dy * dy <= POINT_RADIUS * POINT_RADIUS) 1f else 0f
                }
                floats.put(values)
            }
            return buffer
        }
    }
}

/** like [Bitmap.createScaledBitmap], but halving step by step first, so large pictures don't get jagged */
fun Bitmap.scaledSmoothly(width: Int, height: Int): Bitmap {
    var current = this
    while (current.width >= width * 2 && current.height >= height * 2)
        current = Bitmap.createScaledBitmap(current, current.width / 2, current.height / 2, true)
    return Bitmap.createScaledBitmap(current, width, height, true)
}
