package com.opennote.app

import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class AudioPlaybackTest {
    @Test fun localPlaybackSupportsPauseSeekSpeedAndCleanup() {
        val samples = 22050
        val wav = ByteBuffer.allocate(44+samples*2).order(ByteOrder.LITTLE_ENDIAN)
        wav.put("RIFF".toByteArray()).putInt(36+samples*2).put("WAVEfmt ".toByteArray())
        wav.putInt(16).putShort(1).putShort(1).putInt(22050).putInt(44100).putShort(2).putShort(16)
        wav.put("data".toByteArray()).putInt(samples*2)
        repeat(samples) { wav.putShort((kotlin.math.sin(it*2*Math.PI*440/22050)*1000).toInt().toShort()) }
        val audio = AudioNotes(InstrumentationRegistry.getInstrumentation().targetContext)
        try {
            audio.play(Ink(objectPoints(0.1f,0.1f,0.8f,0.2f),0,24f,InkTool.AUDIO,
                image = Base64.encodeToString(wav.array(),Base64.NO_WRAP))) {}
            assertTrue(audio.duration >= 900)
            audio.pausePlayback(true)
            audio.seek(500)
            audio.speed(1.5f)
            audio.pausePlayback(true)
            assertTrue(audio.position in 0..audio.duration)
            audio.seek(Int.MAX_VALUE)
        } finally { audio.close() }
        assertEquals(0,audio.duration)
        assertEquals(0,audio.position)
    }
}
