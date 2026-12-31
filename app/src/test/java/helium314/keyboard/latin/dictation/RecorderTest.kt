// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** When dictation stops listening, and what it keeps. */
class RecorderTest {
    /** plays [parts] of (seconds, loudness), then nothing more */
    private class Sound(vararg parts: Pair<Double, Double>) : AudioSource {
        private val samples = parts.flatMap { (seconds, loudness) ->
            List((seconds * Recorder.SAMPLE_RATE).toInt()) { (sin(it * 0.3) * loudness * 32767).toInt().toShort() }
        }
        var position = 0
        override fun read(buffer: ShortArray): Int {
            val count = minOf(buffer.size, samples.size - position, 700) // like a real one in smaller pieces
            for (i in 0 until count) buffer[i] = samples[position++]
            return count
        }
        override fun close() {}
    }

    private fun record(source: AudioSource, stop: AtomicBoolean = AtomicBoolean(), level: (Float) -> Unit = {}) =
        Recorder.record(source, stop, level)

    private fun seconds(samples: FloatArray) = samples.size.toDouble() / Recorder.SAMPLE_RATE

    @Test fun silenceAfterSpeechEndsItAndIsCutOff() {
        val source = Sound(1.0 to 0.002, 2.0 to 0.3, 10.0 to 0.002)
        val result = assertNotNull(record(source))
        // the speech and a little around it
        assertEquals(2.8, seconds(result), 0.11)
        // stopped two seconds after the speech
        assertEquals(5.0, source.position.toDouble() / Recorder.SAMPLE_RATE, 0.11)
        assertTrue(result.any { abs(it) > 0.2f })
    }

    @Test fun shortPausesBelongToIt() {
        val result = assertNotNull(record(Sound(1.0 to 0.2, 1.5 to 0.001, 1.0 to 0.2, 5.0 to 0.001)))
        assertEquals(3.9, seconds(result), 0.11)
    }

    @Test fun speakingRightAwayIsHeard() {
        assertEquals(2.4, seconds(assertNotNull(record(Sound(2.0 to 0.2, 5.0 to 0.003)))), 0.11)
    }

    @Test fun aQuietVoiceIsHeard() {
        assertNotNull(record(Sound(1.0 to 0.001, 1.0 to 0.03, 3.0 to 0.001)))
    }

    @Test fun onlyNoiseIsNothing() {
        val source = Sound(20.0 to 0.008)
        assertNull(record(source))
        assertEquals(8.0, source.position.toDouble() / Recorder.SAMPLE_RATE, 0.11)
    }

    @Test fun stoppingByHandKeepsWhatWasSaid() {
        val stop = AtomicBoolean()
        var pieces = 0
        val result = assertNotNull(record(Sound(60.0 to 0.2), stop) { if (++pieces == 15) stop.set(true) })
        assertEquals(1.5, seconds(result), 0.11)
    }

    @Test fun itEndsAfterAMinute() {
        assertEquals(60.0, seconds(assertNotNull(record(Sound(90.0 to 0.2)))), 0.11)
    }

    @Test fun aSourceWhichEndsIsFine() {
        assertEquals(0.55, seconds(assertNotNull(record(Sound(0.55 to 0.2)))), 0.01)
        assertNull(record(Sound()))
    }

    @Test fun theModelOnlyComputesAsMuchAsRecorded() {
        assertEquals(256, Recorder.audioContext(Recorder.SAMPLE_RATE))
        assertEquals(564, Recorder.audioContext(Recorder.SAMPLE_RATE * 10))
        assertEquals(1500, Recorder.audioContext(Recorder.SAMPLE_RATE * 60))
    }

    @Test fun insertedTextFitsInItsPlace() {
        fun insert(text: String, before: String) = Dictation.forInsertion(text, before)
        assertEquals("Holnap jövök.", insert(" holnap jövök.", ""))
        assertEquals(" Holnap jövök", insert("holnap jövök", "Szia!"))
        assertEquals("Holnap", insert("holnap", "Szia.\n"))
        assertEquals(" holnap", insert("holnap", "akkor"))
        assertEquals("holnap", insert("holnap", "akkor "))
        assertEquals("Holnap", insert("holnap", "jó? "))
        assertEquals("idézet", insert("idézet", "mondta: „"))
        assertEquals("Anna jön", insert("Anna jön", "és "))
        assertEquals("", insert("  ", "x"))
    }
}
