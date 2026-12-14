package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class NotebookLibraryTest {
    private val ink = Ink(listOf(InkPoint(0.2f, 0.3f), InkPoint(0.6f, 0.7f)), 7, 4f)
    private fun encode(library: NotebookLibrary) = ByteArrayOutputStream().also {
        NotebookLibraryCodec.write(library, it)
    }.toByteArray()
    private fun reload(library: NotebookLibrary) = NotebookLibraryCodec.read(ByteArrayInputStream(encode(library)))

    @Test fun migrationKeepsEveryPageCurrentPageAndHistory() {
        val old = Notebook(listOf(NoteDocument(template = PageTemplate.GRID).add(ink),
            NoteDocument().add(ink).undoLast()), 1)
        val migrated = reload(NotebookLibrary.migrate(old))
        assertEquals("My notes", migrated.selected!!.name)
        assertEquals(old, migrated.selected!!.notebook)
    }

    @Test fun newNotebooksHaveIndependentPagesAndHistory() {
        val first = NotebookLibrary().create("Physics", "physics")
            .update(Notebook(listOf(NoteDocument().add(ink))))
        val second = first.create("Math", "math")
        assertTrue(second.selected!!.notebook.page.strokes.isEmpty())
        assertTrue(second.selected!!.notebook.page.undo.isEmpty())
        assertEquals(listOf(ink), second.open("physics").selected!!.notebook.page.strokes)
        assertEquals(first.selected!!.notebook, reload(second).open("physics").selected!!.notebook)
    }

    @Test fun editingOneBookDoesNotChangeAnother() {
        val library = NotebookLibrary().create("A", "a").create("B", "b")
        val updated = library.update(library.selected!!.notebook.addPageAfterCurrent())
        assertEquals(2, updated.selected!!.notebook.pages.size)
        assertEquals(1, updated.open("a").selected!!.notebook.pages.size)
        assertEquals(updated, reload(updated))
    }

    @Test fun renamePreservesIdentityAndContentAndSupportsUnicode() {
        val original = NotebookLibrary.migrate(Notebook(listOf(NoteDocument().add(ink))))
        val renamed = reload(original.rename("legacy", "  Caf\u00e9 physics notes  "))
        assertEquals("Caf\u00e9 physics notes", renamed.selected!!.name)
        assertEquals(original.selected!!.id, renamed.selected!!.id)
        assertEquals(original.selected!!.notebook, renamed.selected!!.notebook)
    }

    @Test fun deletingOneNotebookPreservesOthersAndChangesSelectionSafely() {
        val library = NotebookLibrary().create("A", "a").create("B", "b").create("C", "c")
        val deleted = reload(library.delete("c"))
        assertEquals(listOf("a", "b"), deleted.books.map { it.id })
        assertEquals("a", deleted.selectedId)
        assertEquals("c", library.delete("a").selectedId)
    }

    @Test fun deletingLastNotebookPersistsEmptyLibraryAndAllowsNewOne() {
        val empty = reload(NotebookLibrary().create("A", "a").delete("a"))
        assertTrue(empty.books.isEmpty())
        assertNull(empty.selectedId)
        assertEquals("b", empty.create("B", "b").selectedId)
    }

    @Test fun invalidNamesAndDuplicateIdsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { NotebookLibrary().create("   ") }
        assertThrows(IllegalArgumentException::class.java) { NotebookLibrary().create("x".repeat(81)) }
        assertThrows(IllegalArgumentException::class.java) { NotebookLibrary().create("a\nb") }
        assertThrows(IllegalArgumentException::class.java) { NotebookLibrary().create("A", "a").create("B", "a") }
    }

    @Test fun damagedSnapshotIsRejectedInsteadOfReturningAnEmptyLibrary() {
        val bytes = encode(NotebookLibrary.migrate(Notebook(listOf(NoteDocument().add(ink)))))
        assertThrows(Exception::class.java) {
            NotebookLibraryCodec.read(ByteArrayInputStream(bytes.copyOf(bytes.size - 1)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            NotebookLibraryCodec.read(ByteArrayInputStream(bytes + byteArrayOf(0)))
        }
        val badCount = bytes.copyOf().also { it[8] = 127 }
        assertThrows(IllegalArgumentException::class.java) { NotebookLibraryCodec.read(ByteArrayInputStream(badCount)) }
    }
}
