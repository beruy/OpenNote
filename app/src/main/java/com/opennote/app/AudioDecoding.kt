package com.opennote.app

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder

/** Turns a recording into what speech recognizers read: 16 kHz mono samples from -1 to 1. */
internal object AudioDecoding {
    /** Longest recording read for transcription; longer ones need too much memory and time on the device. */
    const val MAX_SECONDS = 30 * 60

    fun samples(file: File, targetRate: Int = WhisperFeatures.SAMPLE_RATE): FloatArray {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalArgumentException("This file has no audio.")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val codec = MediaCodec.createDecoderByType(mime)
            val output = FloatList()
            var resampler: Resampler? = null
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                while (!outputDone) {
                    if (!inputDone) {
                        val index = codec.dequeueInputBuffer(10_000)
                        if (index >= 0) {
                            val buffer = requireNotNull(codec.getInputBuffer(index))
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val index = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> codec.outputFormat.let {
                            rate = it.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = it.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        index >= 0 -> {
                            val buffer = requireNotNull(codec.getOutputBuffer(index)).order(ByteOrder.LITTLE_ENDIAN)
                            buffer.position(info.offset); buffer.limit(info.offset + info.size)
                            val pcm = buffer.asShortBuffer()
                            val frames = pcm.remaining() / channels.coerceAtLeast(1)
                            val converter = resampler?.takeIf { it.from == rate } ?: Resampler(rate, targetRate, output).also { resampler = it }
                            for (f in 0 until frames) {
                                var sum = 0f
                                for (c in 0 until channels) sum += pcm.get(f * channels + c) / 32768f
                                converter.add(sum / channels)
                            }
                            require(output.size <= MAX_SECONDS.toLong() * targetRate) { "Recordings up to 30 minutes can be transcribed." }
                            codec.releaseOutputBuffer(index, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
            } finally { runCatching { codec.stop() }; codec.release() }
            require(output.size > 0) { "The recording is empty." }
            return output.toArray()
        } finally { extractor.release() }
    }

    /** Linear-interpolation resampling; speech recognizers are not sensitive to the small loss. */
    fun resample(input: FloatArray, from: Int, to: Int): FloatArray {
        if (from == to || input.isEmpty()) return input
        val length = (input.size.toLong() * to / from).toInt().coerceAtLeast(1)
        val ratio = from.toDouble() / to
        return FloatArray(length) { i ->
            val position = i * ratio
            val left = position.toInt().coerceAtMost(input.lastIndex)
            val right = (left + 1).coerceAtMost(input.lastIndex)
            val t = (position - left).toFloat()
            input[left] * (1 - t) + input[right] * t
        }
    }

    /** 16-bit little-endian PCM, as Android's speech recognizer reads from a file. */
    fun pcm16(samples: FloatArray): ByteArray {
        val bytes = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val value = (samples[i].coerceIn(-1f, 1f) * 32767).toInt()
            bytes[2 * i] = value.toByte(); bytes[2 * i + 1] = (value shr 8).toByte()
        }
        return bytes
    }

    /** Linear-interpolation resampling while decoding, so the original-rate audio is never held in memory. */
    internal class Resampler(val from: Int, private val to: Int, private val output: FloatList) {
        private val step = from.toDouble() / to
        private var position = 0.0
        private var index = -1L
        private var previous = 0f
        fun add(sample: Float) {
            index++
            if (index == 0L) { previous = sample; return }
            // Emit every output instant that lies between the previous input sample and this one.
            while (position <= index) {
                val t = (position - (index - 1)).toFloat()
                output.add(previous * (1 - t) + sample * t)
                position += step
            }
            previous = sample
        }
    }

    internal class FloatList {
        private var values = FloatArray(1 shl 16)
        var size = 0; private set
        fun add(value: Float) {
            if (size == values.size) values = values.copyOf(values.size * 2)
            values[size++] = value
        }
        fun toArray(): FloatArray = values.copyOf(size)
    }
}
