// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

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
    SPEECH("speech", ModelDownload.SPEECH_URL, ModelDownload.SPEECH_SIZE, R.string.speech_title,
        R.string.speech_explanation);

    /** appended to the paths of the keyboard's ModelProvider */
    val path get() = if (this == WRITING) "" else "/$id"
    /** of the call which makes the keyboard check the download */
    val argument get() = if (this == WRITING) null else id

    companion object {
        /** the keyboard's intent extra, the writing assistant's model without it */
        const val EXTRA = "model"

        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: WRITING
    }
}
