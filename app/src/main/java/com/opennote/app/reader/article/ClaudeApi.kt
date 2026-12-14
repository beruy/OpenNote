package com.opennote.app.reader.article

import com.opennote.app.reader.core.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.Base64

/** One message of the conversation; the first user message carries the picture. */
class ChatTurn(val fromUser: Boolean, val text: String, val image: ByteArray? = null, val imageType: String = "image/png")

class ClaudeException(message: String) : IOException(message)

/** The models offered in the settings. */
enum class ClaudeModel(val id: String, val label: String) {
    HAIKU("claude-haiku-5-5", "Claude Haiku 5.5"),
    SONNET("claude-sonnet-5-5", "Claude Sonnet 5.5"),
    OPUS("claude-opus-5-5", "Claude Opus 5.5"),
}

/**
 * A small client for the Claude Messages API with streamed answers. It blocks; run it off the
 * main thread. Only the user's own API key is used; nothing is stored on any other server.
 */
object ClaudeApi {
    private const val URL = "https://api.anthropic.com/v1/messages"
    private const val VERSION = "2026-10-21"

    fun buildRequest(model: String, system: String, turns: List<ChatTurn>, maxTokens: Int): String {
        val messages = turns.joinToString(",") { turn ->
            val parts = ArrayList<String>()
            if (turn.image != null) {
                parts += """{"type":"image","source":{"type":"base64","media_type":${Json.quote(turn.imageType)},"data":"${Base64.getEncoder().encodeToString(turn.image)}"}}"""
            }
            parts += """{"type":"text","text":${Json.quote(turn.text)}}"""
            """{"role":"${if (turn.fromUser) "user" else "assistant"}","content":[${parts.joinToString(",")}]}"""
        }
        return """{"model":${Json.quote(model)},"max_tokens":$maxTokens,"stream":true,"system":${Json.quote(system)},"messages":[$messages]}"""
    }

    /**
     * Sends the conversation and calls [onText] with each piece of the answer as it arrives.
     * Returns the whole answer. [isCancelled] stops reading early.
     */
    fun stream(
        apiKey: String, model: String, system: String, turns: List<ChatTurn>,
        maxTokens: Int = 2500, isCancelled: () -> Boolean = { false }, onText: (String) -> Unit,
    ): String {
        val connection = URI(URL).toURL().openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 20_000
            connection.readTimeout = 120_000
            connection.doOutput = true
            connection.setRequestProperty("content-type", "application/json")
            connection.setRequestProperty("x-api-key", apiKey)
            connection.setRequestProperty("anthropic-version", VERSION)
            connection.outputStream.use { it.write(buildRequest(model, system, turns, maxTokens).toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val body = connection.errorStream?.use { String(it.readBytes(), Charsets.UTF_8) }.orEmpty()
                throw ClaudeException(errorMessage(code, body))
            }
            val answer = StringBuilder()
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (!isCancelled()) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val text = parseEvent(line.removePrefix("data:").trim()) ?: continue
                    answer.append(text)
                    onText(text)
                }
            }
            return answer.toString()
        } finally {
            connection.disconnect()
        }
    }

    /** The text of a "content_block_delta" event; throws for an "error" event; null otherwise. */
    @Suppress("UNCHECKED_CAST")
    fun parseEvent(data: String): String? {
        val event = runCatching { Json.obj(data) }.getOrNull() ?: return null
        return when (event["type"]) {
            "content_block_delta" -> (event["delta"] as? Map<String, Any?>)?.takeIf { it["type"] == "text_delta" }?.get("text") as? String
            "error" -> throw ClaudeException(((event["error"] as? Map<String, Any?>)?.get("message") as? String) ?: "Claude API error")
            else -> null
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun errorMessage(code: Int, body: String): String {
        val message = runCatching { (Json.obj(body)["error"] as? Map<String, Any?>)?.get("message") as? String }.getOrNull()
        val hint = when (code) {
            401 -> "invalid API key"
            403 -> "the key is not allowed to use this model"
            429 -> "rate limit or credit limit reached"
            529 -> "Claude is overloaded, try again shortly"
            else -> null
        }
        return listOfNotNull("HTTP $code", hint, message).joinToString(" – ")
    }
}

/** The instructions given to Claude for explaining a part of a paper. */
object ExplainPrompt {
    fun system(turkish: Boolean): String = buildString {
        append("You help an expert reader (a physics PhD) understand a research paper or book she is reading on a tablet. ")
        append("The picture is a region cropped from a page; the page's extracted text follows as context (math in it may be garbled). ")
        append("Explain precisely and concisely, without filler and without repeating the question.\n")
        append("For an equation: say what it states, define every symbol (use the paper's own definitions from the context where they exist, ")
        append("and say so when a meaning is your inference), give the physical meaning, the assumptions or approximations, and limiting cases if useful.\n")
        append("For a figure: what is plotted (axes, units, scales, insets, panels), the main trends and features, and the conclusion the authors draw from it.\n")
        append("For a table: what is compared, the notable values and what they show.\n")
        append("Formatting: short paragraphs or bullet points with '- '. Write inline math with Unicode symbols (ψ, ħ, ∂ₜ, x², ⟨n⟩, ≈). ")
        append("Put longer formulas on their own line between \$\$ and \$\$ in LaTeX. Use **bold** sparingly. No headings.\n")
        if (turkish) {
            append("Answer in Turkish. Keep established English technical terms in parentheses after the Turkish term the first time they appear.")
        } else {
            append("Answer in English.")
        }
    }

    fun firstQuestion(kindLabel: String, title: String, location: String, context: String, extra: String?): String = buildString {
        append("Document: \"").append(title).append("\", ").append(location).append(".\n")
        append("The picture shows: ").append(kindLabel).append(".\n")
        if (!extra.isNullOrBlank()) append("My question: ").append(extra).append('\n') else append("Explain it.\n")
        append("\n--- Page text (context) ---\n").append(context.take(14_000))
    }
}
