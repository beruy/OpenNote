package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class NotebookTest {
    @Test fun duplicateCopiesContentAndTemplateButStartsIndependentHistory() {
        val original = NoteDocument(template = PageTemplate.GRID).add(ink)
        val book = Notebook(listOf(original, NoteDocument())).duplicatePage(0)
        assertEquals(3, book.pages.size)
        assertEquals(1, book.current)
        assertEquals(original.strokes, book.page.strokes)
        assertEquals(original.template, book.page.template)
        assertTrue(book.page.undo.isEmpty() && book.page.redo.isEmpty())
        val edited = book.withPage(book.page.erase(setOf(0)))
        assertEquals(original, edited.pages[0])
        assertTrue(edited.pages[1].strokes.isEmpty())
        assertEquals(book, decode(encode(book)))
    }

    @Test fun movingSelectedPagePreservesInkHistoryAndCurrentPage() {
        val pages = listOf(NoteDocument().add(ink), NoteDocument(template = PageTemplate.GRID), NoteDocument())
        val moved = Notebook(pages, 0).movePage(0, 2)
        assertEquals(listOf(pages[1], pages[2], pages[0]), moved.pages)
        assertEquals(2, moved.current)
        assertEquals(pages[0], moved.page)
        assertEquals(moved, decode(encode(moved)))
    }

    @Test fun movingOtherPagesKeepsCurrentPageEvenWhenPagesAreIdentical() {
        val book = Notebook(List(4) { NoteDocument() }, 2)
        assertEquals(1, book.movePage(0, 3).current)
        assertEquals(3, book.movePage(3, 0).current)
        assertEquals(2, book.movePage(0, 1).current)
    }

    @Test fun invalidPageOperationsDoNothing() {
        val book = Notebook()
        assertSame(book, book.movePage(0, 0))
        assertSame(book, book.movePage(0, 1))
        assertSame(book, book.duplicatePage(-1))
        val full = Notebook(List(NotebookCodec.MAX_PAGES) { NoteDocument() })
        assertSame(full, full.duplicatePage(0))
    }

    private val ink = Ink(listOf(InkPoint(0.2f, 0.2f), InkPoint(0.3f, 0.3f)), 0, 2f)
    private fun encode(notebook: Notebook) = ByteArrayOutputStream().also { NotebookCodec.write(notebook, it) }.toByteArray()
    private fun decode(bytes: ByteArray) = NotebookCodec.read(ByteArrayInputStream(bytes))

    @Test fun newPageIsBlankAndInheritsTemplateAndPenSettings() {
        val first = NoteDocument(color = 7, width = 4f, highlighterColor = 9, template = PageTemplate.GRID).add(ink)
        val book = Notebook(listOf(first)).addPageAfterCurrent()
        assertEquals(2, book.pages.size)
        assertEquals(1, book.current)
        assertTrue(book.page.strokes.isEmpty() && book.page.undo.isEmpty())
        assertEquals(PageTemplate.GRID, book.page.template)
        assertEquals(listOf(7, 9), listOf(book.page.color, book.page.highlighterColor))
        assertEquals(4f, book.page.width, 0f)
    }

    @Test fun pageIsInsertedAfterCurrent() {
        val book = Notebook(listOf(NoteDocument().add(ink), NoteDocument())).addPageAfterCurrent()
        assertEquals(1, book.current)
        assertTrue(book.pages[1].strokes.isEmpty())
        assertEquals(listOf(ink), book.pages[0].strokes)
    }

    @Test fun undoHistoryStaysWithItsPage() {
        val book = Notebook(listOf(NoteDocument().add(ink))).addPageAfterCurrent()
        assertTrue(book.page.undo.isEmpty())
        assertEquals(listOf(ink), book.goTo(0).page.strokes)
        assertTrue(book.goTo(0).page.undo.isNotEmpty())
    }

    @Test fun switchingPagesCarriesPenSettings() {
        val book = Notebook(listOf(NoteDocument(), NoteDocument(color = 1)), current = 1)
            .let { it.withPage(it.page.copy(color = 5, width = 8f)) }
        val back = book.goTo(0)
        assertEquals(5, back.page.color)
        assertEquals(8f, back.page.width, 0f)
        assertSame(book, book.goTo(1))
        assertSame(book, book.goTo(9))
    }

    @Test fun deleteShowsNeighbourAndOnlyPageCannotBeDeleted() {
        val three = Notebook(listOf(NoteDocument(color = 1), NoteDocument(color = 2).add(ink), NoteDocument(color = 3)), 2)
        val deleted = three.deleteCurrent()
        assertEquals(2, deleted.pages.size)
        assertEquals(1, deleted.current)
        assertEquals(listOf(ink), deleted.page.strokes)
        assertEquals(3, deleted.page.color)
        val single = Notebook()
        assertSame(single, single.deleteCurrent())
    }

    @Test fun notebookRoundTripsPagesAndCurrentPage() {
        val book = Notebook(listOf(NoteDocument().add(ink), NoteDocument(template = PageTemplate.LINED).add(ink).undoLast()), 1)
        assertEquals(book, decode(encode(book)))
    }

    @Test fun damagedNotebookIsRejected() {
        val bytes = encode(Notebook(listOf(NoteDocument().add(ink), NoteDocument())))
        assertThrows(Exception::class.java) { decode(bytes.copyOf(bytes.size - 1)) }
        assertThrows(IllegalArgumentException::class.java) { decode(bytes + byteArrayOf(0)) }
        val badCurrent = bytes.copyOf().also { it[15] = 5 }
        assertThrows(IllegalArgumentException::class.java) { decode(badCurrent) }
    }
}
