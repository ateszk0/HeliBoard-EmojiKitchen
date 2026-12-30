// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CombinationIndexTest {
    private val index = File("src/main/assets/combinations.bin").inputStream().use { CombinationIndex.read(it) }

    @Test fun findsCombinationsInBothOrders() {
        assertTrue(index.size > 140_000)
        val combination = assertNotNull(index.find("1f600", "1f525"))
        assertEquals(combination, index.find("1f525", "1f600"))
        assertTrue(combination.url.startsWith("https://www.gstatic.com/android/keyboard/emojikitchen/20"))
    }

    @Test fun variationSelectorsAndSkinTonesDoNotMatter() {
        val heart = assertNotNull(index.find("2764", "2764"))
        assertEquals("2764-fe0f", heart.left)
        assertTrue(heart.url.endsWith("/u2764-ufe0f/u2764-ufe0f_u2764-ufe0f.png"), heart.url)
        assertEquals(heart, index.find("2764-fe0f", "2764-1f3fd"))
    }

    @Test fun listedPartnersAreExactlyTheFindableOnes() {
        val all = index.allEmoji()
        assertTrue(all.size >= 619) // automated builds use newer lists
        for (first in listOf("1f600", "2764", "1fae0")) {
            val partners = index.partners(first).toSet()
            assertTrue(partners.size > 100, "$first has ${partners.size} partners")
            assertEquals(all.filter { index.find(first, it) != null }.toSet(), partners)
        }
        assertEquals(emptyList(), index.partners("61"))
    }

    @Test fun unknownInputIsRejected() {
        assertNull(index.find("1f600", "61"))
        assertNull(index.find("1f600", "../../secret"))
        assertNull(index.find("", "1f600"))
        assertFailsWith<IOException> { CombinationIndex.read("nonsense".byteInputStream()) }
    }
}
