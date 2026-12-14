package com.opennote.app.reader.android

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.opennote.app.reader.speech.AudioTools
import com.opennote.app.reader.speech.NanoTokenizer
import com.opennote.app.reader.speech.nanoReferenceAudio
import com.opennote.app.reader.speech.prepareNanoSamples
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/** One English narrator. Native resources are initialized off the UI thread on the first sentence. */
internal class NanoOutput(private val dir: File, rate: Float) : PcmOutput(rate) {
    private val lock = Mutex()
    @Volatile private var closed = false
    private var voice: NanoVoice? = null

    override suspend fun prepare(text: String): Any = withContext(Dispatchers.Default) {
        try {
            lock.withLock {
                check(!closed)
                val job = currentCoroutineContext()
                val active = {
                    job.ensureActive()
                    check(!closed)
                }
                val model = voice ?: NanoVoice(dir, active).also { voice = it }
                val samples = prepareNanoSamples(text) { part ->
                    AudioTools.trimAndFade(model.generate(part, active), 24000)
                }
                Audio(samples, 24000)
            }
        } finally {
            if (closed) releaseWhenIdle()
        }
    }

    private fun releaseWhenIdle() {
        if (!lock.tryLock()) return
        try {
            voice?.close()
            voice = null
        } finally {
            lock.unlock()
        }
    }

    override fun close() {
        closed = true
        super.close()
        releaseWhenIdle()
    }
}

private class NanoVoice(private val dir: File, active: () -> Unit) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val tokenizer = NanoTokenizer(File(dir, "tokenizer.json").readText())
    private val resources = mutableListOf<AutoCloseable>()
    private val embed: OrtSession
    private val lm: OrtSession
    private val decoder: OrtSession
    private val reference: OrtSession.Result
    private val prefix: FloatArray
    private val referenceTokens: LongArray

    init {
        try {
            val samples = nanoReferenceAudio(File(dir, "default_voice.wav").readBytes())
            reference = session("speech_encoder").use { encoder ->
                floats(samples, 1, samples.size.toLong()).use { audio -> encoder.run(mapOf("audio_values" to audio)) }
            }
            resources.add(reference)
            prefix = reference.tensor("audio_features").floats()
            referenceTokens = reference.tensor("audio_tokens").longBuffer.let { buf -> LongArray(buf.remaining()).also { buf.get(it) } }
            active()
            embed = session("embed_tokens").also(resources::add)
            active()
            lm = session("language_model").also(resources::add)
            active()
            decoder = session("conditional_decoder").also(resources::add)
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    private fun session(stage: String): OrtSession = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
        options.setMemoryPatternOptimization(false)
        options.setCPUArenaAllocator(false)
        env.createSession(File(dir, "onnx/${stage}_q4.onnx").absolutePath, options)
    }

    private fun floats(values: FloatArray, vararg shape: Long) =
        OnnxTensor.createTensor(env, FloatBuffer.wrap(values), shape)
    private fun ids(values: LongArray) =
        OnnxTensor.createTensor(env, LongBuffer.wrap(values), longArrayOf(1, values.size.toLong()))
    private fun OrtSession.Result.tensor(name: String) = get(name).get() as OnnxTensor
    private fun OnnxTensor.floats() = floatBuffer.let { buf -> FloatArray(buf.remaining()).also { buf.get(it) } }

    fun generate(text: String, active: () -> Unit): FloatArray {
        var input = tokenizer.encode(text) + longArrayOf(50256, 50256)
        val speech = mutableListOf<Long>()
        var position = 0
        val seen = BooleanArray(6563).apply { this[6561] = true }
        var cache: OrtSession.Result? = null
        var stopped = false
        try {
            floats(floatArrayOf(), 1, 12, 0, 64).use { empty ->
                while (position < 1024) {
                    active()
                    val embedded = ids(input).use { tokens ->
                        embed.run(mapOf("input_ids" to tokens)).use { it.tensor("inputs_embeds").floats() }
                    }
                    val features = if (cache == null) prefix + embedded else embedded
                    val length = features.size / 768
                    require(position + length <= 1024) { "Sentence too long for Chatterbox Nano" }
                    val next = floats(features, 1, length.toLong(), 768).use { vectors ->
                        ids(LongArray(position + length) { 1 }).use { mask ->
                            ids(LongArray(length) { position.toLong() + it }).use { positions ->
                                val feeds = mutableMapOf("inputs_embeds" to vectors, "attention_mask" to mask, "position_ids" to positions)
                                for (layer in 0..11) for (kind in listOf("key", "value")) {
                                    feeds["past_key_values.$layer.$kind"] = cache?.tensor("present.$layer.$kind") ?: empty
                                }
                                lm.run(feeds)
                            }
                        }
                    }
                    cache?.close()
                    cache = next
                    position += length
                    val logits = next.tensor("logits").floatBuffer
                    val offset = logits.limit() - seen.size
                    var best = -1
                    var score = Float.NEGATIVE_INFINITY
                    for (id in seen.indices) {
                        if (id == 6561) continue
                        val raw = logits[offset + id]
                        val adjusted = if (!seen[id]) raw else if (raw < 0) raw * 1.2f else raw / 1.2f
                        if (adjusted > score) { best = id; score = adjusted }
                    }
                    check(best >= 0) { "Invalid Chatterbox token scores" }
                    if (best == 6562) { stopped = true; break }
                    seen[best] = true
                    speech.add(best.toLong())
                    input = longArrayOf(best.toLong())
                }
            }
        } finally {
            cache?.close()
        }
        check(stopped && speech.isNotEmpty()) { "Chatterbox could not finish this sentence" }
        active()
        return ids(referenceTokens + speech.toLongArray() + longArrayOf(4299, 4299, 4299)).use { tokens ->
            decoder.run(mapOf(
                "speech_tokens" to tokens,
                "speaker_embeddings" to reference.tensor("speaker_embeddings"),
                "speaker_features" to reference.tensor("speaker_features"),
            )).use { it.tensor("waveform").floats() }
        }
    }

    override fun close() {
        resources.asReversed().forEach { it.close() }
        resources.clear()
    }
}
