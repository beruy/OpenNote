package com.opennote.app

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CloudBaselineStreamingTest {
    private val ink = Ink(listOf(InkPoint(0.2f, 0.2f), InkPoint(0.4f, 0.5f)), 0, 2f)

    private fun bytes(library: NotebookLibrary) = ByteArrayOutputStream().also { writeCloudLibrary(library, it) }.toByteArray()

    /** The bytes the earlier implementation produced by copying every page without its history first. */
    private fun eager(library: NotebookLibrary): ByteArray = ByteArrayOutputStream().also { output ->
        val compact = library.copy(books = library.books.map { book -> book.copy(notebook = book.notebook.copy(
            pages = book.notebook.pages.map { it.copy(undo = emptyList(), redo = emptyList()) })) })
        NotebookLibraryCodec.write(compact, output)
    }.toByteArray()

    private fun library(): NotebookLibrary {
        val edited = NoteDocument().add(ink).add(ink.copy(color = 5))
        val undone = edited.undoLast()
        return NotebookLibrary(listOf(
            NamedNotebook("a", "Edited", Notebook(listOf(edited, undone, NoteDocument()), 1), modified = 3),
            NamedNotebook("b", "Plain", Notebook(List(20) { NoteDocument().add(ink).copy(undo = emptyList()) }), modified = 4)), "a")
    }

    @Test fun streamingWithoutHistoryWritesTheSameBytesAsCopyingEveryPage() {
        val source = library()
        assertTrue(source.books[0].notebook.pages.any { it.undo.isNotEmpty() || it.redo.isNotEmpty() })
        assertArrayEquals(eager(source), bytes(source))
        val read = NotebookLibraryCodec.read(bytes(source).inputStream())
        assertTrue(read.books.all { book -> book.notebook.pages.all { it.undo.isEmpty() && it.redo.isEmpty() } })
    }

    @Test fun diskBackedNotebooksWriteTheSameBytesWithoutBeingLoadedFirst() {
        val dir = Files.createTempDirectory("cloud-baseline").toFile()
        try {
            val source = library()
            LibraryStore(dir).write(source)
            val lazy = requireNotNull(LibraryStore(dir).readIndex())
            assertTrue(lazy.books.any { it.notebook.onDisk != null })
            assertArrayEquals(eager(source), bytes(lazy))
            // Writing does not replace the lazy notebooks with loaded copies.
            assertTrue(lazy.books.filter { it.id != lazy.selectedId }.all { it.notebook.onDisk != null })
        } finally { dir.deleteRecursively() }
    }
}
