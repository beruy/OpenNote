package com.opennote.app

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin

/**
 * Whisper's audio front end, as in OpenAI's reference code: 16 kHz mono samples, 30-second windows,
 * a 400-point periodic Hann STFT with a 160-sample hop, an 80-band Slaney mel filter bank and
 * log10 compression clamped to 8 below the window's loudest value, scaled to about -1..1.
 */
internal object WhisperFeatures {
    const val SAMPLE_RATE = 16_000
    const val WINDOW_SECONDS = 30
    const val WINDOW_SAMPLES = SAMPLE_RATE * WINDOW_SECONDS
    const val MELS = 80
    const val FRAMES = 3000
    private const val FFT = 400
    private const val HOP = 160
    private const val BINS = FFT / 2 + 1

    private val window = FloatArray(FFT) { (0.5 - 0.5 * cos(2 * PI * it / FFT)).toFloat() }
    private val cosines = Array(BINS) { k -> FloatArray(FFT) { n -> cos(2 * PI * k * n / FFT).toFloat() } }
    private val sines = Array(BINS) { k -> FloatArray(FFT) { n -> sin(2 * PI * k * n / FFT).toFloat() } }
    val filters: Array<FloatArray> by lazy { melFilters() }

    /** Slaney-style mel scale (librosa's default): linear below 1 kHz, logarithmic above. */
    fun hzToMel(hz: Double): Double {
        val step = 200.0 / 3
        val minLogMel = 1000.0 / step
        val logStep = ln(6.4) / 27
        return if (hz < 1000) hz / step else minLogMel + ln(hz / 1000) / logStep
    }

    fun melToHz(mel: Double): Double {
        val step = 200.0 / 3
        val minLogMel = 1000.0 / step
        val logStep = ln(6.4) / 27
        return if (mel < minLogMel) mel * step else 1000 * kotlin.math.exp(logStep * (mel - minLogMel))
    }

    /** librosa.filters.mel(sr=16000, n_fft=400, n_mels=80, norm="slaney"). */
    private fun melFilters(): Array<FloatArray> {
        val low = hzToMel(0.0); val high = hzToMel(SAMPLE_RATE / 2.0)
        val points = DoubleArray(MELS + 2) { melToHz(low + (high - low) * it / (MELS + 1)) }
        val frequencies = DoubleArray(BINS) { it * SAMPLE_RATE / 2.0 / (BINS - 1) }
        return Array(MELS) { m ->
            val area = 2.0 / (points[m + 2] - points[m])
            FloatArray(BINS) { k ->
                val rising = (frequencies[k] - points[m]) / (points[m + 1] - points[m])
                val falling = (points[m + 2] - frequencies[k]) / (points[m + 2] - points[m + 1])
                (max(0.0, minOf(rising, falling)) * area).toFloat()
            }
        }
    }

    /** Log-mel features of one window ([MELS] x [FRAMES], row major); shorter audio is padded with silence. */
    fun logMel(samples: FloatArray, start: Int = 0): FloatArray {
        val audio = FloatArray(WINDOW_SAMPLES)
        val count = (samples.size - start).coerceIn(0, WINDOW_SAMPLES)
        System.arraycopy(samples, start, audio, 0, count)
        // Centre each frame: reflect-pad half a window on both sides, as torch.stft(center=True) does.
        val pad = FFT / 2
        fun sample(i: Int): Float {
            var j = i - pad
            if (j < 0) j = -j
            if (j >= WINDOW_SAMPLES) j = 2 * (WINDOW_SAMPLES - 1) - j
            return audio[j]
        }
        val mel = FloatArray(MELS * FRAMES)
        val frame = FloatArray(FFT)
        val power = FloatArray(BINS)
        for (t in 0 until FRAMES) {
            val origin = t * HOP
            for (n in 0 until FFT) frame[n] = sample(origin + n) * window[n]
            for (k in 0 until BINS) {
                val c = cosines[k]; val s = sines[k]
                var re = 0f; var im = 0f
                for (n in 0 until FFT) { re += frame[n] * c[n]; im -= frame[n] * s[n] }
                power[k] = re * re + im * im
            }
            for (m in 0 until MELS) {
                val weights = filters[m]
                var sum = 0f
                for (k in 0 until BINS) sum += weights[k] * power[k]
                mel[m * FRAMES + t] = log10(max(sum, 1e-10f))
            }
        }
        val ceiling = mel.max() - 8f
        for (i in mel.indices) mel[i] = (max(mel[i], ceiling) + 4f) / 4f
        return mel
    }

