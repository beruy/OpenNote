package com.opennote.app

import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhisperFeaturesTest {
    @Test fun melScaleIsLinearBelowOneKilohertzAndLogarithmicAbove() {
        assertEquals(15.0, WhisperFeatures.hzToMel(1000.0), 1e-9)
        assertEquals(7.5, WhisperFeatures.hzToMel(500.0), 1e-9)
        for (hz in listOf(100.0, 1000.0, 4000.0, 8000.0)) assertEquals(hz, WhisperFeatures.melToHz(WhisperFeatures.hzToMel(hz)), 1e-6)
    }

    @Test fun filterBankHasEightyTriangularBands() {
        val filters = WhisperFeatures.filters
        assertEquals(80, filters.size)
        assertTrue(filters.all { it.size == 201 && it.all { w -> w >= 0f } && it.any { w -> w > 0f } })
        // Slaney normalization: each band's area is about one (weights times the 40 Hz bin width); the
        // wide bands above 1 kHz show it clearly.
        filters.drop(40).forEach { band -> assertEquals(1.0, band.sum() * 40.0, 0.1) }
    }

    @Test fun silenceGivesTheFloorEverywhere() {
        val features = WhisperFeatures.logMel(FloatArray(16_000))
        assertEquals(80 * 3000, features.size)
        assertTrue(features.all { kotlin.math.abs(it - (-1.5f)) < 1e-4f })
    }

    @Test fun aToneLightsTheMatchingBand() {
        val tone = FloatArray(16_000) { (0.5 * sin(2 * PI * 1000 * it / 16_000)).toFloat() }
        val features = WhisperFeatures.logMel(tone)
        val frame = 50
        val loudest = (0 until 80).maxBy { features[it * 3000 + frame] }
        val centre = (0 until 80).maxBy { WhisperFeatures.filters[it][25] } // 1000 Hz is FFT bin 25.
        assertTrue(kotlin.math.abs(loudest - centre) <= 1)
        assertTrue(features.all { it.isFinite() && it >= -1.6f })
    }

    @Test fun windowsCoverTheWholeRecording() {
        assertEquals(1, WhisperFeatures.windows(0))
        assertEquals(1, WhisperFeatures.windows(480_000))
        assertEquals(2, WhisperFeatures.windows(480_001))
    }

    @Test fun bytePiecesDecodeTurkishText() {
        // "Ġ" stands for a space; "Ã¼" and "Ä±" are the UTF-8 bytes of ü and ı.
        val pieces = arrayOf<String?>("ĠgÃ¼n", "aydÄ±n", "!")
        assertEquals("günaydın!", ByteLevelDecoder.decode(listOf(0, 1, 2), pieces))
        assertEquals("günaydın", ByteLevelDecoder.decode(listOf(0, 1, WhisperTokens.END, 50300), pieces))
    }

    @Test fun decodingNeverChoosesSpecialOrSuppressedTokens() {
        val logits = FloatArray(51_865)
        logits[WhisperTokens.TRANSCRIBE] = 100f; logits[220] = 50f; logits[1] = 40f; logits[WhisperTokens.END] = 30f; logits[400] = 20f
        assertEquals(400, WhisperTokens.choose(logits, first = true))
        assertEquals(220, WhisperTokens.choose(logits, first = false))
    }

    @Test fun loopsAreStopped() {
        assertTrue(WhisperTokens.looping(List(8) { 5 }))
        assertTrue(WhisperTokens.looping(List(4) { listOf(7, 8, 9) }.flatten()))
        assertFalse(WhisperTokens.looping(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)))
    }

    @Test fun promptAsksForTranscriptionWithoutTimestamps() {
        assertEquals(listOf(50258L, 50268L, 50359L, 50363L), WhisperTokens.prompt(WhisperTokens.TURKISH).toList())
    }

    @Test fun resamplingKeepsDurationAndShape() {
        val input = FloatArray(22_050) { (it % 100) / 100f }
        val out = AudioDecoding.FloatList()
        val resampler = AudioDecoding.Resampler(22_050, 16_000, out)
        input.forEach(resampler::add)
        assertEquals(16_000.0, out.size.toDouble(), 2.0)
        val same = AudioDecoding.FloatList()
        AudioDecoding.Resampler(16_000, 16_000, same).let { r -> floatArrayOf(.1f, .2f, .3f).forEach(r::add) }
        assertEquals(listOf(.1f, .2f, .3f), same.toArray().toList())
    }

    @Test fun pcmIsLittleEndianSixteenBit() {
        val bytes = AudioDecoding.pcm16(floatArrayOf(0f, 1f, -1f))
        assertEquals(listOf<Byte>(0, 0, -1, 127, 1, -128), bytes.toList())
    }
}
