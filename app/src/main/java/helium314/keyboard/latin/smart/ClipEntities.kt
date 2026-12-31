// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.smart

/** Something useful inside a copied text, which can be inserted on its own. */
data class ClipEntity(val type: Type, val value: String) {
    /** [isNumber] tells whether it makes sense in a field for numbers. */
    enum class Type(val symbol: String, val isNumber: Boolean) {
        CODE("🔑", true),
        PHONE("📞", true),
        EMAIL("✉", false),
        LINK("🔗", false),
        ACCOUNT("🏦", true),
        ADDRESS("📍", false),
    }
}

/** Finds verification codes, phone numbers, addresses and the like in a copied text, on the device. */
object ClipEntities {
    private const val MAX_TEXT = 2000
    private const val MAX_ENTITIES = 6

    private val EMAIL = Regex("""[\p{L}0-9._%+-]+@[\p{L}0-9-]+(?:\.[\p{L}0-9-]+)*\.\p{L}{2,}""")
    private val LINK = Regex("""(?i)\b(?:https?://|www\.)[^\s<>"'„”]+""")
    private val IBAN = Regex("""\b[A-Z]{2}\d{2}(?: ?[A-Z0-9]{4}){2,7}(?: ?[A-Z0-9]{1,3})?\b""")
    private val ACCOUNT = Regex("""(?<![\d-])\d{8}[- ]\d{8}(?:[- ]\d{8})?(?![\d-])""")
    private val PHONE = Regex(
        // international, Hungarian with 06, or Hungarian mobile without prefix
        """(?<![\w+])(?:(?:\+|00)[1-9](?:[ ()./-]{0,2}\d){6,13}|06[ /-]?(?:\(\d{1,2}\)|\d{1,2})[ /-]?\d{3}[ -]?\d{3,4}|(?:20|30|31|50|70)[ /-]\d{3}[ -]?\d{4})(?![\d])"""
    )
    private val ADDRESS = Regex(
        """\b\d{4},? \p{Lu}[\p{L}.-]+,? (?:[\p{L}0-9.'-]+ ){0,4}?(?:utca|utcája|u\.|út|útja|tér|tere|körút|körútja|krt\.|sétány|köz|sor|fasor|dűlő|park|rakpart|lakótelep)(?: \d+(?:[/-]?\p{L}{1,2}\b)?(?:[./]\d*)?)?"""
    )
    private val CODE_WORD = Regex(
        """(?i)\b(?:kód|kod|kódod|kodod|kódja|kodja|kódot|kodot|code|jelszó|jelszo|jelszavad|password|passcode|pin|otp|verification|verify|megerősít|megerősítő|hitelesítő|azonosító|belépési|token)[\p{L}]*"""
    )
    private val CODE = Regex("""(?<![\d+.,/:]|\d-)(?:\d{3}[ -]\d{3}|\d{4,8})(?![\d]|[.,/:-]\d)""")
    private val MONEY = Regex("""^\s?(?:Ft|HUF|EUR|USD|€|\$|forint)""", RegexOption.IGNORE_CASE)

    fun find(text: CharSequence): List<ClipEntity> {
        var rest = text.take(MAX_TEXT).toString()
        val found = mutableListOf<ClipEntity>()
        // what is found gets blanked out, so e.g. digits of a link are not taken for a code
        fun collect(regex: Regex, type: ClipEntity.Type, clean: (String) -> String? = { it }) {
            regex.findAll(rest).toList().forEach { match ->
                val value = clean(match.value) ?: return@forEach
                found.add(ClipEntity(type, value))
                rest = rest.replaceRange(match.range, " ".repeat(match.range.count()))
            }
        }
        collect(LINK, ClipEntity.Type.LINK, ::trimLink)
        collect(EMAIL, ClipEntity.Type.EMAIL)
        collect(IBAN, ClipEntity.Type.ACCOUNT) { it.takeIf(::isValidIban) }
        collect(ACCOUNT, ClipEntity.Type.ACCOUNT)
        collect(PHONE, ClipEntity.Type.PHONE) { phone -> phone.trim().takeIf { it.count(Char::isDigit) in 8..15 } }
        collect(ADDRESS, ClipEntity.Type.ADDRESS) { it.trim().trimEnd('.', ',') }
        findCode(rest)?.let { found.add(ClipEntity(ClipEntity.Type.CODE, it)) }
        return found.distinct().sortedBy { it.type.ordinal }.take(MAX_ENTITIES)
    }

    /** a number only counts as code if the text speaks of one */
    private fun findCode(text: String): String? {
        val words = CODE_WORD.findAll(text).map { it.range }.toList()
        if (words.isEmpty()) return null
        return CODE.findAll(text)
            .filterNot { MONEY.containsMatchIn(text.substring(it.range.last + 1)) }
            // the number closest to such a word, preferably after it
            .minByOrNull { number ->
                words.minOf { word ->
                    if (number.range.first > word.last) number.range.first - word.last
                    else 2 * (word.first - number.range.last)
                }
            }
            ?.value?.filter(Char::isDigit)
    }

    /** removes punctuation which belongs to the sentence around a link */
    private fun trimLink(link: String): String? {
        var result = link
        while (result.isNotEmpty()) {
            val last = result.last()
            val closing = last == ')' && result.count { it == '(' } < result.count { it == ')' }
            if (closing || last in ".,;:!?]}…") result = result.dropLast(1) else break
        }
        return result.takeIf { it.substringAfter("://").removePrefix("www.").any(Char::isLetterOrDigit) }
    }

    private fun isValidIban(iban: String): Boolean {
        val compact = iban.replace(" ", "")
        if (compact.length !in 15..34) return false
        var remainder = 0
        (compact.drop(4) + compact.take(4)).forEach {
            val value = Character.digit(it, 36)
            remainder = (remainder * (if (value > 9) 100 else 10) + value) % 97
        }
        return remainder == 1
    }
}
