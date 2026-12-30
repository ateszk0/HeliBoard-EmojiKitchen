// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.content.Context
import helium314.keyboard.latin.common.splitOnWhitespace

/** An emoji of Emoji Kitchen: its codepoints as used by the helper app, and the characters to show. */
data class EmojiChoice(val codepoints: String, val emoji: String)

/** Orders emoji like the emoji palette does, and provides the characters to show for them. */
object EmojiCatalog {
    // flags are left out, there are no mixes with them
    private val categories = listOf("SMILEYS_AND_EMOTION", "PEOPLE_AND_BODY", "ANIMALS_AND_NATURE",
        "FOOD_AND_DRINK", "TRAVEL_AND_PLACES", "ACTIVITIES", "OBJECTS", "SYMBOLS")
    private val skinTones = 0x1F3FB..0x1F3FF

    private var order: Map<String, IndexedValue<String>>? = null

    @Synchronized
    private fun order(context: Context) = order ?: run {
        val result = HashMap<String, IndexedValue<String>>()
        categories.flatMap { category -> context.assets.open("emoji/$category.txt").reader().use { it.readLines() } }
            .mapNotNull { line -> line.splitOnWhitespace().firstOrNull()?.takeIf { it.isNotEmpty() } }
            .forEachIndexed { i, emoji -> result.getOrPut(codepointsOf(emoji)) { IndexedValue(i, emoji) } }
        result.also { order = it }
    }

    /** the [codepoints] as emoji, in the order of the emoji palette */
    fun choices(context: Context, codepoints: List<String>): List<EmojiChoice> {
        val order = order(context)
        return codepoints.map { normalize(it) }.distinct()
            .sortedBy { order[it]?.index ?: Int.MAX_VALUE }
            .map { EmojiChoice(it, order[it]?.value ?: toEmoji(it)) }
    }

    /** removes variation selectors and skin tones, like [EmojiPairParser] does for typed emoji */
    private fun normalize(codepoints: String) = codepoints.split('-')
        .filterNot { it.toInt(16) == 0xFE0F || it.toInt(16) in skinTones }
        .joinToString("-")

    private fun codepointsOf(emoji: String): String {
        val result = ArrayList<String>()
        var i = 0
        while (i < emoji.length) {
            val codePoint = emoji.codePointAt(i)
            result.add(Integer.toHexString(codePoint))
            i += Character.charCount(codePoint)
        }
        return normalize(result.joinToString("-"))
    }

    /** the characters of [codepoints] */
    fun toEmoji(codepoints: String) =
        codepoints.split('-').joinToString("") { String(Character.toChars(it.toInt(16))) }
}
