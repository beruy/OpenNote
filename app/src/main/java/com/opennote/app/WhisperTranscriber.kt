package com.opennote.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.nio.LongBuffer
import org.json.JSONObject

/**
 * On-device speech recognition with OpenAI's Whisper small (MIT licence), the ONNX export by
 * onnx-community, 8-bit quantized. The files are downloaded once, on request, from Hugging Face.
 * Audio is transcribed in 30-second windows; nothing leaves the device.
 */
internal object WhisperTranscriber {
    private const val REVISION = "36050c46d777d46dc4b5f43f6d90574fc38f8732"
    private const val SOURCE = "https://huggingface.co/onnx-community/whisper-small/resolve/$REVISION/"
    /** Files with their approximate size; less than half of it means an error page or a broken download. */
    private val FILES = listOf(
        "onnx/encoder_model_quantized.onnx" to 92_300_000L,
        "onnx/decoder_model_merged_quantized.onnx" to 157_000_000L,
        "vocab.json" to 836_000L)
    const val DOWNLOAD_MB = 250
    /** Tokens per 30-second window; speech rarely needs more than half of Whisper's 448. */
    private const val MAX_TOKENS = 224

    private class Model(val encoder: OrtSession, val decoder: OrtSession, val pieces: Array<String?>)
    private var model: Model? = null

    private fun directory(context: Context) = File(context.filesDir, "whisper-small/${REVISION.take(12)}")
    private fun local(context: Context, name: String) = File(directory(context), name.substringAfterLast('/'))

    fun installed(context: Context): Boolean = FILES.all { (name, size) -> local(context, name).length() >= size / 2 }

