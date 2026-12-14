package com.opennote.app.reader.speech

import com.opennote.app.reader.core.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class TtsServerTest {
    private fun wav(format: Int, channels: Int, rate: Int, bits: Int, data: ByteArray): ByteArray {
        val b = ByteBuffer.allocate(44 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(format.toShort()).putShort(channels.toShort()).putInt(rate)
            .putInt(rate * channels * bits / 8).putShort((channels * bits / 8).toShort()).putShort(bits.toShort())
        b.put("data".toByteArray()).putInt(data.size).put(data)
        return b.array()
    }

    @Test
    fun readsTheServerAddressFromDrive() {
        val info = TtsServer.parseInfo("""{"url": "https://abc-def.trycloudflare.com/", "token": "s3cret", "model": "chatterbox"}""")!!
        assertEquals("https://abc-def.trycloudflare.com", info.url)
        assertEquals("s3cret", info.token)
        assertEquals(null, TtsServer.parseInfo("""{"url": "http://insecure.example", "token": "x"}"""))
        assertEquals(null, TtsServer.parseInfo("""{"url": null, "token": "x"}"""))
        assertEquals(null, TtsServer.parseInfo("not json"))
        assertEquals("He said \"3 eV\"\n", Json.obj(TtsServer.requestBody("He said \"3 eV\"\n"))["text"])
    }

    @Test
    fun decodesPcmAndFloatWav() {
        val pcm = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(16384).putShort(0).putShort(-32768).putShort(-32768).array() // two stereo frames
        val (stereo, rate) = TtsServer.decodeWav(wav(1, 2, 24000, 16, pcm))
        assertEquals(24000, rate)
        assertEquals(2, stereo.size)
        assertEquals(0.25f, stereo[0], 1e-4f)
        assertEquals(-1f, stereo[1], 1e-4f)

        val floats = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putFloat(0.5f).putFloat(-0.25f).putFloat(0f).array()
        val (mono, rate2) = TtsServer.decodeWav(wav(3, 1, 22050, 32, floats))
        assertEquals(22050, rate2)
        assertEquals(listOf(0.5f, -0.25f, 0f), mono.toList())
        assertTrue(runCatching { TtsServer.decodeWav("hello".toByteArray()) }.isFailure)
    }

    @Test
    fun manualServerNeedsHttpsAddressAndKey() {
        val info = TtsServer.manual(" https://me--openreader-tts-speech-web.modal.run/ ", " k ")!!
        assertEquals("https://me--openreader-tts-speech-web.modal.run", info.url)
        assertEquals("k", info.token)
        assertNull(TtsServer.manual("http://example.com", "k"))
        assertNull(TtsServer.manual("https://example.com", " "))
        assertNull(TtsServer.manual(null, "k"))
    }
}
