package com.opennote.app.reader.speech

/**
 * Longest passage read in one go with Chatterbox. Measured on the tablet, synthesis takes about
 * twice as long as the audio plays, so every passage is waited for: short passages keep the first
 * sound and each wait short. (640, whole sentences, made waits of up to 26 s.)
 */
internal const val NANO_PASSAGE_LENGTH = 180

/** Silence between the pieces of a long sentence (their trailing silence was trimmed), at 24 kHz: 90 ms. */
internal const val NANO_PIECE_GAP = 2160

/**
 * Synthesizes a sentence in pieces short enough for the model (180 characters) and joins them
 * before playback, so synthesis cannot interrupt the sentence. A short silence separates the
 * pieces, like the pause at the comma or space where they were cut.
 */
internal fun prepareNanoSamples(spoken: String, synthesize: (String) -> FloatArray): FloatArray {
    // Nothing to say (only spaces or punctuation): silence, not a call to the model.
    if (spoken.none { it.isLetterOrDigit() }) return FloatArray(0)
    val parts = SentenceSplitter.split(spoken, maxLength = 180)
        .map { spoken.substring(it) }
        .filter { piece -> piece.any { it.isLetterOrDigit() } }
        .map { synthesize(it) }
    if (parts.isEmpty()) return FloatArray(0)
    if (parts.size == 1) return parts.first()
    val samples = FloatArray(parts.sumOf { it.size } + NANO_PIECE_GAP * (parts.size - 1))
    var offset = 0
    for ((i, part) in parts.withIndex()) {
        if (i > 0) offset += NANO_PIECE_GAP
        part.copyInto(samples, offset)
        offset += part.size
    }
    return samples
}
