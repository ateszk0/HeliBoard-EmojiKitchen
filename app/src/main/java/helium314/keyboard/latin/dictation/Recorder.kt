// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Where the sound comes from, 16 kHz mono. An interface so tests can do without a microphone. */
interface AudioSource : AutoCloseable {
    /** fills [buffer] and returns how much was read, or less than 1 if nothing more comes */
    fun read(buffer: ShortArray): Int
}

internal class MicrophoneSource : AudioSource {
    private val record: AudioRecord

    init {
        @SuppressLint("MissingPermission") // the window asks before
        val created = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Recorder.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            max(AudioRecord.getMinBufferSize(Recorder.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT), Recorder.SAMPLE_RATE * 2))
        record = created
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IllegalStateException("the microphone can't be used")
        }
        record.startRecording()
    }

    override fun read(buffer: ShortArray) = record.read(buffer, 0, buffer.size)

    override fun close() {
        record.stop()
        record.release()
    }
}

/** Records until the speaker is done, or until told to stop. */
internal object Recorder {
    const val SAMPLE_RATE = 16000
    private const val PIECE = SAMPLE_RATE / 10
    private const val MAX_SECONDS = 60
    /** how long it may be quiet after speech, and before anything is said */
    private const val END_SILENCE = 20 // pieces of 0.1 s
    private const val START_SILENCE = 80
    /** kept around the speech */
    private const val MARGIN = 4
    private const val MIN_LEVEL = 0.01f
    private const val MAX_THRESHOLD = 0.05f

    /**
     * The speech model computes 30 seconds by default, in 1500 steps. Only computing as much as was recorded
     * is about twice as fast for short messages, and was as accurate in tests.
     */
    fun audioContext(samples: Int): Int = min(1500, max(256, ceil(samples * 50.0 / SAMPLE_RATE).toInt() + 64))

    /**
     * Blocks while recording and returns the part with speech, or null if nothing was heard. [level] gets the
     * loudness of every tenth of a second, from 0 to 1.
     */
    fun record(source: AudioSource, stop: AtomicBoolean, level: (Float) -> Unit): FloatArray? {
        val pieces = ArrayList<FloatArray>()
        val buffer = ShortArray(PIECE)
        var noise = MIN_LEVEL
        var first = -1 // first and last piece with speech
        var last = -1
        while (!stop.get() && pieces.size < MAX_SECONDS * 10) {
            var filled = 0
            while (filled < PIECE) {
                val part = ShortArray(PIECE - filled)
                val count = source.read(part)
                if (count < 1) break
                part.copyInto(buffer, filled, 0, count)
                filled += count
            }
            if (filled == 0) break
            val piece = FloatArray(filled) { buffer[it] / 32768f }
            pieces.add(piece)
            var sum = 0f
            for (value in piece) sum += value * value
            val loudness = sqrt(sum / filled)
            level(loudness)
            // follows quiet pieces at once and louder surroundings slowly
            noise = if (loudness < noise) loudness else noise + (loudness - noise) * 0.02f
            if (loudness > min(MAX_THRESHOLD, max(MIN_LEVEL, noise * 3))) {
                if (first < 0) first = pieces.size - 1
                last = pieces.size - 1
            }
            if (first < 0 && pieces.size >= START_SILENCE) break
            if (first >= 0 && pieces.size - 1 - last >= END_SILENCE) break
            if (filled < PIECE) break
        }
        if (first < 0) return null
        val kept = pieces.subList(max(0, first - MARGIN), min(pieces.size, last + 1 + MARGIN))
        val result = FloatArray(kept.sumOf { it.size })
        var position = 0
        for (piece in kept) {
            piece.copyInto(result, position)
            position += piece.size
        }
        return result
    }
}
