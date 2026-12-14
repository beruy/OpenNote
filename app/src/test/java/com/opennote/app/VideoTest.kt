package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class VideoTest {
    private val video = Ink(objectPoints(0.2f, 0.2f, 0.8f, 0.6f), 0, 1f, InkTool.VIDEO,
        text = "f20e42a0-7f08-45ac-a29b-c0429083f683.mp4")
    private val pen = Ink(listOf(InkPoint(0.4f, 0.4f), InkPoint(0.5f, 0.45f)), 0, 3f)

    @Test fun videoOrdinalAndUndoRoundTrip() {
        assertEquals(InkTool.STICKY.ordinal + 1, InkTool.VIDEO.ordinal)
        assertEquals(InkTool.VIDEO, InkTool.entries.last())
        val original = NoteDocument().add(video).add(pen)
        val note = original.erase(setOf(0))
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(note, it) }.toByteArray()
        val loaded = NoteCodec.read(ByteArrayInputStream(bytes))
        assertEquals(original.strokes, loaded.undoLast().strokes)
        assertEquals(note.strokes, loaded.undoLast().redoLast().strokes)
        assertTrue(video.image.isEmpty())
    }

    @Test fun videoBoxSupportsSelectionErasingAndTransforms() {
        assertTrue(video.hitByEraser(InkPoint(500f, 400f), InkPoint(500f, 400f), 1000f, 1000f, 0f))
        assertEquals(setOf(0), selectByLasso(listOf(video), objectPoints(0.1f, 0.1f, 0.9f, 0.9f)))
        assertTrue(SelectionOptions().accepts(video))
        assertEquals(InkCategory.VIDEOS, video.category)
        val moved = NoteDocument().add(video).transform(setOf(0), 0.05f, 0.05f, 1f)
        assertEquals(video.text, moved.strokes.single().text)
        assertEquals(listOf(video), moved.undoLast().strokes)
    }

    @Test fun onlyLaterVisibleLayersAreCompositedAbovePlayback() {
        val marker = pen.copy(tool = InkTool.HIGHLIGHTER)
        assertEquals(listOf(marker, pen), videoAnnotationLayers(listOf(pen, video, marker, pen), 1))
        assertTrue(videoAnnotationLayers(listOf(pen, video), 0).isEmpty())
        val sticky = stickyNote(InkPoint(0.5f, 0.4f), PageSize()).foldedSticky(PageSize())
        val strokes = listOf(video, sticky, pen)
        assertTrue(2 in hiddenByFoldedStickies(strokes))
        assertEquals(listOf(sticky), videoAnnotationLayers(strokes, 0))
    }

    @Test fun syncPreservesReferencesWithoutReadingOrUploadingLocalFiles() {
        val directory = Files.createTempDirectory("opennote-video-test").toFile()
        try {
            val source = requireNotNull(localVideoFile(directory, video.text))
            val privateBytes = "PRIVATE_VIDEO_PAYLOAD_".repeat(200).toByteArray()
            source.writeBytes(privateBytes)
            val notebook = Notebook(pages = listOf(NoteDocument().add(video)))
            val library = NotebookLibrary(listOf(NamedNotebook("local", "Videos", notebook)), "local")
            val bytes = cloudLibraryBytes(library)
            assertFalse(bytes.toString(Charsets.ISO_8859_1).contains("PRIVATE_VIDEO_PAYLOAD_"))
            val received=NotebookLibraryCodec.read(ByteArrayInputStream(bytes))
            assertEquals(library.selected!!.notebook.page.strokes,received.selected!!.notebook.page.strokes)
            assertTrue(received.selected!!.notebook.page.undo.isEmpty())
            assertTrue(library.selected!!.notebook.page.undo.isNotEmpty())
            assertTrue(source.delete())
            assertArrayEquals(bytes, cloudLibraryBytes(library))
        } finally { directory.deleteRecursively() }
    }

    @Test fun referencesCannotEscapeTheLocalVideoDirectory() {
        val root = File("videos")
        assertEquals(File(root, video.text), localVideoFile(root, video.text))
        for (name in listOf("../outside.mp4", "..\\outside.mp4", "/outside.mp4", "C:\\outside.mp4", "https://example.com/a.mp4", "")) {
            assertNull(localVideoFile(root, name))
        }
    }
}
