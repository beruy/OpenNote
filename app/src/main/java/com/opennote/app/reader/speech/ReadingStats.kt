package com.opennote.app.reader.speech

/**
 * Timing of the last reading aloud, to see whether the voice keeps up on this tablet: how long the
 * sentences took to synthesize against how long they play, and how often and how long the reader
 * waited for the next sentence. Shown in the settings.
 */
data class ReadingStats(
    val engine: String,
    val sentences: Int = 0,
    /** Seconds spent synthesizing, over the sentences whose audio length is known. */
    val synthesisSeconds: Float = 0f,
    /** Seconds of audio those sentences play (null-length system voices are not counted). */
    val audioSeconds: Float = 0f,
    /** Seconds from pressing play to the first sound. */
    val startSeconds: Float = 0f,
    /** Waits longer than 0.3 s for a sentence that was not ready yet, after the first. */
    val waits: Int = 0,
    val waitSeconds: Float = 0f,
    val longestWait: Float = 0f,
) {
    /** Synthesis time per second of audio: above 1 the voice cannot keep up however much is prepared ahead. */
    val ratio: Float? get() = if (audioSeconds > 0.5f) synthesisSeconds / audioSeconds else null

    fun synthesized(seconds: Float, audio: Float?) =
        if (audio == null) this else copy(synthesisSeconds = synthesisSeconds + seconds, audioSeconds = audioSeconds + audio)

    fun heard(waited: Float, first: Boolean) = when {
        first -> copy(sentences = sentences + 1, startSeconds = waited)
        waited > 0.3f -> copy(sentences = sentences + 1, waits = waits + 1, waitSeconds = waitSeconds + waited, longestWait = maxOf(longestWait, waited))
        else -> copy(sentences = sentences + 1)
    }
}
