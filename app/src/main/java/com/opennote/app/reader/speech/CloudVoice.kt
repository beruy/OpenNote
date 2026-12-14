package com.opennote.app.reader.speech

import com.opennote.app.reader.core.Json
import java.util.Base64

/** A speech model hosted on DeepInfra, paid per character with the user's own DeepInfra key. */
class CloudModel(
    val id: String,
    /** Model name in the DeepInfra API. */
    val apiName: String,
    val label: String,
    /** Price per million characters in US dollars, as listed when this was written. */
    val dollarsPerMillion: Double,
    /** Voices to choose from; empty when the model has only its own default voice. */
    val voices: List<String>,
)

/** DeepInfra's OpenAI-compatible speech endpoint: one request per sentence, a WAV back. */
object CloudVoice {
    /** The address the model pages show first; the other documented path is tried if that one is not found. */
    val URLS = listOf("https://api.deepinfra.com/v1/openai/audio/speech", "https://api.deepinfra.com/v1/audio/speech")
    const val KEY_SECRET = "deepinfra-api-key"

    val MODELS = listOf(
        // Free for a limited time; English voices Mia, Chloe (female) and Milo, Dean (male).
        CloudModel("mimo", "XiaomiMiMo/MiMo-V2.5-tts", "MiMo", 0.0, listOf("Mia", "Chloe", "Milo", "Dean")),
        CloudModel("chatterbox-turbo", "ResembleAI/chatterbox-turbo", "Chatterbox Turbo", 1.0, emptyList()),
    )

    fun model(id: String): CloudModel = MODELS.firstOrNull { it.id == id } ?: MODELS.first()

    /** The voice to send: the chosen one if the model has it, else the model's first voice (or none). */
    fun voice(model: CloudModel, chosen: String): String? =
        chosen.takeIf { it in model.voices } ?: model.voices.firstOrNull()

    fun requestBody(model: CloudModel, voice: String?, text: String): String = buildString {
        append("{\"model\":").append(Json.quote(model.apiName))
        append(",\"input\":").append(Json.quote(text))
        if (voice != null) append(",\"voice\":").append(Json.quote(voice))
        append(",\"response_format\":\"wav\"}")
    }

    /**
     * The audio of a reply. The endpoint answers with the WAV itself; a JSON reply
     * carrying the audio as base64 (plain or as a data: URI) is accepted too.
     */
    fun decodeReply(contentType: String?, bytes: ByteArray): Pair<FloatArray, Int> {
        val isJson = contentType?.contains("json", ignoreCase = true) == true ||
            (bytes.isNotEmpty() && bytes[0] == '{'.code.toByte())
        if (!isJson) return TtsServer.decodeWav(bytes)
        val values = Json.obj(String(bytes, Charsets.UTF_8))
        val audio = (values["audio"] ?: values["data"]) as? String
            ?: throw IllegalArgumentException("no audio in the reply")
        return TtsServer.decodeWav(Base64.getDecoder().decode(audio.substringAfter("base64,")))
    }

    /** Dollars for reading [characters] characters with [model]. */
    fun cost(model: CloudModel, characters: Long): Double = model.dollarsPerMillion * characters / 1_000_000
}
