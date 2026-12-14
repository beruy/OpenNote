package com.opennote.app.reader.speech

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Cleans one synthesized sentence: cuts the quiet start, cuts the breath or hiss that neural
 * voices often leave after the last word, and fades the end out so the cut is not heard.
 */
object AudioTools {
    fun trimAndFade(samples: FloatArray, sampleRate: Int): FloatArray {
        if (samples.isEmpty()) return samples
        val frame = max(1, sampleRate / 100) // 10 ms
        val frames = samples.size / frame
        if (frames < 3) return samples
        val rms = FloatArray(frames) { f ->
            var sum = 0.0
            for (i in f * frame until (f + 1) * frame) sum += samples[i] * samples[i]
            sqrt(sum / frame).toFloat()
        }
        val peak = rms.maxOrNull() ?: 0f
        if (peak <= 0f) return FloatArray(0)
        // Speech frames are well above the tail noise; the breath/hiss after the last word is
        // typically 20-30 dB below the speech peak.
        val threshold = peak * 0.08f
        val first = rms.indexOfFirst { it > threshold }.coerceAtLeast(0)
        val last = rms.indexOfLast { it > threshold }.coerceAtLeast(first)
        val startSample = max(0, (first - 3) * frame)            // keep 30 ms before the first word
        val endSample = min(samples.size, (last + 1 + 6) * frame) // and 60 ms after the last one
        val out = samples.copyOfRange(startSample, endSample)
        val fade = min(out.size, sampleRate * 40 / 1000)          // 40 ms fade-out
        for (i in 0 until fade) {
            val index = out.size - fade + i
            out[index] *= 1f - (i + 1).toFloat() / fade
        }
        val fadeIn = min(out.size, sampleRate * 5 / 1000)         // 5 ms fade-in against clicks
        for (i in 0 until fadeIn) out[i] *= (i + 1).toFloat() / fadeIn
        return out
    }

    /**
     * Shortens pauses inside a sentence (at commas) that are longer than [maxPauseMs] down to that
     * length, keeping their beginning and end so that the words around them are not touched.
     * Quiet means 34 dB below the loudest 10 ms of the sentence.
     */
    fun shortenPauses(samples: FloatArray, sampleRate: Int, maxPauseMs: Int = 220): FloatArray {
        val frame = max(1, sampleRate / 100) // 10 ms
        val frames = samples.size / frame
        if (frames < 3) return samples
        val rms = FloatArray(frames) { f ->
            var sum = 0.0
            for (i in f * frame until (f + 1) * frame) sum += samples[i] * samples[i]
            sqrt(sum / frame).toFloat()
        }
        val peak = rms.maxOrNull() ?: return samples
        if (peak <= 0f) return samples
        val quiet = BooleanArray(frames) { rms[it] < peak * 0.02f }
        val keep = maxPauseMs / 10
        // Frame ranges to drop: the middle of each quiet run longer than `keep`, not at either end.
        val drops = ArrayList<IntRange>()
        var f = 0
        while (f < frames) {
            if (!quiet[f]) { f++; continue }
            val start = f
            while (f < frames && quiet[f]) f++
            val length = f - start
            if (start > 0 && f < frames && length > keep) {
                val from = start + keep / 2
                drops += from until from + (length - keep)
            }
        }
        if (drops.isEmpty()) return samples
        val out = FloatArray(samples.size - drops.sumOf { it.count() } * frame)
        var read = 0
        var write = 0
        val joins = ArrayList<Int>()
        for (drop in drops) {
            val until = drop.first * frame
            samples.copyInto(out, write, read, until)
            write += until - read
            joins += write
            read = (drop.last + 1) * frame
        }
        samples.copyInto(out, write, read, samples.size)
        // Fade the near-silence to zero on both sides of each join, so the cut makes no click.
        val ramp = max(1, sampleRate / 400) // 2.5 ms
        for (join in joins) {
            for (i in 0 until ramp) {
                val gain = i.toFloat() / ramp
                if (join - 1 - i >= 0) out[join - 1 - i] *= gain
                if (join + i < out.size) out[join + i] *= gain
            }
        }
        return out
    }
}