    /** How many 30-second windows [sampleCount] samples need. */
    fun windows(sampleCount: Int): Int = maxOf(1, (sampleCount + WINDOW_SAMPLES - 1) / WINDOW_SAMPLES)
}

/** Whisper's special tokens (multilingual models) and the ones generation never emits. */
internal object WhisperTokens {
    const val END = 50257
    const val START = 50258
    const val ENGLISH = 50259
    const val TURKISH = 50268
    const val TRANSCRIBE = 50359
    const val NO_TIMESTAMPS = 50363
    /** generation_config.json: symbols and markers Whisper should never write. */
    val SUPPRESS = intArrayOf(1, 2, 7, 8, 9, 10, 14, 25, 26, 27, 28, 29, 31, 58, 59, 60, 61, 62, 63, 90, 91, 92, 93, 359, 503,
        522, 542, 873, 893, 902, 918, 922, 931, 1350, 1853, 1982, 2460, 2627, 3246, 3253, 3268, 3536, 3846, 3961, 4183, 4667,
        6585, 6647, 7273, 9061, 9383, 10428, 10929, 11938, 12033, 12331, 12562, 13793, 14157, 14635, 15265, 15618, 16553,
        16604, 18362, 18956, 20075, 21675, 22520, 26130, 26161, 26435, 28279, 29464, 31650, 32302, 32470, 36865, 42863,
        47425, 49870, 50254)
    /** Not allowed as the first word: a lone space or the end. */
    val BEGIN_SUPPRESS = intArrayOf(220, END)

    fun prompt(language: Int) = longArrayOf(START.toLong(), language.toLong(), TRANSCRIBE.toLong(), NO_TIMESTAMPS.toLong())

    /** The best allowed token in [logits] (one step): text tokens and the end, nothing special. */
    fun choose(logits: FloatArray, first: Boolean): Int {
        var best = -1
        var bestValue = Float.NEGATIVE_INFINITY
        val banned = HashSet<Int>(SUPPRESS.size + 2).apply { SUPPRESS.forEach(::add); if (first) BEGIN_SUPPRESS.forEach(::add) }
        val limit = minOf(logits.size, END + 1)
        for (id in 0 until limit) {
            if (id in banned) continue
            if (logits[id] > bestValue) { bestValue = logits[id]; best = id }
        }
        return best
    }

    /** Stops runaway loops: the same token many times, or the same short phrase over and over. */
    fun looping(tokens: List<Int>): Boolean {
        if (tokens.size >= 8 && tokens.takeLast(8).toSet().size == 1) return true
        for (length in 2..8) {
            val needed = length * 4
            if (tokens.size < needed) break
            val tail = tokens.takeLast(needed)
            if ((1 until 4).all { r -> tail.subList(r * length, (r + 1) * length) == tail.subList(0, length) }) return true
        }
        return false
    }
}

/** GPT-2 byte-level BPE decoding, as Whisper's tokenizer uses: each piece's characters stand for bytes. */
internal object ByteLevelDecoder {
    private val bytesForChars: Map<Char, Int> by lazy {
        val bytes = ((33..126) + (161..172) + (174..255)).toMutableList()
        val chars = bytes.toMutableList()
        var extra = 0
        for (b in 0..255) if (b !in bytes) { bytes += b; chars += 256 + extra; extra++ }
        bytes.indices.associate { chars[it].toChar() to bytes[it] }
    }

    fun decode(ids: List<Int>, pieces: Array<String?>): String {
        val out = java.io.ByteArrayOutputStream()
        for (id in ids) {
            if (id >= WhisperTokens.END) continue
            val piece = pieces.getOrNull(id) ?: continue
            for (ch in piece) out.write(bytesForChars[ch] ?: continue)
        }
        return out.toByteArray().toString(Charsets.UTF_8).replace('�', ' ').trim()
    }

    /** vocab.json (piece -> id) turned around. */
    fun pieces(vocab: org.json.JSONObject): Array<String?> {
        var size = 0
        vocab.keys().forEach { size = maxOf(size, vocab.getInt(it) + 1) }
        val pieces = arrayOfNulls<String>(size)
        vocab.keys().forEach { pieces[vocab.getInt(it)] = it }
        return pieces
    }
}
