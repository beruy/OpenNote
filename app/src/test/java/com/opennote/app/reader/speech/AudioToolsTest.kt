package com.opennote.app.reader.speech

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AudioToolsTest {
    private val rate = 24000

    private fun tone(seconds: Float) = FloatArray((rate * seconds).toInt()) { 0.5f * sin(2 * PI * 220 * it / rate).toFloat() }
    private fun silence(seconds: Float) = FloatArray((rate * seconds).toInt())

    @Test
    fun shortensLongPausesOnlyAndKeepsTheWords() {
        val long = tone(0.5f) + silence(0.8f) + tone(0.5f) + silence(0.15f) + tone(0.4f)
        val out = AudioTools.shortenPauses(long, rate)
        // The 0.8 s pause becomes 0.22 s; the 0.15 s one stays.
        assertEquals((1.4f + 0.22f + 0.15f) * rate, out.size.toFloat(), rate * 0.011f)
        // Nothing to shorten: the same samples come back.
        val short = tone(0.3f) + silence(0.2f) + tone(0.3f)
        assertEquals(short.size, AudioTools.shortenPauses(short, rate).size)
        // Silence at the very start or end is left to trimAndFade.
        val edges = silence(0.6f) + tone(0.3f) + silence(0.6f)
        assertEquals(edges.size, AudioTools.shortenPauses(edges, rate).size)
    }
}
