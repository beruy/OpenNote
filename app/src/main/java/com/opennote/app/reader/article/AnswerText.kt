package com.opennote.app.reader.article

/** The media type of a PNG, JPEG, GIF or WebP picture; null for anything Claude cannot read (e.g. SVG). */
fun imageMediaType(bytes: ByteArray): String? = when {
    bytes.size > 4 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() -> "image/png"
    bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "image/jpeg"
    bytes.size > 4 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "GIF8" -> "image/gif"
    bytes.size > 12 && String(bytes, 8, 4, Charsets.ISO_8859_1) == "WEBP" -> "image/webp"
    else -> null
}

/** Splits text into (isMath, content) parts at $$…$$ and \[…\]. An unfinished formula stays text. */
fun splitMath(text: String): List<Pair<Boolean, String>> {
    val parts = ArrayList<Pair<Boolean, String>>()
    val pattern = Regex("""\$\$(.+?)\$\$|\\\[(.+?)\\\]""", RegexOption.DOT_MATCHES_ALL)
    var index = 0
    for (match in pattern.findAll(text)) {
        if (match.range.first > index) parts += false to text.substring(index, match.range.first)
        val formula = (match.groups[1]?.value ?: match.groups[2]?.value).orEmpty().trim()
        if (formula.isNotEmpty()) parts += true to formula
        index = match.range.last + 1
    }
    if (index < text.length) parts += false to text.substring(index)
    return parts
}

