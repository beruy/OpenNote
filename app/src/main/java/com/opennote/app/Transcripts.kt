package com.opennote.app

/** Where speech is turned into text. */
enum class TranscriptionEngine(val label: String, val detail: String) {
    WHISPER("Whisper on this device", "Free and private; works offline. Downloads a ${WhisperTranscriber.DOWNLOAD_MB} MB model once. Slower on long recordings."),
    ANDROID("Android speech recognizer", "Free; uses the device's Samsung or Google recognizer. Quality depends on its language pack."),
    OPENAI("OpenAI", "Best quality. The audio is sent to OpenAI and billed to your API key.")
}

/** Text size of transcript boxes on the page. */
const val TRANSCRIPT_TEXT_SIZE = 22f
/** OpenAI's upload limit, also used for audio files chosen from the device. */
const val MAX_TRANSCRIBED_FILE_BYTES = 25_000_000

/**
 * [text] cut into pieces that each fit a box [width] wide (page fraction) and at most [maxHeight]
 * tall. Pieces end at sentence ends where possible, otherwise between words.
 */
internal fun transcriptPieces(text: String, pageSize: PageSize, width: Float, maxHeight: Float, size: Float = TRANSCRIPT_TEXT_SIZE): List<String> {
    fun fits(piece: String) = textBoxHeight(piece, size, width, pageSize) <= maxHeight
    val sentences = text.trim().split(Regex("(?<=[.!?…])\\s+|\\n+")).map(String::trim).filter(String::isNotEmpty)
        .flatMap { sentence ->
            if (fits(sentence)) listOf(sentence) else {
                // A sentence too long for one box is split between words.
                val parts = mutableListOf<String>()
                var current = ""
                for (word in sentence.split(' ')) {
                    val next = if (current.isEmpty()) word else "$current $word"
                    if (current.isNotEmpty() && !fits(next)) { parts += current; current = word } else current = next
                }
                if (current.isNotEmpty()) parts += current
                parts
            }
        }
    val pieces = mutableListOf<String>()
    var current = ""
    for (sentence in sentences) {
        val next = if (current.isEmpty()) sentence else "$current $sentence"
        if (current.isNotEmpty() && !fits(next)) { pieces += current; current = sentence } else current = next
    }
    if (current.isNotEmpty()) pieces += current
    return pieces
}

/**
 * The transcript as one text box on [page]: just below [below] (the audio card) and as wide as it,
 * or from [at] when there is no card. Null when it does not fit on the rest of the page.
 */
internal fun transcriptBox(text: String, page: NoteDocument, below: SelectionBounds?, at: InkPoint, color: Int): Ink? {
    val size = page.pageSize
    val width = ((below?.let { it.maxX - it.minX } ?: 0.6f)).coerceIn(0.4f, 0.8f)
    val left = (below?.minX ?: (at.x - width / 2)).coerceIn(0.02f, 0.98f - width)
    val top = (below?.maxY?.plus(0.01f) ?: at.y).coerceIn(0.02f, 0.95f)
    val height = textBoxHeight(text, TRANSCRIPT_TEXT_SIZE, width, size)
    if (top + height > 0.97f || height >= 0.95f) return null
    return Ink(objectPoints(left, top, left + width, top + height), color, TRANSCRIPT_TEXT_SIZE, InkTool.TEXT, text = text)
}

/** New pages, with the paper of [like], holding a long transcript in boxes that fit. */
internal fun transcriptPages(text: String, title: String, like: NoteDocument, color: Int): List<NoteDocument> {
    val size = like.pageSize
    val width = 0.8f
    val maxHeight = if (title.isBlank()) 0.8f else 0.76f
    return transcriptPieces(text, size, width, maxHeight).mapIndexed { i, piece ->
        val body = if (i == 0 && title.isNotBlank()) "$title\n\n$piece" else piece
        val height = textBoxHeight(body, TRANSCRIPT_TEXT_SIZE, width, size).coerceAtMost(0.9f)
        val ink = Ink(objectPoints(0.1f, 0.06f, 0.1f + width, 0.06f + height), color, TRANSCRIPT_TEXT_SIZE, InkTool.TEXT, text = body)
        NoteDocument(strokes = listOf(ink), template = like.template, paperStyle = like.paperStyle, pageSize = size)
    }
}
