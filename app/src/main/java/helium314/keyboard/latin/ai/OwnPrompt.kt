// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.ai

import android.content.Context
import helium314.keyboard.llm.LlamaEngine.Message
import org.json.JSONArray

/** The user's own instructions to the writing assistant, and the last ones for using them again. */
object OwnPrompt {
    /** longest instruction, the model's memory also has to hold the text and the answer */
    const val MAX_CHARACTERS = 300
    private const val KEPT = 6
    private const val PREFERENCES = "ai_writer"
    private const val RECENT = "own_prompts"
    /** marks the field one types them in, for the keyboard */
    const val FIELD = "helium314.keyboard.ai.instruction"

    private const val INSTRUCTION = "You are a writing assistant built into a phone keyboard. The user gives you " +
        "an instruction and often a text. Do what the instruction says, with the text if there is one. Reply " +
        "with the result only, without explanations or quotation marks. Answer in Hungarian if the text or the " +
        "instruction is in Hungarian, unless the instruction asks for another language."

    /** asks the model to do [instruction], with [text] unless that is empty */
    fun messages(instruction: String, text: String): List<Message> = listOf(
        Message("system", INSTRUCTION),
        Message("user", if (text.isEmpty()) instruction else "$instruction\n\nText:\n$text"),
    )

    /** more room than for a rewrite, as the answer may be much longer than the text */
    fun maxTokens(text: String) = maxOf(text.length + 64, 512)

    /** the last used instructions, the newest first */
    fun recent(context: Context): List<String> = runCatching {
        val stored = JSONArray(preferences(context).getString(RECENT, null) ?: return emptyList())
        List(stored.length()) { stored.getString(it) }
    }.getOrDefault(emptyList())

    fun remember(context: Context, instruction: String) =
        store(context, listOf(instruction) + recent(context).filter { it != instruction })

    fun forget(context: Context, instruction: String) = store(context, recent(context) - instruction)

    private fun store(context: Context, instructions: List<String>) =
        preferences(context).edit().putString(RECENT, JSONArray(instructions.take(KEPT)).toString()).apply()

    private fun preferences(context: Context) = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}
