package com.opennote.app.reader.speech

import com.opennote.app.reader.core.Json
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A speech server of the user's own (the OpenReader TTS notebook in Google Colab, running
 * Chatterbox on a GPU). The notebook writes its current address and access key to
 * [INFO_FILE] in the user's Google Drive, where the app finds it.
 */
class TtsServerInfo(val url: String, val token: String)

object TtsServer {
    /** Written by the notebook at MyDrive/OpenReader/tts-server.json. */
    const val INFO_FILE = "tts-server.json"

    /** A fixed server (Modal) entered in the settings, kept in the encrypted secret store. */
    const val URL_SECRET = "tts-server-url"
    const val KEY_SECRET = "tts-server-key"

    /** The server entered in the settings, if both its address and key are there. */
    fun manual(url: String?, key: String?): TtsServerInfo? {
        val address = url?.trim()?.trimEnd('/')?.takeIf { it.startsWith("https://") } ?: return null
        val token = key?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return TtsServerInfo(address, token)
    }

    fun parseInfo(json: String): TtsServerInfo? {
        val values = runCatching { Json.obj(json) }.getOrNull() ?: return null
        val url = (values["url"] as? String)?.trim()?.trimEnd('/')?.takeIf { it.startsWith("https://") } ?: return null
        val token = (values["token"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        return TtsServerInfo(url, token)
    }

    fun requestBody(text: String): String = "{\"text\":${Json.quote(text)}}"

    /** Decodes a WAV file (16-bit PCM or 32-bit float, any number of channels, mixed to mono). */
    fun decodeWav(bytes: ByteArray): Pair<FloatArray, Int> {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(bytes.size >= 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" && String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE") {
            "not a WAV file"
        }
        var format = 0
        var channels = 0
        var rate = 0
        var bits = 0
        var position = 12
        while (position + 8 <= bytes.size) {
            val id = String(bytes, position, 4, Charsets.US_ASCII)
            val size = buffer.getInt(position + 4)
            val start = position + 8
            val length = if (size < 0 || start + size > bytes.size) bytes.size - start else size
            when (id) {
                "fmt " -> {
                    format = buffer.getShort(start).toInt() and 0xffff
                    channels = buffer.getShort(start + 2).toInt()
                    rate = buffer.getInt(start + 4)
                    bits = buffer.getShort(start + 14).toInt()
                    // WAVE_FORMAT_EXTENSIBLE: the real format is in the sub-format GUID.
                    if (format == 0xFFFE && length >= 26) format = buffer.getShort(start + 24).toInt() and 0xffff
                }
                "data" -> {
                    require(channels > 0 && rate > 0) { "WAV without format" }
                    val samples = when {
                        format == 1 && bits == 16 -> {
                            val frames = length / (2 * channels)
                            FloatArray(frames) { f ->
                                var sum = 0f
                                for (c in 0 until channels) sum += buffer.getShort(start + (f * channels + c) * 2) / 32768f
                                sum / channels
                            }
                        }
                        format == 3 && bits == 32 -> {
                            val frames = length / (4 * channels)
                            FloatArray(frames) { f ->
                                var sum = 0f
                                for (c in 0 until channels) sum += buffer.getFloat(start + (f * channels + c) * 4)
                                sum / channels
                            }
                        }
                        else -> throw IllegalArgumentException("unsupported WAV format $format/$bits bits")
                    }
                    return samples to rate
                }
            }
            position = start + length + (length and 1)
        }
        throw IllegalArgumentException("WAV without data")
    }
}
