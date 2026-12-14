package com.opennote.app.reader.speech

import com.opennote.app.reader.core.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

class CloudVoiceTest {
    private fun wav(samples: ShortArray, rate: Int = 24000): ByteArray {
        val data = samples.size * 2
        val buffer = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
        buffer.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        buffer.put("data".toByteArray()).putInt(data)
        samples.forEach { buffer.putShort(it) }
        return buffer.array()
    }

    @Test
    fun buildsTheRequestForEachModel() {
        val mimo = CloudVoice.model("mimo")
        val body = Json.obj(CloudVoice.requestBody(mimo, CloudVoice.voice(mimo, "Dean"), "Say \"hi\"."))
        assertEquals("XiaomiMiMo/MiMo-V2.5-tts", body["model"])
        assertEquals("Say \"hi\".", body["input"])
        assertEquals("Dean", body["voice"])
        assertEquals("wav", body["response_format"])

        val turbo = CloudVoice.model("chatterbox-turbo")
        assertNull(CloudVoice.voice(turbo, "Dean"))
        assertTrue("voice" !in Json.obj(CloudVoice.requestBody(turbo, null, "x")))
        // An unknown model or voice falls back to the first one.
        assertEquals("mimo", CloudVoice.model("gone").id)
        assertEquals("Mia", CloudVoice.voice(mimo, "Alloy"))
    }

    @Test
    fun decodesRawAndJsonReplies() {
        val bytes = wav(shortArrayOf(0, 16384, -16384))
        val (raw, rate) = CloudVoice.decodeReply("audio/wav", bytes)
        assertEquals(24000, rate)
        assertEquals(3, raw.size)
        assertEquals(0.5f, raw[1], 1e-4f)

        val encoded = Base64.getEncoder().encodeToString(bytes)
        val (fromJson, _) = CloudVoice.decodeReply("application/json", "{\"audio\":\"data:audio/wav;base64,$encoded\"}".toByteArray())
        assertEquals(-0.5f, fromJson[2], 1e-4f)
        // A JSON body is recognised even when the content type does not say so.
        assertEquals(3, CloudVoice.decodeReply(null, "{\"audio\":\"$encoded\"}".toByteArray()).first.size)
    }

    @Test
    fun pricesABook() {
        assertEquals(0.824, CloudVoice.cost(CloudVoice.model("chatterbox-turbo"), 824_000), 1e-9)
        assertEquals(0.0, CloudVoice.cost(CloudVoice.model("mimo"), 824_000), 1e-9)
    }
}
