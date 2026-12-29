// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import java.io.DataInputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EmojiPairParserTest {
    private fun parse(text: String) = EmojiPairParser.parse(text)?.let { it.first to it.second }

    @Test fun twoEmoji() {
        assertEquals("1f600" to "1f525", parse("😀🔥"))
        assertEquals("1f600" to "1f525", parse("look 😀🔥"))
        assertEquals("1f600" to "1f525", parse("😀 🔥 "))
        assertEquals("1f525" to "1f600", parse("😀🔥😀"))
    }

    @Test fun variationSelectorsSkinTonesAndSequences() {
        assertEquals("2764" to "2615", parse("❤️☕"))
        assertEquals("1f44d" to "2764", parse("👍🏽❤️"))
        assertEquals("2764-200d-1f525" to "1f600", parse("❤️‍🔥😀"))
        assertEquals("1f636-200d-1f32b" to "1f62e-200d-1f4a8", parse("😶‍🌫️😮‍💨"))
    }

    @Test fun nothingToOffer() {
        assertNull(parse(""))
        assertNull(parse("😀"))
        assertNull(parse("hello"))
        assertNull(parse("😀a🔥"))
        assertNull(parse("😀🔥a"))
        assertNull(parse("😀  🔥"))
        assertNull(parse("😀🔥  "))
        assertNull(parse("😀🇭🇺"))
        assertNull(parse("😀1️⃣"))
        assertNull(parse("\udd25")) // half a surrogate pair
    }

    // the helper only knows these, so the keyboard has to recognize all of them
    @Test fun allSupportedEmojiAreRecognized() {
        val index = File("../emojikitchen/src/main/assets/combinations.bin")
        val emoji = DataInputStream(index.inputStream().buffered()).use { input ->
            input.skipBytes(4)
            List(input.readUnsignedShort()) {
                String(ByteArray(input.readUnsignedByte()).also { input.readFully(it) })
            }
        }
        assert(emoji.size > 500)
        for (key in emoji) {
            val text = key.split('-').joinToString("") { String(Character.toChars(it.toInt(16))) }
            val expected = key.split('-').filterNot { it == "fe0f" }.joinToString("-")
            assertEquals(expected to "1f600", parse("$text😀"), key)
        }
    }

    @Test fun mimeType() {
        assertEquals(MIME_STICKER, chooseStickerMimeType(arrayOf("image/*", "image/webp.wasticker")))
        assertEquals(MIME_WEBP, chooseStickerMimeType(arrayOf("image/png", "image/webp")))
        assertEquals(MIME_WEBP, chooseStickerMimeType(arrayOf("image/*")))
        assertEquals(MIME_WEBP, chooseStickerMimeType(arrayOf("*/*")))
        assertNull(chooseStickerMimeType(arrayOf("image/gif", "image/png")))
        assertNull(chooseStickerMimeType(emptyArray()))
    }
}
