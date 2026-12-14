package com.opennote.app

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class BulkPageActionsTest {
    private fun id(value: String) = java.util.UUID.nameUUIDFromBytes(value.toByteArray()).toString()
    private fun page(label: String) = NoteDocument(heading = PageHeading(label), linkAnchor = id("page-$label"))
        .add(Ink(objectPoints(.1f,.1f,.4f,.2f), 1, 24f, InkTool.TEXT, text = label))
    private fun library(count: Int = 4): NotebookLibrary {
        val source = NamedNotebook("source", "Source", Notebook((1..count).map { page("$it") }, count - 1), modified = 1)
        val target = NamedNotebook("target", "Target", Notebook(listOf(page("Existing"))), modified = 1)
        return NotebookLibrary(listOf(source, target), source.id)
    }

    @Test fun deletingAllNinetyFivePagesLeavesOnlyFreshPaperAndPreservesItsSettings() {
        val pages = (1..95).map { page("$it") }
        val current = pages[10].copy(template = PageTemplate.GRID, pageSize = PageSize.millimeters(148f, 210f),
            paperStyle = PaperStyle(spacing = 1.5f), color = 123, width = 8f, bookmarked = true)
        val original = Notebook(pages.toMutableList().also { it[10] = current }, 10)
        val deleted = original.deletePages(pages.indices.toSet())
        assertEquals(1, deleted.pages.size)
        assertEquals(0, deleted.current)
        assertTrue(deleted.page.strokes.isEmpty() && deleted.page.undo.isEmpty() && deleted.page.redo.isEmpty())
        assertNull(deleted.page.heading); assertNull(deleted.page.linkAnchor); assertFalse(deleted.page.bookmarked)
        assertEquals(current.template, deleted.page.template)
        assertEquals(current.pageSize, deleted.page.pageSize)
        assertEquals(current.paperStyle, deleted.page.paperStyle)
        assertEquals(8f, deleted.page.width, 0f); assertEquals(123, deleted.page.color)
        assertEquals(95, original.pages.size)
    }

    @Test fun bulkReorderingKeepsSelectionOrderAndTheCurrentPageEvenForIdenticalPages() {
        val original = library().selected!!.notebook
        val moved = original.movePages(setOf(2, 0), 2)
        assertEquals(listOf("2", "4", "1", "3"), moved.pages.map { it.heading!!.title })
        assertEquals(1, moved.current)
        val blanks = Notebook(List(4) { NoteDocument() }, 2)
        assertEquals(3, blanks.movePages(setOf(0, 2), 2).current)
        assertSame(original, original.movePages(original.pages.indices.toSet(), 0))
        assertSame(original, original.movePages(setOf(0), 4))
        assertSame(original, original.movePages(setOf(-1, 4), 0))
    }

    @Test fun movingEveryPageToAnExistingBookKeepsAllPagesInOrderAndRoundTrips() {
        val original = library(95)
        val moved = original.moveNotebookPages("source", "target", (0 until 95).toSet(), 1, now = 2)
        assertEquals(1, moved.selected!!.notebook.pages.size)
        assertTrue(moved.selected!!.notebook.page.strokes.isEmpty())
        val target = moved.books.last().notebook
        assertEquals(listOf("Existing") + (1..95).map(Int::toString), target.pages.map { it.heading!!.title })
        assertSame(original.selected!!.notebook.pages[9], target.pages[10])
        val bytes = ByteArrayOutputStream().also { NotebookLibraryCodec.write(moved, it) }.toByteArray()
        assertEquals(moved, NotebookLibraryCodec.read(bytes.inputStream()))
    }

    @Test fun movingToANewNotebookDoesNotInsertAnExtraBlankPage() {
        val original = library()
        val moved = original.moveNotebookPages("source", "new", setOf(0, 1, 2, 3), 0, "Moved pages", now = 2)
        assertEquals(3, moved.books.size)
        assertEquals("source", moved.selectedId)
        assertEquals(4, moved.books.last().notebook.pages.size)
        assertEquals("Moved pages", moved.books.last().name)
        assertTrue(moved.selected!!.notebook.page.strokes.isEmpty())
    }

    @Test fun linksInOtherBooksAndErasedInkFollowOnlyTheMovedPage() {
        val original = library().let { value -> value.copy(
            books = value.books.map { it.copy(id = id(it.id)) }, selectedId = id("source")) }
        val link = page("Link").strokes.single().copy(linkUrl = "opennote://notebook/${id("source")}#${id("page-2")}")
        val stay = link.copy(linkUrl = "opennote://notebook/${id("source")}#${id("page-3")}")
        val observer = NamedNotebook("observer", "Links", Notebook(listOf(NoteDocument().add(link).add(stay).erase(setOf(0)))))
        val moved = original.copy(books = original.books + observer).moveNotebookPages(id("source"), id("target"), setOf(1), 0)
        val linked = moved.books.last().notebook.page
        assertEquals(stay.linkUrl, linked.strokes.single().linkUrl)
        assertEquals("opennote://notebook/${id("target")}#${id("page-2")}", linked.undoLast().strokes.first().linkUrl)
        assertEquals(id("page-2"), moved.books[1].notebook.pages.first().linkAnchor)
    }

    @Test fun invalidDestinationsAndCapacityNeverRemoveSourcePages() {
        val original = library()
        assertSame(original, original.moveNotebookPages("source", "missing", setOf(0), 0))
        assertSame(original, original.moveNotebookPages("source", "target", setOf(0), 99))
        val trash = original.copy(books = original.books.map { if (it.id == "target") it.copy(trashed = true) else it })
        assertSame(trash, trash.moveNotebookPages("source", "target", setOf(0), 0))
        val full = original.copy(books = original.books.map { if (it.id == "target")
            it.copy(notebook = Notebook(List(NotebookCodec.MAX_PAGES) { NoteDocument() })) else it })
        assertSame(full, full.moveNotebookPages("source", "target", setOf(0), 0))
        val collision = original.copy(books = original.books.map { if (it.id == "target")
            it.copy(notebook = Notebook(listOf(page("1")))) else it })
        assertSame(collision, collision.moveNotebookPages("source", "target", setOf(0), 0))
    }
}