    /** Downloads the missing files; [progress] receives the whole percentage done. */
    fun download(context: Context, progress: (Int) -> Unit) {
        directory(context).mkdirs()
        val total = FILES.sumOf { it.second }
        var done = 0L
        var reported = -1
        for ((name, size) in FILES) {
            val target = local(context, name)
            if (target.length() >= size / 2) { done += size; continue }
            val partial = File(target.path + ".part")
            val connection = URL(SOURCE + name).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 20_000
                connection.readTimeout = 60_000
                if (connection.responseCode !in 200..299) throw IOException("The speech model download failed (HTTP ${connection.responseCode})")
                connection.inputStream.use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (Thread.currentThread().isInterrupted) throw IOException("Download cancelled")
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            done += count
                            val percent = (done * 100 / total).toInt().coerceIn(0, 99)
                            if (percent != reported) { reported = percent; progress(percent) }
                        }
                    }
                }
            } finally { connection.disconnect() }
            if (partial.length() < size / 2) { partial.delete(); throw IOException("The speech model download was incomplete. Please try again.") }
            if (!partial.renameTo(target)) throw IOException("Could not save the speech model")
        }
        progress(100)
    }

    /** Frees the downloaded model (about 250 MB). */
    @Synchronized fun remove(context: Context) {
        model?.let { it.encoder.close(); it.decoder.close() }
        model = null
        directory(context).parentFile?.deleteRecursively()
    }

    @Synchronized private fun load(context: Context): Model {
        model?.let { return it }
        require(installed(context)) { "The speech model is not downloaded yet." }
        val environment = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(maxOf(1, minOf(4, Runtime.getRuntime().availableProcessors() - 1)))
        }
        val encoder = environment.createSession(local(context, FILES[0].first).path, options)
        val decoder = environment.createSession(local(context, FILES[1].first).path, options)
        val pieces = ByteLevelDecoder.pieces(JSONObject(local(context, FILES[2].first).readText()))
        return Model(encoder, decoder, pieces).also { model = it }
    }

    /**
     * The words spoken in [samples] (16 kHz mono). [language] is [ReadingLanguage.TURKISH],
     * [ReadingLanguage.ENGLISH], or [ReadingLanguage.AUTO] to let the first window decide.
     * [progress] receives (window done, windows); [cancelled] is checked between steps.
     */
    fun transcribe(context: Context, samples: FloatArray, language: ReadingLanguage,
        progress: (Int, Int) -> Unit = { _, _ -> }, cancelled: () -> Boolean = { false }): String {
        val model = load(context)
        val environment = OrtEnvironment.getEnvironment()
        val windows = WhisperFeatures.windows(samples.size)
        val parts = mutableListOf<String>()
        var languageToken = when (language) {
            ReadingLanguage.TURKISH -> WhisperTokens.TURKISH
            ReadingLanguage.ENGLISH -> WhisperTokens.ENGLISH
            ReadingLanguage.AUTO -> null
        }
        for (window in 0 until windows) {
            if (cancelled()) throw InterruptedException("Transcription cancelled")
            progress(window, windows)
            val start = window * WhisperFeatures.WINDOW_SAMPLES
            // Skip windows that are practically silent; Whisper tends to invent words for them.
            if (quiet(samples, start)) continue
            val features = WhisperFeatures.logMel(samples, start)
            OnnxTensor.createTensor(environment, FloatBuffer.wrap(features),
                longArrayOf(1, WhisperFeatures.MELS.toLong(), WhisperFeatures.FRAMES.toLong())).use { input ->
                model.encoder.run(mapOf(model.encoder.inputNames.first() to input)).use { encoded ->
                    val hidden = encoded.get(0) as OnnxTensor
                    val chosen = languageToken ?: detectLanguage(environment, model.decoder, hidden).also { languageToken = it }
                    val tokens = decode(environment, model.decoder, hidden, chosen, cancelled)
                    ByteLevelDecoder.decode(tokens, model.pieces).takeIf { it.isNotBlank() }?.let(parts::add)
                }
            }
        }
        progress(windows, windows)
        return parts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
    }

    private fun quiet(samples: FloatArray, start: Int): Boolean {
        val end = minOf(samples.size, start + WhisperFeatures.WINDOW_SAMPLES)
        if (end <= start) return true
        var energy = 0.0
        for (i in start until end) energy += samples[i] * samples[i]
        return kotlin.math.sqrt(energy / (end - start)) < 0.002
    }

    /** Turkish or English, whichever the model finds likelier after the start token. */
    private fun detectLanguage(environment: OrtEnvironment, decoder: OrtSession, hidden: OnnxTensor): Int {
        val logits = step(environment, decoder, hidden, longArrayOf(WhisperTokens.START.toLong()), emptyMap()).use { it.logits }
        return if (logits[WhisperTokens.TURKISH] >= logits[WhisperTokens.ENGLISH]) WhisperTokens.TURKISH else WhisperTokens.ENGLISH
    }

    /** Greedy decoding with the merged decoder's key/value cache. */
    private fun decode(environment: OrtEnvironment, decoder: OrtSession, hidden: OnnxTensor, language: Int, cancelled: () -> Boolean): List<Int> {
        val tokens = mutableListOf<Int>()
        var current = step(environment, decoder, hidden, WhisperTokens.prompt(language), emptyMap())
        // Cross-attention keys and values come from the first step and are reused to the end.
        val encoderStep = current
        try {
            while (tokens.size < MAX_TOKENS) {
                if (cancelled()) throw InterruptedException("Transcription cancelled")
                val next = WhisperTokens.choose(current.logits, tokens.isEmpty())
                if (next == WhisperTokens.END || next < 0) break
                tokens += next
                if (WhisperTokens.looping(tokens)) break
                val cache = encoderStep.cache.filterKeys { it.contains(".encoder.") } + current.cache.filterKeys { it.contains(".decoder.") }
                val following = step(environment, decoder, hidden, longArrayOf(next.toLong()), cache)
                if (current !== encoderStep) current.close()
                current = following
            }
        } finally {
            if (current !== encoderStep) current.close()
            encoderStep.close()
        }
        return tokens
    }

    /** One decoder run: the last position's logits and the cache its outputs offer for the next step. */
    private class Step(val result: OrtSession.Result, val logits: FloatArray, val cache: Map<String, OnnxTensor>,
        private val owned: List<OnnxTensor>) : AutoCloseable {
        override fun close() { result.close(); owned.forEach { it.close() } }
    }

    private fun step(environment: OrtEnvironment, decoder: OrtSession, hidden: OnnxTensor, ids: LongArray, past: Map<String, OnnxTensor>): Step {
        val owned = mutableListOf<OnnxTensor>()
        try {
            val inputs = HashMap<String, OnnxTensor>()
            for ((name, info) in decoder.inputInfo) {
                inputs[name] = when {
                    name == "input_ids" -> OnnxTensor.createTensor(environment, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong())).also(owned::add)
                    name == "encoder_hidden_states" -> hidden
                    name == "use_cache_branch" -> OnnxTensor.createTensor(environment, booleanArrayOf(past.isNotEmpty())).also(owned::add)
                    name.startsWith("past_key_values.") -> past[name] ?: emptyCache(environment, info.info as TensorInfo).also(owned::add)
                    else -> throw IllegalStateException("Unexpected speech model input $name")
                }
            }
            val result = decoder.run(inputs)
            val logitsTensor = result.get("logits").get() as OnnxTensor
            val shape = logitsTensor.info.shape
            val vocabulary = shape[2].toInt()
            val values = logitsTensor.floatBuffer
            val offset = (shape[1].toInt() - 1) * vocabulary
            val logits = FloatArray(vocabulary) { values.get(offset + it) }
            val cache = HashMap<String, OnnxTensor>()
            for ((name, value) in result) {
                if (!name.startsWith("present.")) continue
                val tensor = value as OnnxTensor
                // The merged model passes empty cross-attention outputs once the cache is in use.
                if (tensor.info.shape.getOrNull(2) == 0L) continue
                cache["past_key_values." + name.removePrefix("present.")] = tensor
            }
            return Step(result, logits, cache, owned)
        } catch (error: Throwable) { owned.forEach { it.close() }; throw error }
    }

    /** A zero-length cache entry (batch 1, its heads, no positions, its head size). */
    private fun emptyCache(environment: OrtEnvironment, info: TensorInfo): OnnxTensor {
        val dims = info.shape.copyOf()
        val shape = longArrayOf(1, dims.getOrElse(1) { 12 }.takeIf { it > 0 } ?: 12, 0, dims.getOrElse(3) { 64 }.takeIf { it > 0 } ?: 64)
        return OnnxTensor.createTensor(environment, FloatBuffer.allocate(0), shape)
    }
}
