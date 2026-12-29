// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

const val MIME_STICKER = "image/webp.wasticker"
const val MIME_WEBP = "image/webp"

/** The MIME type to insert a sticker with into a field accepting [accepted], or null if not possible. */
fun chooseStickerMimeType(accepted: Array<String>): String? = when {
    accepted.any { it.equals(MIME_STICKER, true) } -> MIME_STICKER
    accepted.any { it.equals(MIME_WEBP, true) || it.equals("image/*", true) || it == "*/*" } -> MIME_WEBP
    else -> null
}

/** Two emoji as hexadecimal codepoints, without variation selectors and skin tones. */
data class EmojiPair(val first: String, val second: String)

/** Finds two emoji right before the cursor, optionally separated or followed by a single space. */
object EmojiPairParser {
    private const val ZWJ = 0x200D
    private const val VARIATION_SELECTOR = 0xFE0F
    private val skinTones = 0x1F3FB..0x1F3FF
    private val regionalIndicators = 0x1F1E6..0x1F1FF

    fun parse(text: CharSequence): EmojiPair? {
        val codePoints = IntArray(Character.codePointCount(text, 0, text.length))
        var offset = 0
        for (i in codePoints.indices) {
            codePoints[i] = Character.codePointAt(text, offset)
            offset += Character.charCount(codePoints[i])
        }
        val (second, secondStart) = emojiBefore(codePoints, skipSpace(codePoints, codePoints.size)) ?: return null
        val (first, _) = emojiBefore(codePoints, skipSpace(codePoints, secondStart)) ?: return null
        return EmojiPair(first, second)
    }

    private fun skipSpace(codePoints: IntArray, end: Int) =
        if (end > 0 && codePoints[end - 1] == ' '.code) end - 1 else end

    /** the emoji (possibly a ZWJ sequence) ending before [end], and where it starts */
    private fun emojiBefore(codePoints: IntArray, end: Int): Pair<String, Int>? {
        var i = end
        val parts = ArrayDeque<String>()
        while (true) {
            while (i > 0 && (codePoints[i - 1] == VARIATION_SELECTOR || codePoints[i - 1] in skinTones)) i--
            if (i == 0 || !isEmojiBase(codePoints[i - 1])) return null
            i--
            parts.addFirst(Integer.toHexString(codePoints[i]))
            if (i == 0 || codePoints[i - 1] != ZWJ) break
            parts.addFirst(Integer.toHexString(ZWJ))
            i--
        }
        return parts.joinToString("-") to i
    }

    // flags (regional indicators) and keycaps don't exist in Emoji Kitchen
    private fun isEmojiBase(c: Int) = c !in regionalIndicators && (c in 0x1F000..0x1FAFF || c in 0x2600..0x27BF
            || c in 0x2300..0x23FF || c in 0x2B00..0x2BFF || c in 0x2194..0x21AA || c in 0x25AA..0x25FE
            || c == 0x00A9 || c == 0x00AE || c == 0x203C || c == 0x2049 || c == 0x2122 || c == 0x2139 || c == 0x24C2
            || c == 0x2934 || c == 0x2935 || c == 0x3030 || c == 0x303D || c == 0x3297 || c == 0x3299)
}
