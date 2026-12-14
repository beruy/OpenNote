package com.opennote.app

import java.io.ByteArrayOutputStream
import java.io.InputStream

const val MAX_IMPORTED_AUDIO_BYTES = 3_000_000

/** Bound reads even when a document provider does not report the file's length. */
fun readAudioBytes(input: InputStream, maximum: Int = MAX_IMPORTED_AUDIO_BYTES): ByteArray {
    require(maximum > 0)
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(output.size().toLong() + count <= maximum) { "Audio files must be ${maximum / 1_000_000} MB or smaller." }
        if (count > 0) output.write(buffer, 0, count)
    }
    require(output.size() > 0) { "The audio file is empty." }
    return output.toByteArray()
}

fun importedAudioInk(encoded: String, title: String): Ink {
    require(encoded.isNotEmpty() && encoded.length <= 4_000_000)
    val label = title.filterNot(Char::isISOControl).trim().take(120).ifBlank { "Imported audio" }
    return Ink(objectPoints(0.1f, 0.1f, 0.8f, 0.17f), 0xFF2456D9.toInt(), 24f,
        InkTool.AUDIO, text = label, image = encoded)
}

internal fun NoteDocument.savedInk(): Sequence<Ink> = strokes.asSequence() + (undo + redo).asSequence()
    .flatMap { (it.added + it.removed).asSequence().map { entry -> entry.ink } }

internal fun Ink.embeddedMedia(): Sequence<String> = sequenceOf(image, imageEditSource?.image.orEmpty())
    .filter { it.isNotEmpty() }

/** The note codec deduplicates embedded media and has a fixed budget including undo history. */
fun NoteDocument.canEmbedMedia(vararg encoded: String): Boolean {
    val media = (savedInk().flatMap(Ink::embeddedMedia) + encoded.asSequence().filter { it.isNotEmpty() }).toSet()
    return media.size <= 1000 && media.all { it.length <= 4 * 1024 * 1024 } &&
        media.sumOf { it.length.toLong() } <= 32 * 1024 * 1024L
}
