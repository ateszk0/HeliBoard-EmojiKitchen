// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.database.Cursor

/** The models the helper downloads for the keyboard. */
enum class DownloadModel(
    /** how the keyboard and the intents call it */
    val id: String,
    internal var url: String, // only changed by tests
    internal var size: Long,
    val title: Int,
    val explanation: Int,
) {
    WRITING("llm", ModelDownload.URL, ModelDownload.SIZE, R.string.model_title, R.string.model_explanation),
    /** the writing assistant can use these instead of [WRITING] */
    QWEN_9B("qwen9b", ModelDownload.QWEN_9B_URL, ModelDownload.QWEN_9B_SIZE, R.string.qwen9b_title,
        R.string.qwen9b_explanation),
    NEMOTRON("nemotron", ModelDownload.NEMOTRON_URL, ModelDownload.NEMOTRON_SIZE, R.string.nemotron_title,
        R.string.nemotron_explanation),
    SPEECH("speech", ModelDownload.SPEECH_URL, ModelDownload.SPEECH_SIZE, R.string.speech_title,
        R.string.speech_explanation);

    /** appended to the paths of the keyboard's ModelProvider */
    val path get() = if (this == WRITING) "" else "/$id"
    /** of the call which makes the keyboard check the download */
    val argument get() = if (this == WRITING) null else id

    /**
     * What the keyboard's answer to a query for this model says: the size of the unfinished download and whether
     * the model is there. Null without an answer, or if the keyboard is too old to know this model.
     */
    fun read(answer: Cursor?): Pair<Long, Boolean>? = answer?.use {
        // older keyboards answer for their only writing model whatever is asked for
        if (!it.moveToFirst() || (this == QWEN_9B || this == NEMOTRON) && it.getColumnIndex("model") < 0) null
        else it.getLong(0) to (it.getInt(1) != 0)
    }

    companion object {
        /** the keyboard's intent extra, the writing assistant's model without it */
        const val EXTRA = "model"

        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: WRITING
    }
}
