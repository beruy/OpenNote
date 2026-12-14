package com.opennote.app.reader.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingStatsTest {
    @Test
    fun countsSynthesisAgainstAudioAndTheWaits() {
        var stats = ReadingStats("chatterbox")
        stats = stats.synthesized(3f, 4f).synthesized(5f, 4f).synthesized(1f, null)
        stats = stats.heard(2.5f, first = true).heard(0.1f, first = false).heard(1.5f, first = false).heard(3f, first = false)
        assertEquals(4, stats.sentences)
        assertEquals(2.5f, stats.startSeconds, 0.001f)
        assertEquals(1f, stats.ratio!!, 0.001f) // 8 s of synthesis for 8 s of audio; the unknown one is left out
        assertEquals(2, stats.waits)
        assertEquals(4.5f, stats.waitSeconds, 0.001f)
        assertEquals(3f, stats.longestWait, 0.001f)
        assertEquals(null, ReadingStats("system").synthesized(0f, null).ratio)
    }

    @Test
    fun nothingToSayIsSilenceAndACutSentencePausesBriefly() {
        var calls = 0
        assertEquals(0, prepareNanoSamples("   ") { calls++; FloatArray(1) }.size)
        assertEquals(0, prepareNanoSamples(" , . ") { calls++; FloatArray(1) }.size)
        assertEquals(0, calls)

        val sentence = List(30) { "the samples from the previous experiment" }.joinToString(" and ") + "."
        val units = SpeechUnits.fromPage(0, sentence, SpeechNormalizer(), NANO_PASSAGE_LENGTH)
        assertEquals(true, units.size > 1)
        assertEquals(SpeechUnits.CUT_PAUSE_MS, units.first().pauseAfterMs)
        assertEquals(500L, units.last().pauseAfterMs)
        val two = SpeechUnits.fromPage(0, "First sentence here. Second one.", SpeechNormalizer())
        assertEquals(250L, two.first().pauseAfterMs)
    }
}
