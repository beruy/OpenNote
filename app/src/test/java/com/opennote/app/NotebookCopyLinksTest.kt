package com.opennote.app

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class NotebookCopyLinksTest {
    private val firstId = "a58e103e-00cf-4d70-bfd0-8d485d9cb04d"
    private val secondId = "ac11c81b-a3d5-44c1-9ed2-076bcc2862e9"
    private val externalId = "1a51261d-2a86-4423-a3f2-3a862f9c9bb0"
    private val anchor = "6d0197e4-a187-44a2-805b-02cfe8da4078"
    private fun link(id: String, page: String? = null) = "opennote://notebook/$id" + (page?.let { "#$it" } ?: "")
    private fun ink(address: String) = Ink(objectPoints(.1f, .1f, .4f, .2f), 0, 24f,
        InkTool.TEXT, text = "Open notes", linkUrl = address)
    private fun book(id: String, name: String, vararg addresses: String) = NamedNotebook(id, name,
        Notebook(listOf(NoteDocument(strokes = addresses.map(::ink), linkAnchor = anchor))))
    private fun reload(library: NotebookLibrary): NotebookLibrary {
        val bytes = ByteArrayOutputStream().also { NotebookLibraryCodec.write(library, it) }.toByteArray()
        return NotebookLibraryCodec.read(bytes.inputStream())
    }

    @Test fun duplicateKeepsItsOwnPageLinksInsideTheCopy() {
        val original = book(firstId, "Original", link(firstId, anchor), link(secondId), "https://example.com")
        val source = NotebookLibrary(listOf(original), firstId)
        val result = reload(source.duplicate(firstId))
        val copy = result.books.last()
        assertNotEquals(firstId, copy.id)
        assertEquals(listOf(link(copy.id, anchor), link(secondId), "https://example.com"),
            copy.notebook.page.strokes.map { it.linkUrl })
        assertEquals(anchor, copy.notebook.page.linkAnchor)
        assertTrue(copy.notebook.page.undo.isEmpty())
        assertTrue(copy.notebook.page.redo.isEmpty())
        assertEquals(original, result.books.first())
        assertEquals(original, source.selected)
    }

    @Test fun restoringLinkedNotebooksRetargetsTheWholeImportedSet() {
        val first = book(firstId, "A", link(firstId, anchor), link(secondId, anchor), link(externalId), "https://example.com")
        val second = book(secondId, "B", link(firstId), link(secondId, anchor))
        val backup = NotebookLibrary(listOf(first, second), secondId)
        val existing = NotebookLibrary(listOf(first.copy(name = "Existing A"), second.copy(name = "Existing B")), firstId)
        val restored = reload(existing.merge(backup))
        val a = restored.books[2]
        val b = restored.books[3]
        assertEquals(listOf(link(a.id, anchor), link(b.id, anchor), link(externalId), "https://example.com"),
            a.notebook.page.strokes.map { it.linkUrl })
        assertEquals(listOf(link(a.id), link(b.id, anchor)), b.notebook.page.strokes.map { it.linkUrl })
        assertEquals(existing.books, restored.books.take(2))
        assertEquals(firstId, restored.selectedId)
        assertEquals(first, backup.books.first())
    }

    @Test fun restoredUndoAndRedoCannotBringBackLinksToTheOriginalLibrary() {
        val page = NoteDocument(linkAnchor = anchor).add(ink(link(firstId, anchor)))
            .replace(mapOf(0 to ink(link(secondId, anchor)))).undoLast()
        val first = NamedNotebook(firstId, "History", Notebook(listOf(page)))
        val second = book(secondId, "Target")
        val restored = reload(NotebookLibrary().merge(NotebookLibrary(listOf(first, second), firstId)))
        val a = restored.books[0]
        val b = restored.books[1]
        val before = a.notebook.page
        assertEquals(link(a.id, anchor), before.strokes.single().linkUrl)
        val after = before.redoLast()
        assertEquals(link(b.id, anchor), after.strokes.single().linkUrl)
        assertEquals(before, after.undoLast())
        assertTrue(before.undoLast().strokes.isEmpty())
        assertEquals(before, before.undoLast().redoLast())
    }

    @Test fun linksStoredOnlyInDeletedObjectsAreRewrittenBeforeUndo() {
        val page = NoteDocument().add(ink(link(firstId, anchor))).erase(setOf(0))
        val source = NamedNotebook(firstId, "Erased", Notebook(listOf(page, NoteDocument(linkAnchor = anchor))))
        val restored = reload(NotebookLibrary().merge(NotebookLibrary(listOf(source), firstId))).selected!!
        assertTrue(restored.notebook.page.strokes.isEmpty())
        assertEquals(link(restored.id, anchor), restored.notebook.page.undoLast().strokes.single().linkUrl)
    }

    @Test fun restoringAfterOriginalWasDeletedKeepsPageTargetsReachable() {
        val first = book(firstId, "Removed original", link(firstId, anchor))
        val backup = NotebookLibrary(listOf(first), firstId)
        val restored = reload(backup.delete(firstId).merge(backup))
        val copy = restored.selected!!
        assertTrue(firstId in restored.deletedBookIds)
        assertNotEquals(firstId, copy.id)
        val address = copy.notebook.page.strokes.single().linkUrl!!
        val target = restored.books.single { it.id == notebookLinkId(address) }
        assertTrue(target.notebook.pages.any { it.linkAnchor == notebookLinkAnchor(address) })
    }

    @Test fun externalOnlyPagesKeepTheirExistingContentAndHistories() {
        val first = book(firstId, "External", link(externalId, anchor), "https://example.com")
        val result = NotebookLibrary().merge(NotebookLibrary(listOf(first), firstId))
        assertEquals(first.notebook, result.selected!!.notebook)
    }

    @Test fun syncConflictRecoveryLinksOpenTheRecoveredVersionAndDoNotMultiply() {
        val older = book(firstId, "Older", link(firstId, anchor)).copy(modified = 1)
        val newer = older.copy(name = "Newer", modified = 2,
            notebook = older.notebook.withPage(older.notebook.page.add(ink("https://example.com"))))
        val local = NotebookLibrary(listOf(older), firstId)
        val remote = NotebookLibrary(listOf(newer), firstId)
        val merged = reload(reconcileCloudLibrary(local, remote, null))
        val recovered = merged.books.single { it.id != firstId }
        assertEquals(link(recovered.id, anchor), recovered.notebook.page.strokes.single().linkUrl)
        assertEquals(older.notebook.page.strokes.single().linkUrl,
            merged.books.single { it.id == firstId }.notebook.page.strokes.first().linkUrl)
        val repeated = reconcileCloudLibrary(merged, remote, null)
        assertEquals(merged, repeated)
    }
}
