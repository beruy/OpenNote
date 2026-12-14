package com.opennote.app.reader.speech

import com.opennote.app.reader.core.ReaderSettings
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.ByteBuffer
import java.nio.ByteOrder

class NanoInputTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun bytePairMergesRespectSpacesAndUtf8() {
        val tokenizer = NanoTokenizer("""{"model":{"vocab":{"ab":7,"Ġ":8,"Ã":9,"©":10},"merges":[["a","b"]]}}""")
        assertArrayEquals(longArrayOf(7, 7, 8, 9, 10), tokenizer.encode("abab é"))
    }

    @Test fun stereoReferenceIsMixedAndResampled() {
        val wav = ByteBuffer.allocate(52).order(ByteOrder.LITTLE_ENDIAN)
        wav.put("RIFF".toByteArray()).putInt(44).put("WAVEfmt ".toByteArray()).putInt(16)
        wav.putShort(1).putShort(2).putInt(12000).putInt(48000).putShort(4).putShort(16)
        wav.put("data".toByteArray()).putInt(8).putShort(0).putShort(0).putShort(16384).putShort(0)
        assertArrayEquals(floatArrayOf(0f, 0.125f, 0.25f, 0.25f), nanoReferenceAudio(wav.array()), 0.00001f)
    }

    @Test fun selectedModelSurvivesRestart() {
        ReaderSettings(speechEngine = "chatterbox").save(temp.root)
        assertEquals("chatterbox", ReaderSettings.load(temp.root).speechEngine)
    }

    @Test fun longSentenceIsReadInShortPassagesWithAllItsModelAudioInOrder() {
        val text = List(8) { "the samples from the previous experiment" }.joinToString(", ") + "."
        val normalizer = SpeechNormalizer()
        val pdf = SpeechUnits.fromPage(0, text, normalizer, NANO_PASSAGE_LENGTH)
        val epub = SpeechUnits.fromBlocks(listOf(0 to text), emptySet(), normalizer, NANO_PASSAGE_LENGTH)
        assertEquals(pdf.map { it.spoken }, epub.map { it.spoken })
        assertTrue(pdf.size > 1 && pdf.all { it.end - it.start <= NANO_PASSAGE_LENGTH })
        assertEquals(text, pdf.joinToString(" ") { text.substring(it.start, it.end) })

        // Text longer than the model takes at once (normalizing can lengthen a passage) is still
        // synthesized in pieces and joined in order.
        val spoken = normalizer.normalize(text)
        val inputs = mutableListOf<String>()
        val samples = prepareNanoSamples(spoken) { part ->
            inputs.add(part)
            floatArrayOf(inputs.size.toFloat(), -1f)
        }
        assertTrue(inputs.size > 1)
        assertEquals(spoken, inputs.joinToString(" "))
        // The pieces in order, with a short silence between them.
        val expected = inputs.indices.flatMap { i ->
            (if (i > 0) List(NANO_PIECE_GAP) { 0f } else emptyList()) + listOf((i + 1).toFloat(), -1f)
        }
        assertArrayEquals(expected.toFloatArray(), samples, 0f)
    }
}
