// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.accents

/**
 * Puts the missing accents on Hungarian text. Only a, e, i, o and u without accent are changed, so the result
 * has the same length, and accents which are there already stay.
 */
internal class Accents(private val net: AccentNet) {
    fun restore(text: String): String {
        val length = text.codePointCount(0, text.length)
        val ids = IntArray(length)
        val upper = IntArray(length)
        val hints = IntArray(length)
        val index = IntArray(length) // where the character is in the text
        var position = 0
        for (i in 0 until length) {
            index[i] = position
            val point = text.codePointAt(position)
            encode(point, i, ids, upper, hints)
            position += Character.charCount(point)
        }
        val change = changeable(text)
        if (index.none { change[it] }) return text
        // the network was not trained on where a text starts and ends, a newline on each side helps it there
        fun padded(values: IntArray, edge: Int) =
            IntArray(length + 2) { if (it == 0 || it == length + 1) edge else values[it - 1] }
        val scores = net.scores(padded(ids, NEWLINE), padded(upper, 0), padded(hints, 0))
        val result = text.toCharArray()
        for (i in 0 until length) {
            val at = index[i]
            if (!change[at]) continue
            val letter = result[at]
            val forms = FORMS[letter.lowercaseChar()] ?: continue
            val row = (i + 1) * AccentNet.CLASSES
            var best = 0
            for (k in 1 until forms.length)
                if (scores[row + k] > scores[row + best]) best = k
            result[at] = if (letter.isUpperCase()) forms[best].uppercaseChar() else forms[best]
        }
        return String(result)
    }

    /**
     * Which characters may get an accent: not in addresses, tags, codes with digits, and not in short words
     * written in capitals like "OK" or "EU".
     */
    private fun changeable(text: String): BooleanArray {
        val result = BooleanArray(text.length) { text[it].lowercaseChar() in FORMS }
        fun keep(range: IntRange) = range.forEach { result[it] = false }
        TOKEN.findAll(text).forEach { token ->
            val value = token.value
            if (value.startsWith("#") || "@" in value || ADDRESS.containsMatchIn(value)) keep(token.range)
        }
        WORD.findAll(text).forEach { word ->
            val value = word.value
            if (value.any { it.isDigit() } && !value.first().isDigit()) keep(word.range) // "A4", "mp3"
        }
        // at the end of a sentence "ok" is far more often okay or reason than "ők", which the network prefers
        OKAY.findAll(text).forEach { keep(it.range) }
        // unless everything is written in capitals
        if (text.any { it.isLowerCase() })
            WORD.findAll(text).forEach { word ->
                if (word.value.length in 2..3 && word.value.all { it.isUpperCase() }) keep(word.range)
            }
        return result
    }

    private fun encode(point: Int, i: Int, ids: IntArray, upper: IntArray, hints: IntArray) {
        var low = Character.toLowerCase(point)
        low = ALIASES[low] ?: low
        var accent = 0
        ACCENTED[low]?.let { (letter, kind) ->
            low = letter.code
            accent = kind
        }
        val id = when {
            low >= 'a'.code && low <= 'z'.code -> FIRST_LETTER + low - 'a'.code
            low == '\n'.code -> NEWLINE
            Character.isWhitespace(low) || Character.isSpaceChar(low) -> SPACE
            Character.isDigit(low) -> DIGIT
            low < 128 && low.toChar() in PUNCTUATION -> FIRST_PUNCTUATION + PUNCTUATION.indexOf(low.toChar())
            Character.isLetter(low) -> OTHER_LETTER
            else -> OTHER
        }
        ids[i] = id
        upper[i] = if (Character.isUpperCase(point) && (id == OTHER_LETTER || id in FIRST_LETTER until FIRST_PUNCTUATION)) 1 else 0
        hints[i] = accent
    }

    private companion object {
        // the numbering of tools/accent-model/common.py
        const val OTHER_LETTER = 1
        const val OTHER = 2
        const val SPACE = 3
        const val DIGIT = 4
        const val NEWLINE = 5
        const val FIRST_LETTER = 6
        const val FIRST_PUNCTUATION = 32
        const val PUNCTUATION = ".,!?:;-\"'()/@#"

        val ALIASES = mapOf('…' to '.', '–' to '-', '—' to '-', '„' to '"', '“' to '"', '”' to '"', '’' to '\'',
            '‘' to '\'', '«' to '"', '»' to '"').entries.associate { it.key.code to it.value.code }
        /** the forms of a letter, in the order of the classes of the network */
        val FORMS = mapOf('a' to "aá", 'e' to "eé", 'i' to "ií", 'o' to "oóöő", 'u' to "uúüű")
        val ACCENTED = FORMS.flatMap { (letter, forms) ->
            (1 until forms.length).map { forms[it].code to (letter to it) }
        }.toMap()
        val TOKEN = Regex("\\S+")
        val WORD = Regex("[\\p{L}\\p{N}_]+")
        val OKAY = Regex("(?<![\\p{L}\\p{N}_])[oO]k(?=\\s*([.,!?;:)]|$))")
        val ADDRESS = Regex("://|^www\\.|\\.(hu|com|net|org|eu|info|io|de|at|ro|sk)(/|[^\\p{L}]*$)", RegexOption.IGNORE_CASE)
    }
}
