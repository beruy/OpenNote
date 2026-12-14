package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class AudioImportTest {
    @Test fun boundedReadAllowsExactLimitAndRejectsUnreportedOversize() {
        val bytes = ByteArray(17) { it.toByte() }
        assertArrayEquals(bytes, readAudioBytes(ByteArrayInputStream(bytes), 17))
        assertThrows(IllegalArgumentException::class.java) { readAudioBytes(ByteArrayInputStream(bytes), 16) }
        assertThrows(IllegalArgumentException::class.java) { readAudioBytes(ByteArrayInputStream(byteArrayOf())) }
    }
    @Test fun importedAudioSurvivesUndoRedoAndNotebookSaving() {
        val ink = importedAudioInk("YWJjZA==", "  Lecture\nOne.mp3  ")
        assertEquals("LectureOne.mp3", ink.text)
        assertEquals(InkTool.AUDIO, ink.tool)
        val before = NoteDocument()
        val after = before.add(ink)
        assertEquals(before.strokes, after.undoLast().strokes)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(after, it) }.toByteArray()
        val restored = NoteCodec.read(ByteArrayInputStream(bytes))
        assertEquals(ink, restored.strokes.single())
        assertEquals(restored.strokes, restored.undoLast().redoLast().strokes)
    }
    @Test fun mediaBudgetIncludesUndoAndDeduplicatesExistingClips() {
        val encoded = "a".repeat(4 * 1024 * 1024)
        val page = NoteDocument().add(Ink(listOf(InkPoint(0.1f, 0.1f)), 0, 4f, image = encoded))
        assertTrue(page.canEmbedMedia(encoded))
        assertFalse(page.undoLast().canEmbedMedia(encoded + "a"))
        val full = NoteDocument(strokes = List(8) { i -> page.strokes.single().copy(image = i.toString() + encoded.drop(1)) })
        assertFalse(full.canEmbedMedia("Another clip"))
    }
}
