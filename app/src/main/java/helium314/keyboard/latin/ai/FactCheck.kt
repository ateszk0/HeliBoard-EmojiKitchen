// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.ai

/**
 * A language model may change a number or a day while rewriting or translating, which is easy to overlook
 * and can matter a lot. This finds such changes, so the user can be warned.
 */
object FactCheck {
    private val numbers = Regex("\\d+")

    // beginnings of the names of the days, Monday first; Hungarian also as typed without accents
    private val weekdays = listOf(
        listOf("hétf", "hetf", "monday", "montag"),
        listOf("kedd", "tuesday", "dienstag"),
        listOf("szerd", "wednesday", "mittwoch"),
        listOf("csütört", "csutort", "thursday", "donnerstag"),
        listOf("péntek", "pentek", "friday", "freitag"),
        listOf("szombat", "saturday", "samstag", "sonnabend"),
        listOf("vasárnap", "vasarnap", "sunday", "sonntag"),
    )

    /** whether [result] lost or changed a number or a day of the week of [source] */
    fun differs(source: String, result: String): Boolean = days(source) != days(result) || lostNumber(source, result)

    private fun days(text: String): Set<Int> {
        val words = text.lowercase().split(Regex("[^\\p{L}]+"))
        return weekdays.indices.filterTo(HashSet()) { day ->
            words.any { word -> weekdays[day].any { word.startsWith(it) } }
        }
    }

    private fun lostNumber(source: String, result: String): Boolean {
        val available = numbers.findAll(result).map { it.value.trimStart('0') }.toMutableList()
        val missing = numbers.findAll(source).map { it.value.trimStart('0') }.filterNot { available.remove(it) }
        // translations turn 3 pm into 15 o'clock and back
        return missing.any { number ->
            val value = number.toIntOrNull() ?: return@any true
            val other = if (value in 1..11) value + 12 else if (value in 13..23) value - 12 else return@any true
            !available.remove(other.toString())
        }
    }
}
