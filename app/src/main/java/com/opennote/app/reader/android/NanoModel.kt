package com.opennote.app.reader.android

import com.opennote.app.reader.core.replaceFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Pinned CPU (Q4 weights / float activations) profile. Completed files survive a retry. */
internal class NanoModel(models: File) {
    val dir = File(models, "chatterbox-nano-dd54e27")
    private val files = mapOf(
        "LICENSE" to 1068L, "NOTICE.md" to 396L,
        "default_voice.wav" to 714320L, "tokenizer.json" to 3562272L,
        "onnx/embed_tokens_q4.onnx" to 3197L, "onnx/embed_tokens_q4.onnx_data" to 27964788L,
        "onnx/speech_encoder_q4.onnx" to 1105930L, "onnx/speech_encoder_q4.onnx_data" to 130857924L,
        "onnx/language_model_q4.onnx" to 108402L, "onnx/language_model_q4.onnx_data" to 83330000L,
        "onnx/conditional_decoder_q4.onnx" to 2179022L, "onnx/conditional_decoder_q4.onnx_data" to 246397384L,
    )
    val size = files.values.sum()
    fun installed() = files.all { (name, bytes) -> File(dir, name).length() == bytes }

    suspend fun download(progress: (Long, Long) -> Unit, cancelled: () -> Boolean) = withContext(Dispatchers.IO) {
        downloadLock.withLock {
            var done = 0L
            for ((name, bytes) in files) {
                ensureActive()
                if (cancelled()) throw InterruptedException()
                val file = File(dir, name)
                if (file.length() != bytes) {
                    file.parentFile!!.mkdirs()
                    val part = File(file.parentFile, file.name + ".part")
                    val connection = URL(BASE + name).openConnection() as HttpURLConnection
                    try {
                        connection.connectTimeout = 20000
                        connection.readTimeout = 30000
                        if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}: $name")
                        connection.inputStream.use { input ->
                            part.outputStream().buffered().use { out ->
                                val buffer = ByteArray(128 * 1024)
                                var written = 0L
                                while (true) {
                                    ensureActive()
                                    if (cancelled()) throw InterruptedException()
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    written += n
                                    if (written > bytes) throw IOException("Unexpected file size: $name")
                                    out.write(buffer, 0, n)
                                    if (written % (2L shl 20) < n) progress(done + written, size)
                                }
                                if (written != bytes) throw IOException("Incomplete file: $name")
                            }
                        }
                        replaceFile(part, file)
                    } finally {
                        connection.disconnect()
                        part.delete()
                    }
                }
                done += bytes
                progress(done, size)
            }
        }
    }

    companion object {
        private val downloadLock = Mutex()
        private const val BASE = "https://huggingface.co/Masterx/chatterbox-nano-ONNX/resolve/dd54e272a5706eebebcd781d69cfb47463441218/"
    }
}
