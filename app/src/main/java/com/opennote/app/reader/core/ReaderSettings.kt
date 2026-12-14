package com.opennote.app.reader.core

import java.io.File
import java.util.Locale
import java.util.Properties

enum class ReadingTheme { LIGHT, SEPIA, DARK }

/** Reading preferences shared by all books. */
data class ReaderSettings(
    val fontScale: Float = 1.0f,
    val lineSpacing: Float = 1.5f,
    val serif: Boolean = true,
    val theme: ReadingTheme = ReadingTheme.LIGHT,
    val margin: Int = 24,
    val justify: Boolean = false,
    /** Shows PDF pages with inverted colors when the theme is dark. */
    val pdfNight: Boolean = false,
    /** Claude model used for explanations (see ClaudeModel). */
    val claudeModel: String = "claude-sonnet-5-5",
    /** Explanations in Turkish (true) or English. */
    val answerTurkish: Boolean = Locale.getDefault().language == "tr",
    /**
     * Reading aloud: "system" (an installed engine such as Samsung TTS), a local model ("kokoro",
     * "chatterbox"), the user's own Chatterbox server ("server") or a DeepInfra model ("cloud").
     */
    val speechEngine: String = "system",
    /** Package of the system engine; empty for the tablet's default engine. */
    val systemEngine: String = "",
    /** Name of the system voice; empty for the engine's default English voice. */
    val systemVoice: String = "",
    val kokoroVoice: String = "af_heart",
    val speechRate: Float = 1.0f,
    /** PDF pages are rewritten for listening by Claude (Haiku) before they are read aloud. */
    val aiSpeech: Boolean = false,
    /** DeepInfra model for the "cloud" engine (see CloudVoice.MODELS) and its voice. */
    val cloudModel: String = "mimo",
    val cloudVoice: String = "Mia",
) {
    fun save(dir: File) {
        val p = Properties()
        p["fontScale"] = fontScale.toString()
        p["lineSpacing"] = lineSpacing.toString()
        p["serif"] = serif.toString()
        p["theme"] = theme.name
        p["margin"] = margin.toString()
        p["justify"] = justify.toString()
        p["pdfNight"] = pdfNight.toString()
        p["claudeModel"] = claudeModel
        p["answerTurkish"] = answerTurkish.toString()
        p["speechEngine"] = speechEngine
        p["systemEngine"] = systemEngine
        p["systemVoice"] = systemVoice
        p["kokoroVoice"] = kokoroVoice
        p["speechRate"] = speechRate.toString()
        p["aiSpeech"] = aiSpeech.toString()
        p["cloudModel"] = cloudModel
        p["cloudVoice"] = cloudVoice
        File(dir, "settings.properties").outputStream().use { p.store(it, "OpenReader settings") }
    }

    companion object {
        fun load(dir: File): ReaderSettings {
            val file = File(dir, "settings.properties")
            if (!file.isFile) return ReaderSettings()
            val p = Properties()
            runCatching { file.inputStream().use(p::load) }
            val d = ReaderSettings()
            return ReaderSettings(
                fontScale = p.getProperty("fontScale")?.toFloatOrNull()?.coerceIn(0.6f, 2.5f) ?: d.fontScale,
                lineSpacing = p.getProperty("lineSpacing")?.toFloatOrNull()?.coerceIn(1.0f, 2.4f) ?: d.lineSpacing,
                serif = p.getProperty("serif")?.toBooleanStrictOrNull() ?: d.serif,
                theme = runCatching { ReadingTheme.valueOf(p.getProperty("theme")) }.getOrDefault(d.theme),
                margin = p.getProperty("margin")?.toIntOrNull()?.coerceIn(0, 120) ?: d.margin,
                justify = p.getProperty("justify")?.toBooleanStrictOrNull() ?: d.justify,
                pdfNight = p.getProperty("pdfNight")?.toBooleanStrictOrNull() ?: d.pdfNight,
                claudeModel = p.getProperty("claudeModel")?.takeIf { it.isNotBlank() } ?: d.claudeModel,
                answerTurkish = p.getProperty("answerTurkish")?.toBooleanStrictOrNull() ?: d.answerTurkish,
                speechEngine = p.getProperty("speechEngine")?.takeIf { it in setOf("system", "kokoro", "chatterbox", "server", "cloud") } ?: d.speechEngine,
                systemEngine = p.getProperty("systemEngine") ?: d.systemEngine,
                systemVoice = p.getProperty("systemVoice") ?: d.systemVoice,
                kokoroVoice = p.getProperty("kokoroVoice")?.takeIf { it.isNotBlank() } ?: d.kokoroVoice,
                speechRate = p.getProperty("speechRate")?.toFloatOrNull()?.coerceIn(0.5f, 2.5f) ?: d.speechRate,
                aiSpeech = p.getProperty("aiSpeech")?.toBooleanStrictOrNull() ?: d.aiSpeech,
                cloudModel = p.getProperty("cloudModel")?.takeIf { it.isNotBlank() } ?: d.cloudModel,
                cloudVoice = p.getProperty("cloudVoice")?.takeIf { it.isNotBlank() } ?: d.cloudVoice,
            )
        }
    }
}
