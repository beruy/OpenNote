package com.opennote.app.reader.android

import com.opennote.app.reader.core.Strings
import com.opennote.app.reader.speech.AudioTools
import com.opennote.app.reader.speech.CloudModel
import com.opennote.app.reader.speech.CloudVoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI

/** Reads each sentence with a DeepInfra speech model (MiMo or Chatterbox Turbo) and the user's key. */
internal class CloudVoiceOutput(
    private val key: String,
    private val model: CloudModel,
    private val voice: String?,
    rate: Float,
) : PcmOutput(rate) {
    override suspend fun prepare(text: String): Any {
        if (text.none { it.isLetterOrDigit() }) return Audio(FloatArray(0), 24000)
        val (samples, rate) = try {
            synthesize(text)
        } catch (e: Busy) {
            // The model had no free capacity: wait a little and ask once more.
            delay(2_000)
            synthesize(text)
        } catch (e: SocketTimeoutException) {
            // A slow answer or a dropped connection (mobile data, Wi-Fi changing): ask once more.
            delay(1_000)
            synthesize(text)
        }
        return Audio(AudioTools.trimAndFade(samples, rate), rate)
    }

    private class Busy(message: String) : IOException(message)

    private class NotFound : IOException()

    private var url = CloudVoice.URLS.first()

    private suspend fun synthesize(text: String): Pair<FloatArray, Int> = try {
        synthesize(url, text)
    } catch (e: NotFound) {
        url = CloudVoice.URLS.last()
        synthesize(url, text)
    }

    private suspend fun synthesize(address: String, text: String): Pair<FloatArray, Int> = withContext(Dispatchers.IO) {
        val connection = URI(address).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 90_000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer $key")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { it.write(CloudVoice.requestBody(model, voice, text).toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            if (status != 200) {
                val detail = runCatching { connection.errorStream?.use { String(it.readBytes()).take(200) } }.getOrNull().orEmpty()
                when (status) {
                    401, 403 -> throw IOException(Strings.cloudKeyRejected)
                    429 -> throw Busy("${Strings.cloudFailed} (HTTP 429)")
                    404 -> if (address != CloudVoice.URLS.last()) throw NotFound() else throw IOException("${Strings.cloudFailed} (HTTP 404) $detail".trim())
                    else -> throw IOException("${Strings.cloudFailed} (HTTP $status) $detail".trim())
                }
            }
            val bytes = connection.inputStream.use { it.readBytes() }
            runCatching { CloudVoice.decodeReply(connection.contentType, bytes) }
                .getOrElse { throw IOException("${Strings.cloudFailed}: ${it.message}") }
        } finally {
            connection.disconnect()
        }
    }
}
