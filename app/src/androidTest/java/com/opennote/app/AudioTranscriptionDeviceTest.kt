package com.opennote.app

import android.content.ContextWrapper
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AudioTranscriptionDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val audio = transcriptionAudio("lecture.wav",byteArrayOf(1,2,3,4))
    private class Response(private val status: Int,private val response: String): HttpURLConnection(URL("https://api.openai.com/v1/audio/transcriptions")) {
        val sent = ByteArrayOutputStream()
        var closed = false
        override fun connect() {}
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
        override fun getOutputStream() = sent
        override fun getInputStream() = response.toByteArray().inputStream()
        override fun getResponseCode() = status
    }

    @Test fun authenticatedMultipartTransportParsesTranscriptAndReportsApiFailures() {
        val connection = Response(200,"""{"text":"Neurons transmit signals. Türkçe içerik.","languages":[{"code":"en"}]}""")
        val text = transcribeAudio(audio,"fixture-key") { url ->
            assertEquals("https://api.openai.com/v1/audio/transcriptions",url.toString());connection
        }
        assertEquals("Neurons transmit signals. Türkçe içerik.",text)
        assertEquals("Bearer fixture-key",connection.getRequestProperty("Authorization"))
        assertFalse(connection.instanceFollowRedirects)
        assertTrue(connection.sent.toString("UTF-8").contains("gpt-4o-transcribe"))
        assertTrue(connection.closed)
        val limit = Response(429,"not used")
        val error = assertThrows(IllegalArgumentException::class.java) { transcribeAudio(audio,"fixture-key") { limit } }
        assertTrue(error.message!!.contains("usage or rate"));assertTrue(limit.closed)
        assertThrows(IllegalArgumentException::class.java) { transcribeAudio(audio,"fixture-key") { Response(200,"""{"text":""}""") } }
    }

    @Test fun speechCredentialUsesSeparateEncryptedNoBackupStorage() {
        val directory = File(context.cacheDir,"speech-credentials-${java.util.UUID.randomUUID()}").also { it.mkdirs() }
        val isolated = object: ContextWrapper(context) { override fun getNoBackupFilesDir() = directory }
        val credential = ClaudeCredentialStore(isolated,"speech-test")
        try {
            credential.write("fixture-speech-secret")
            assertEquals("fixture-speech-secret",credential.read())
            assertFalse(File(directory,"speech-test-credential").readBytes().toString(Charsets.ISO_8859_1).contains("fixture-speech-secret"))
            assertFalse(File(directory,"claude-credential").exists())
            credential.write("");assertEquals("",credential.read())
        } finally { directory.deleteRecursively() }
    }
}
