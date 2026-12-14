package com.opennote.app

import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import org.json.JSONObject

const val MAX_TRANSCRIPTION_AUDIO_BYTES = 25_000_000
/** OpenAI's default speech-to-text model; the list of models offered comes from the account itself. */
const val TRANSCRIPTION_MODEL = "gpt-4o-transcribe"
/** Offered when the account's model list cannot be read. */
val FALLBACK_TRANSCRIPTION_MODELS = listOf("gpt-4o-transcribe", "gpt-4o-mini-transcribe", "whisper-1")
data class TranscriptionAudio(val name: String, val mime: String, val bytes: ByteArray)

fun transcriptionAudio(name: String, bytes: ByteArray): TranscriptionAudio {
    require(bytes.isNotEmpty() && bytes.size <= MAX_TRANSCRIPTION_AUDIO_BYTES) { "Choose a nonempty audio file up to 25 MB." }
    var safe = name.replace(Regex("[^\\p{L}\\p{N}._-]"),"_").takeLast(100)
    val formats = mapOf("mp3" to "audio/mpeg","mpga" to "audio/mpeg","mpeg" to "audio/mpeg",
        "mp4" to "audio/mp4","m4a" to "audio/mp4","wav" to "audio/wav","webm" to "audio/webm",
        "flac" to "audio/flac","ogg" to "audio/ogg")
    if (safe.substringAfterLast('.').lowercase() !in formats && bytes.size >= 8 && String(bytes,4,4,Charsets.US_ASCII) == "ftyp") safe = "recording.m4a"
    val mime = formats[safe.substringAfterLast('.').lowercase()] ?: error("Choose an MP3, M4A, MP4, WAV, WebM, FLAC or OGG audio file.")
    return TranscriptionAudio(safe,mime,bytes)
}

fun writeTranscriptionRequest(output: OutputStream, audio: TranscriptionAudio, boundary: String,
    model: String = TRANSCRIPTION_MODEL, language: String? = null) {
    require(model.matches(Regex("[A-Za-z0-9._-]{1,80}"))) { "Choose a transcription model." }
    require(language == null || language.matches(Regex("[a-z]{2}")))
    require(boundary.matches(Regex("[A-Za-z0-9-]{1,100}")))
    val checked = transcriptionAudio(audio.name,audio.bytes)
    fun text(value: String) { output.write(value.toByteArray(Charsets.UTF_8)) }
    text("--$boundary\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\n$model\r\n")
    if (language != null) text("--$boundary\r\nContent-Disposition: form-data; name=\"language\"\r\n\r\n$language\r\n")
    text("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"${checked.name}\"\r\nContent-Type: ${checked.mime}\r\n\r\n")
    output.write(checked.bytes); text("\r\n--$boundary--\r\n")
}

fun checkedTranscript(text: String): String {
    require(text.isNotBlank()) { "No speech was transcribed. Check that the recording contains audible speech." }
    require(text.length <= 40000) { "The transcript exceeds 40,000 characters. Transcribe a shorter recording." }
    return text.trim()
}

fun transcribeAudio(audio: TranscriptionAudio, apiKey: String, model: String = TRANSCRIPTION_MODEL, language: String? = null,
    connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }): String {
    require(apiKey.isNotBlank() && apiKey.length <= 512 && apiKey.none(Char::isWhitespace)) { "Add an OpenAI API key in transcription settings." }
    val checked = transcriptionAudio(audio.name,audio.bytes)
    val connection = connect(URL("https://api.openai.com/v1/audio/transcriptions"))
    try {
        val boundary = "OpenNote-${UUID.randomUUID()}"
        connection.requestMethod = "POST"; connection.instanceFollowRedirects = false
        connection.connectTimeout = 20000;connection.readTimeout = 180000
        connection.setRequestProperty("Authorization","Bearer $apiKey")
        connection.setRequestProperty("Content-Type","multipart/form-data; boundary=$boundary")
        connection.doOutput = true;connection.setChunkedStreamingMode(8192)
        connection.outputStream.use { writeTranscriptionRequest(it,checked,boundary,model,language) }
        val code = connection.responseCode
        require(code in 200..299) { when (code) {
            401,403 -> "OpenAI authentication failed. Check the transcription API key and access."
            404 -> "This OpenAI model is not available to your account. Choose another model."
            429 -> "OpenAI usage or rate limit reached. Try again later."
            413 -> "The audio is too large. Choose a smaller recording."
            else -> "Transcription failed (HTTP $code). Your recording is kept."
        } }
        val response = connection.inputStream.use { input ->
            val output = java.io.ByteArrayOutputStream();val buffer = ByteArray(8192)
            while (true) { val count = input.read(buffer);if (count < 0) break
                require(output.size()+count <= 1_000_000) { "Transcription response is too large." };output.write(buffer,0,count) }
            String(output.toByteArray(),Charsets.UTF_8)
        }
        return checkedTranscript(JSONObject(response).getString("text"))
    } finally { connection.disconnect() }
}

/** Speech-to-text model ids in an OpenAI /v1/models response, newest names first as listed, the default first. */
fun transcriptionModels(response: String): List<String> {
    val data = JSONObject(response).getJSONArray("data")
    val ids = (0 until data.length()).map { data.getJSONObject(it).getString("id") }.filter { id ->
        // Diarizing and realtime variants return other formats or need other endpoints.
        (id.contains("transcribe") || id.startsWith("whisper")) && !id.contains("diarize") && !id.contains("realtime")
    }.distinct().sorted()
    return ids.sortedByDescending { it == TRANSCRIPTION_MODEL }
}

/** The account's speech-to-text models. */
fun listTranscriptionModels(apiKey: String, connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }): List<String> {
    require(apiKey.isNotBlank() && apiKey.length <= 512 && apiKey.none(Char::isWhitespace)) { "Add an OpenAI API key first." }
    val connection = connect(URL("https://api.openai.com/v1/models"))
    try {
        connection.requestMethod = "GET"; connection.instanceFollowRedirects = false
        connection.connectTimeout = 20000; connection.readTimeout = 30000
        connection.setRequestProperty("Authorization", "Bearer $apiKey")
        val code = connection.responseCode
        require(code in 200..299) { if (code == 401 || code == 403) "OpenAI authentication failed. Check the API key." else "Could not read the model list (HTTP $code)." }
        val text = connection.inputStream.use { input -> String(input.readBytes().also { require(it.size <= 4_000_000) }, Charsets.UTF_8) }
        return transcriptionModels(text).ifEmpty { FALLBACK_TRANSCRIPTION_MODELS }
    } finally { connection.disconnect() }
}
