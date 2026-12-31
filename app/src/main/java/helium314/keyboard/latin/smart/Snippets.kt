// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.smart

import android.content.Context
import androidx.core.content.edit
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.protectedPrefs
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** An abbreviation and the text offered in its place. */
@Serializable
data class Snippet(val trigger: String, val text: String)

/** [snippet] was typed right before the cursor and replaces [length] characters there. */
data class SnippetMatch(val snippet: Snippet, val length: Int, val trailingSpace: Boolean)

/** The text of a snippet with the placeholders filled in; the cursor belongs [cursorFromEnd] characters before its end. */
data class Expansion(val text: String, val cursorFromEnd: Int)

object Snippets {
    private const val TAG = "Snippets"
    private const val PREF = "smart_snippets"
    const val MIN_TRIGGER_LENGTH = 2
    const val MAX_TRIGGER_LENGTH = 32

    private val PLACEHOLDER = Regex("""\{([^{}\s]{1,12})\}""")

    private var cache: Pair<String, List<Snippet>>? = null

    fun isValidTrigger(trigger: String) =
        trigger.length in MIN_TRIGGER_LENGTH..MAX_TRIGGER_LENGTH && trigger.none { it.isWhitespace() }

    fun load(context: Context): List<Snippet> = try {
        val json = context.protectedPrefs().getString(PREF, null)
        if (json == null) emptyList()
        else cache?.takeIf { it.first == json }?.second
            ?: Json.decodeFromString<List<Snippet>>(json).also { cache = json to it }
    } catch (e: Exception) { // e.g. before the first unlock of the device
        Log.w(TAG, "can't load snippets", e)
        emptyList()
    }

    fun save(context: Context, snippets: List<Snippet>) =
        context.protectedPrefs().edit { putString(PREF, Json.encodeToString(snippets)) }

    /** the snippet whose abbreviation is right before the cursor, possibly followed by one space */
    fun find(textBeforeCursor: CharSequence, snippets: List<Snippet>): SnippetMatch? {
        if (snippets.isEmpty()) return null
        val trailingSpace = textBeforeCursor.endsWith(' ')
        val text = if (trailingSpace) textBeforeCursor.dropLast(1) else textBeforeCursor
        val word = text.takeLastWhile { !it.isWhitespace() }.toString()
        if (word.length < MIN_TRIGGER_LENGTH) return null
        // ignoring case, as the keyboard may have capitalized the first letter
        val snippet = snippets.firstOrNull { it.trigger.equals(word, ignoreCase = true) } ?: return null
        return SnippetMatch(snippet, word.length + if (trailingSpace) 1 else 0, trailingSpace)
    }

    fun expand(template: String, date: Date, locale: Locale, clipboard: () -> String): Expansion {
        val result = StringBuilder()
        var cursor = -1
        var copied = 0
        PLACEHOLDER.findAll(template).forEach { match ->
            result.append(template, copied, match.range.first)
            copied = match.range.last + 1
            when (match.groupValues[1].lowercase(Locale.ROOT)) {
                "date", "datum", "dátum" -> result.append(DateFormat.getDateInstance(DateFormat.SHORT, locale).format(date))
                "time", "ido", "idő" -> result.append(DateFormat.getTimeInstance(DateFormat.SHORT, locale).format(date))
                "weekday", "nap" -> result.append(SimpleDateFormat("EEEE", locale).format(date))
                "clipboard", "vagolap", "vágólap" -> result.append(clipboard())
                "cursor", "kurzor" -> if (cursor < 0) cursor = result.length
                else -> result.append(match.value) // something else in braces stays as it is
            }
        }
        result.append(template.substring(copied))
        return Expansion(result.toString(), if (cursor < 0) 0 else result.length - cursor)
    }
}
