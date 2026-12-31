// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.accents

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * A small convolutional network which decides for every letter of a Hungarian text which accent it has.
 * Trained and exported by tools/accent-model, whose code this must match.
 */
internal class AccentNet(input: InputStream) {
    private class Block(
        val dilation: Int,
        val depth: FloatArray, val depthBias: FloatArray, // channels x kernel
        val scale: FloatArray, val shift: FloatArray, // layer norm
        val up: FloatArray, val upBias: FloatArray, // wide x channels
        val down: FloatArray, val downBias: FloatArray, // wide x channels, stored by input
    )

    private val channels: Int
    private val kernel: Int
    private val wide: Int
    private val chars: FloatArray
    private val case: FloatArray
    private val hint: FloatArray
    private val blocks: List<Block>
    private val scale: FloatArray
    private val shift: FloatArray
    private val out: FloatArray
    private val outBias: FloatArray

    init {
        val bytes = ByteBuffer.wrap(DataInputStream(input).readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        require(bytes.int == MAGIC) { "not an accent model" }
        channels = bytes.int
        kernel = bytes.int
        wide = channels * bytes.int
        val vocabulary = bytes.int
        val dilations = IntArray(bytes.int) { bytes.int }
        fun floats(size: Int) = FloatArray(size) { halfToFloat(bytes.short.toInt()) }
        chars = floats(vocabulary * channels)
        case = floats(2 * channels)
        hint = floats(CLASSES * channels)
        blocks = dilations.map {
            Block(it, floats(channels * kernel), floats(channels), floats(channels), floats(channels),
                floats(wide * channels), floats(wide), floats(wide * channels), floats(channels))
        }
        scale = floats(channels)
        shift = floats(channels)
        out = floats(CLASSES * channels)
        outBias = floats(CLASSES)
        require(!bytes.hasRemaining()) { "unexpected data" }
    }

    /**
     * The score of every class for every position, as [ids].size * [CLASSES] values.
     * [ids], [upper] and [hints] describe one character per position.
     */
    fun scores(ids: IntArray, upper: IntArray, hints: IntArray): FloatArray {
        val length = ids.size
        val x = FloatArray(length * channels)
        for (t in 0 until length)
            for (c in 0 until channels)
                x[t * channels + c] = chars[ids[t] * channels + c] + case[upper[t] * channels + c] +
                        hint[hints[t] * channels + c]

        val mixed = FloatArray(length * channels)
        val normal = FloatArray(channels)
        for (block in blocks) {
            depthwise(x, mixed, block, length)
            for (t in 0 until length) {
                normalize(mixed, t * channels, normal, block.scale, block.shift)
                val position = t * channels
                for (i in 0 until wide) {
                    var value = block.upBias[i]
                    val row = i * channels
                    for (c in 0 until channels) value += block.up[row + c] * normal[c]
                    if (value <= 0f) continue // most are zero, which makes this much faster
                    val column = i * channels
                    for (c in 0 until channels) x[position + c] += block.down[column + c] * value
                }
                for (c in 0 until channels) x[position + c] += block.downBias[c]
            }
        }

        val result = FloatArray(length * CLASSES)
        for (t in 0 until length) {
            normalize(x, t * channels, normal, scale, shift)
            for (k in 0 until CLASSES) {
                var value = outBias[k]
                for (c in 0 until channels) value += out[k * channels + c] * normal[c]
                result[t * CLASSES + k] = value
            }
        }
        return result
    }

    /** every channel is convolved with its own kernel, outside of the text there are zeros */
    private fun depthwise(x: FloatArray, result: FloatArray, block: Block, length: Int) {
        for (t in 0 until length)
            for (c in 0 until channels) result[t * channels + c] = block.depthBias[c]
        for (k in 0 until kernel) {
            val offset = (k - kernel / 2) * block.dilation
            for (t in maxOf(0, -offset) until minOf(length, length - offset)) {
                val from = (t + offset) * channels
                val to = t * channels
                for (c in 0 until channels) result[to + c] += block.depth[c * kernel + k] * x[from + c]
            }
        }
    }

    private fun normalize(x: FloatArray, start: Int, result: FloatArray, scale: FloatArray, shift: FloatArray) {
        var mean = 0f
        for (c in 0 until channels) mean += x[start + c]
        mean /= channels
        var variance = 0f
        for (c in 0 until channels) {
            val difference = x[start + c] - mean
            variance += difference * difference
        }
        val factor = 1f / sqrt(variance / channels + 1e-5f)
        for (c in 0 until channels) result[c] = (x[start + c] - mean) * factor * scale[c] + shift[c]
    }

    companion object {
        const val CLASSES = 4
        private const val MAGIC = 0x31434341 // "ACC1"

        /** a half precision number, android.util.Half needs a newer Android */
        fun halfToFloat(half: Int): Float {
            val sign = (half and 0x8000) shl 16
            val exponent = (half ushr 10) and 0x1f
            val mantissa = half and 0x3ff
            val bits = when (exponent) {
                0 -> return (if (sign == 0) 1f else -1f) * mantissa / (1 shl 24) // zero or tiny
                0x1f -> sign or 0x7f800000 or (mantissa shl 13)
                else -> sign or ((exponent + 112) shl 23) or (mantissa shl 13)
            }
            return Float.fromBits(bits)
        }
    }
}
