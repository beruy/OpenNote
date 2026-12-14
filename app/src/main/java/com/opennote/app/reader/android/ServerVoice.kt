package com.opennote.app.reader.android

import com.opennote.app.reader.core.Strings
import com.opennote.app.reader.speech.AudioTools
import com.opennote.app.reader.speech.TtsServer
import com.opennote.app.reader.speech.TtsServerInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/**
 * Chatterbox on the user's own GPU server (the OpenReader TTS notebook in Colab): each sentence is
 * sent there and the returned WAV is played here. [server] gives the address and key, read again
 * from Google Drive (refresh = true) when the server has moved to a new address.
 */
internal class ServerOutput(
    private val server: suspend (refresh: Boolean) -> TtsServerInfo,
    rate: Float,
) : PcmOutput(rate) {
    override suspend fun prepare(text: String): Any {
        if (text.none { it.isLetterOrDigit() }) return Audio(FloatArray(0), 24000)
        val (samples, rate) = try {
            synthesize(server(false), text)
        } catch (e: IOException) {
            // The notebook was restarted at a new address, or was stopped: look again once.
            synthesize(server(true), text)
        }
        return Audio(AudioTools.trimAndFade(samples, rate), rate)
    }

    private suspend fun synthesize(info: TtsServerInfo, text: String): Pair<FloatArray, Int> = withContext(Dispatchers.IO) {
        val connection = URI("${info.url}/tts").toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 120_000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer ${info.token}")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { it.write(TtsServer.requestBody(text).toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            if (status != 200) {
                val detail = runCatching { connection.errorStream?.use { String(it.readBytes()).take(200) } }.getOrNull().orEmpty()
                throw IOException("${Strings.serverFailed} (HTTP $status) $detail".trim())
            }
            val bytes = connection.inputStream.use { it.readBytes() }
            runCatching { TtsServer.decodeWav(bytes) }.getOrElse { throw IOException("${Strings.serverFailed}: ${it.message}") }
        } finally {
            connection.disconnect()
        }
    }
}
