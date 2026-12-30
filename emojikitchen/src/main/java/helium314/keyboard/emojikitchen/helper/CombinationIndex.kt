// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream

/**
 * The list of existing Emoji Kitchen combinations, see tools/make-emoji-kitchen-index.
 * Only emoji contained in this list ever become part of a request.
 */
class CombinationIndex private constructor(
    private val emoji: Array<String>, // codepoints as used by Google, e.g. "2764-fe0f"
    private val dates: IntArray,
    private val pairs: IntArray, // left shl 16 or right, sorted
    private val pairDates: ByteArray,
) {
    private val emojiByKey = emoji.indices.associateBy { normalize(emoji[it]) }

    val size get() = pairs.size

    data class Combination(val left: String, val right: String, val date: Int) {
        val url get() = "https://www.gstatic.com/android/keyboard/emojikitchen/$date/${part(left)}/${part(left)}_${part(right)}.png"
        /** name of the files made from this combination, the date changes when Google redraws it */
        val name get() = "${left}_${right}_$date"
        val fileName get() = "sticker_$name.webp"

        private fun part(codepoints: String) = codepoints.split('-').joinToString("-") { "u$it" }
    }

    /** all emoji which are part of at least one combination */
    fun allEmoji(): List<String> = emoji.toList()

    /** all emoji which can be combined with [first], empty if [first] is unknown */
    fun partners(first: String): List<String> {
        val a = emojiByKey[normalize(first)] ?: return emptyList()
        return emoji.indices.filter { b -> get(a, b) != null || get(b, a) != null }.map { emoji[it] }
    }

    /** Returns the combination of the two emoji, preferring [first] on the left side. */
    fun find(first: String, second: String): Combination? {
        val a = emojiByKey[normalize(first)] ?: return null
        val b = emojiByKey[normalize(second)] ?: return null
        return get(a, b) ?: get(b, a)
    }

    private fun get(left: Int, right: Int): Combination? {
        val i = pairs.binarySearch((left shl 16) or right)
        return if (i < 0) null else Combination(emoji[left], emoji[right], dates[pairDates[i].toInt() and 0xff])
    }

    companion object {
        /** removes variation selectors and skin tones, which don't matter for finding a combination */
        fun normalize(codepoints: String) = codepoints.lowercase()
            .split('-')
            .filterNot { it == "fe0f" || it in SKIN_TONES }
            .joinToString("-")

        private val SKIN_TONES = setOf("1f3fb", "1f3fc", "1f3fd", "1f3fe", "1f3ff")

        fun read(stream: InputStream): CombinationIndex {
            val input = DataInputStream(stream.buffered())
            val magic = ByteArray(4).also { input.readFully(it) }
            if (String(magic, Charsets.US_ASCII) != "EKI1") throw IOException("not a combination index")
            val emoji = Array(input.readUnsignedShort()) {
                String(ByteArray(input.readUnsignedByte()).also { input.readFully(it) }, Charsets.US_ASCII)
            }
            val dates = IntArray(input.readUnsignedShort()) { input.readInt() }
            val count = input.readInt()
            val pairs = IntArray(count)
            val pairDates = ByteArray(count)
            for (i in 0 until count) {
                pairs[i] = input.readInt()
                pairDates[i] = input.readByte()
            }
            return CombinationIndex(emoji, dates, pairs, pairDates)
        }
    }
}
