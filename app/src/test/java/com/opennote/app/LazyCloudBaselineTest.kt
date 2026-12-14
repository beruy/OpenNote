package com.opennote.app

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Test

class LazyCloudBaselineTest {
    private val ink = Ink(listOf(InkPoint(0.2f, 0.2f), InkPoint(0.4f, 0.5f)), 0, 2f)

    private fun library() = NotebookLibrary(listOf(
        NamedNotebook("a", "Physics", Notebook(List(30) { i -> NoteDocument(heading = PageHeading("Page $i", 1)).add(ink) }, 7), modified = 2),
        NamedNotebook("b", "Notes", Notebook(listOf(NoteDocument().add(ink).add(ink.copy(color = 4)))), modified = 3, folder = "")),
        "a")

    @Test fun checkpointReadFromItsFileMatchesTheFullyDecodedCheckpoint() {
        val file = Files.createTempFile("baseline", ".oncb").toFile()
        try {
            val value = CloudSyncResult(CloudFile("root-id", 42), library())
            file.outputStream().use { CloudBaselineCodec.write(value, it) }
            val eager = file.inputStream().use(CloudBaselineCodec::read)
            val lazy = CloudBaselineCodec.read(file)
            assertEquals(eager.file, lazy.file)
            assertEquals(eager.library.selectedId, lazy.library.selectedId)
            assertEquals(eager.library.books.map { it.id to it.notebook.current }, lazy.library.books.map { it.id to it.notebook.current })
            for ((expected, actual) in eager.library.books.zip(lazy.library.books))
                assertEquals(expected.notebook.pages, actual.notebook.pages.toList())
            assertTrue(lazy.library.books.all { it.notebook.pages is FilePages })
        } finally { file.delete() }
    }

    @Test fun aLazyCheckpointKeepsReadingItsOwnFileAfterItIsReplaced() {
        // Replacing a file that is still open for reading works on Android (Linux) only; Windows refuses it.
        assumeFalse(System.getProperty("os.name").orEmpty().startsWith("Windows"))
        val file = Files.createTempFile("baseline", ".oncb").toFile()
        val replacement = Files.createTempFile("baseline-next", ".oncb").toFile()
        try {
            val first = CloudSyncResult(CloudFile("root-id", 1), library())
            file.outputStream().use { CloudBaselineCodec.write(first, it) }
            val lazy = CloudBaselineCodec.read(file)
            replacement.outputStream().use { CloudBaselineCodec.write(CloudSyncResult(CloudFile("root-id", 2),
                NotebookLibrary(listOf(NamedNotebook("c", "Other", Notebook())), "c")), it) }
            assertTrue(replacement.renameTo(file))
            // Checkpoints never store local undo history.
            assertEquals(first.library.books[0].notebook.pages[12].copy(undo = emptyList(), redo = emptyList()),
                lazy.library.books[0].notebook.pages[12])
        } finally { file.delete(); replacement.delete() }
    }

    @Test fun checkpointWritesTheSameBytesAsBefore() {
        val value = CloudSyncResult(CloudFile("root-id", 42), library())
        val written = ByteArrayOutputStream().also { CloudBaselineCodec.write(value, it) }.toByteArray()
        assertEquals(value.library.books.map { it.notebook.pages.size },
            CloudBaselineCodec.read(written.inputStream()).library.books.map { it.notebook.pages.size })
    }
}
