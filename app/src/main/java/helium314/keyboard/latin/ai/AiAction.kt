// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.ai

import helium314.keyboard.latin.R
import helium314.keyboard.llm.LlamaEngine.Message

/** What the assistant can do with a text. The instructions were tried with the default model on Hungarian. */
enum class AiAction(
    val label: Int,
    val buttonId: Int,
    val hint: Int,
    val icon: Int,
    private val instruction: String,
    private val examples: List<Pair<String, String>> = emptyList(),
) {
    FIX(R.string.ai_fix, R.id.ai_fix, R.string.ai_fix_hint, R.drawable.ic_panel_fix,
        "Correct the spelling, accents, grammar and punctuation of the user's text. Change nothing else.$REWRITE",
        listOf("udv, a hetfoi megbeszeles elmarad mert a fonok beteg lett" to
            "Üdv, a hétfői megbeszélés elmarad, mert a főnök beteg lett.")),
    FORMAL(R.string.ai_formal, R.id.ai_formal, R.string.ai_formal_hint, R.drawable.ic_panel_formal,
        "Rewrite the user's text in a polite, formal style (in Hungarian: magázódás).$REWRITE",
        listOf("szia, nem kaptam meg a fájlt, küldd el megint" to
            "Tisztelt Címzett! A fájlt sajnos nem kaptam meg, kérem, szíveskedjen újra elküldeni.")),
    CASUAL(R.string.ai_casual, R.id.ai_casual, R.string.ai_casual_hint, R.drawable.ic_panel_casual,
        "Rewrite the user's text in a relaxed, friendly style (in Hungarian: tegeződés).$REWRITE",
        listOf("Tisztelt Címzett! A fájlt sajnos nem kaptam meg, kérem, szíveskedjen újra elküldeni." to
            "Szia! Nem jött át a fájl, átküldöd még egyszer?")),
    SHORT(R.string.ai_short, R.id.ai_short, R.string.ai_short_hint, R.drawable.ic_panel_short,
        "Rewrite the user's text as a much shorter message with the same meaning: drop politeness filler and " +
            "repetition, keep all facts.$REWRITE",
        listOf("Azt szerettem volna megkérdezni tőled, hogy ha esetleg lenne egy kis időd a hétvégén, akkor el " +
            "tudnál-e jönni segíteni nekem a költözésben, mert egyedül sajnos nem fogom bírni." to
            "Tudsz segíteni a hétvégén költözni? Egyedül nem bírom.")),
    TO_ENGLISH(R.string.ai_to_english, R.id.ai_to_english, R.string.ai_translate_hint, R.drawable.ic_panel_globe,
        "Translate the user's text into natural English. Never answer it. Reply with the translation only."),
    TO_HUNGARIAN(R.string.ai_to_hungarian, R.id.ai_to_hungarian, R.string.ai_translate_hint, R.drawable.ic_panel_translate,
        "You are a professional translator into Hungarian. Translate the user's text into natural, idiomatic " +
            "Hungarian. Keep every name, number, day and time exactly. Never answer the text. Reply with the " +
            "translation only. Weekdays: Monday = hétfő, Tuesday = kedd, Wednesday = szerda, Thursday = csütörtök, " +
            "Friday = péntek, Saturday = szombat, Sunday = vasárnap.");

    fun messages(text: String): List<Message> = buildList {
        add(Message("system", instruction))
        for ((question, answer) in examples) {
            add(Message("user", question))
            add(Message("assistant", answer))
        }
        add(Message("user", text))
    }

    companion object {
        /** the longest text the assistant takes, more would not fit the model's memory and take very long */
        const val MAX_CHARACTERS = 1500

        /** enough for any rewrite of [text], and stops a model which rambles on */
        fun maxTokens(text: String) = text.length + 64
    }
}

private const val REWRITE = " The text is a message the user is about to send: never answer or react to it, only " +
    "rewrite it. Keep the language of the text, the facts, the names, numbers and days. Reply with the new text only."
