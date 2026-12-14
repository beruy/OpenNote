package com.opennote.app

import java.util.Locale

/** The language read-aloud uses: detected for each part of the text, or one language throughout. */
enum class ReadingLanguage(val tag: String, val label: String) {
    AUTO("", "Auto"), TURKISH("tr-TR", "Türkçe"), ENGLISH("en-US", "English");

    fun next(): ReadingLanguage = entries[(ordinal + 1) % entries.size]
}

/** One part read in one breath with one voice. */
internal data class ReadingSegment(val text: String, val language: String)

/**
 * The text a page reads aloud: its PDF text, then its typed text boxes from top to bottom. Handwriting, pictures and
 * formulas are not read; a scanned page without a text layer is recognized separately.
 */
internal fun NoteDocument.readingText(): String =
    (listOf(nativePdfText()) + typedTexts()).filter { it.isNotBlank() }.joinToString("\n\n")

/** The page's typed text boxes, from top to bottom and left to right. */
internal fun NoteDocument.typedTexts(): List<String> = typedTextBoxes().map { it.text }

/** The page's typed text boxes themselves, in reading order. */
internal fun NoteDocument.typedTextBoxes(): List<Ink> =
    shownStrokes().filter { it.tool == InkTool.TEXT && it.text.isNotBlank() && it.points.isNotEmpty() }
        .sortedWith(compareBy<Ink>({ ink -> ink.points.minOf { it.y } }, { ink -> ink.points.minOf { it.x } }))

private const val TURKISH_LETTERS = "çğışöüÇĞİŞÖÜ"
private val TURKISH_WORDS = setOf("ve", "bir", "bu", "için", "ile", "da", "de", "olan", "olarak", "gibi", "çok", "daha",
    "ki", "ne", "veya", "her", "göre", "kadar", "değil", "ise", "sonra", "ama", "şu", "olur", "olduğu", "üzerinde",
    "arasında", "nedir", "nasıl", "eğer", "yani", "bunun", "şekilde", "tarafından")
private val ENGLISH_WORDS = setOf("the", "and", "of", "to", "is", "in", "that", "for", "with", "are", "as", "be", "this",
    "by", "on", "it", "an", "or", "from", "which", "at", "was", "not", "we", "can", "these", "has", "have", "where")

/**
 * "tr-TR" or "en-US" for [text]: Turkish letters and common Turkish words against common English words. A short or
 * neutral text (a number, a symbol, a name) keeps [fallback].
 */
internal fun detectReadingLanguage(text: String, fallback: String = ReadingLanguage.TURKISH.tag): String {
    val words = Regex("\\p{L}+").findAll(text).map { it.value.lowercase(Locale.ROOT) }.toList()
    val turkish = text.count { it in TURKISH_LETTERS } * 2 + words.count { it in TURKISH_WORDS } * 3
    val english = words.count { it in ENGLISH_WORDS } * 3 +
        words.count { it.length > 4 && (it.endsWith("tion") || it.endsWith("ing")) }
    return when {
        turkish > english -> ReadingLanguage.TURKISH.tag
        english > turkish -> ReadingLanguage.ENGLISH.tag
        else -> fallback
    }
}

/**
 * Page text in parts of at most [limit] characters, cut at sentence ends. Line breaks inside a PDF paragraph are
 * joined, and a word split by a hyphen at the end of a line is mended. With [ReadingLanguage.AUTO] each part gets its
 * own language; short parts fall back to the language of the whole page.
 */
internal fun readingSegments(text: String, language: ReadingLanguage, limit: Int = 350): List<ReadingSegment> {
    val paragraphs = text.replace("\r", "").split(Regex("\n\\s*\n")).map { paragraph ->
        val joined = StringBuilder()
        for (line in paragraph.lines().map(String::trim).filter(String::isNotEmpty)) {
            if (joined.endsWith("-") && line.first().isLowerCase()) joined.setLength(joined.length - 1)
            else if (joined.isNotEmpty()) joined.append(' ')
            joined.append(line)
        }
        joined.toString().replace(Regex("\\s+"), " ").trim()
    }.filter { it.isNotEmpty() }
    val page = if (language == ReadingLanguage.AUTO) detectReadingLanguage(text) else language.tag
    return paragraphs.flatMap { chunks(it, limit) }.map { part ->
        ReadingSegment(part, if (language == ReadingLanguage.AUTO) detectReadingLanguage(part, page) else language.tag)
    }
}

/** Sentences grouped up to [limit] characters; a longer sentence is cut at commas, then at spaces. */
private fun chunks(paragraph: String, limit: Int): List<String> {
    val pieces = paragraph.split(Regex("(?<=[.!?…;:])\\s+")).flatMap { sentence ->
        if (sentence.length <= limit) listOf(sentence) else cut(sentence, limit)
    }
    val result = mutableListOf<String>()
    val current = StringBuilder()
    for (piece in pieces) {
        if (current.isNotEmpty() && current.length + 1 + piece.length > limit) { result += current.toString(); current.setLength(0) }
        if (current.isNotEmpty()) current.append(' ')
        current.append(piece)
    }
    if (current.isNotEmpty()) result += current.toString()
    return result
}

private fun cut(sentence: String, limit: Int): List<String> {
    val result = mutableListOf<String>()
    var rest = sentence
    while (rest.length > limit) {
        val at = rest.lastIndexOf(", ", limit).takeIf { it > limit / 3 }?.plus(1)
            ?: rest.lastIndexOf(' ', limit).takeIf { it > 0 } ?: limit
        result += rest.substring(0, at).trim()
        rest = rest.substring(at).trim()
    }
    if (rest.isNotEmpty()) result += rest
    return result
}
