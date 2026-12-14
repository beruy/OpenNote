package com.opennote.app.reader.speech

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodes the model's WAV reference and supplies mono audio at the encoder's 24 kHz, at most
 * 10 seconds long (as upstream Chatterbox crops it; a longer prompt also uses up positions).
 */
internal fun nanoReferenceAudio(bytes: ByteArray): FloatArray = decodeReference(bytes).let { audio ->
    if (audio.size > MAX_REFERENCE_SAMPLES) audio.copyOf(MAX_REFERENCE_SAMPLES) else audio
}

private const val MAX_REFERENCE_SAMPLES = 24_000 * 10

private fun decodeReference(bytes: ByteArray): FloatArray {
    val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    fun tag(offset: Int) = String(bytes, offset, 4, Charsets.US_ASCII)
    require(bytes.size >= 44 && tag(0) == "RIFF" && tag(8) == "WAVE") { "Invalid reference WAV" }
    var mode = 0
    var rate = 0
    var channels = 0
    var bits = 0
    var pos = 12
    while (pos <= bytes.size - 8) {
        val length = buf.getInt(pos + 4)
        val start = pos + 8
        require(length in 0..(bytes.size - start)) { "Truncated reference WAV" }
        when (tag(pos)) {
            "fmt " -> {
                require(length >= 16)
                mode = buf.getShort(start).toInt() and 65535
                if (mode == 65534 && length >= 40) mode = buf.getShort(start + 24).toInt()
                channels = buf.getShort(start + 2).toInt()
                rate = buf.getInt(start + 4)
                bits = buf.getShort(start + 14).toInt()
            }
            "data" -> {
                require(channels > 0 && rate > 0 && (mode == 1 && bits in listOf(16, 24, 32) || mode == 3 && bits == 32))
                val samples = FloatArray(length / (channels * (bits / 8)))
                require(samples.isNotEmpty())
                buf.position(start)
                for (i in samples.indices) {
                    var sum = 0f
                    repeat(channels) {
                        sum += when {
                            mode == 3 -> buf.float
                            bits == 16 -> buf.short / 32768f
                            bits == 24 -> ((buf.get().toInt() and 255) or ((buf.get().toInt() and 255) shl 8) or (buf.get().toInt() shl 16)) / 8388608f
                            else -> buf.int / 2147483648f
                        }
                    }
                    samples[i] = sum / channels
                }
                if (rate == 24000) return samples
                return FloatArray((samples.size.toLong() * 24000 / rate).toInt()) { i ->
                    val at = i.toDouble() * rate / 24000
                    val left = at.toInt()
                    samples[left] + (samples[(left + 1).coerceAtMost(samples.lastIndex)] - samples[left]) * (at - left).toFloat()
                }
            }
        }
        pos = start + length + length % 2
    }
    error("Reference WAV has no audio")
}
