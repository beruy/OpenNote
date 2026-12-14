package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class StudentWalkthroughTest {
    private val size = PageSize(1000f, 1000f)
    private fun image(w: Float = .8f, h: Float = .4f) = Ink(objectPoints(.1f, .1f, .1f+w, .1f+h), 0, 1f,
        InkTool.IMAGE, image = "synthetic")

    @Test fun importedImageBecomesAnAspectCorrectProtectedWritablePage() {
        val page = imageNotebookPage(image(), size)
        assertEquals(500f, page.pageSize.height, .001f)
        val background = page.strokes.single()
        assertTrue(background.locked && background.isBackground)
        assertTrue(page.undo.isEmpty())
        assertEquals(objectPoints(0f, 0f, 1f, 1f), background.points)
        val writing = Ink(listOf(InkPoint(.2f, .2f), InkPoint(.5f, .4f)), 123, 3f)
        assertEquals(listOf(background), page.add(writing).undoLast().strokes)
        assertThrows(IllegalArgumentException::class.java) { imageNotebookPage(writing) }
    }

    @Test fun extremeImageRatiosLetterboxWithoutStretching() {
        val source = image(.8f, .001f)
        val page = imageNotebookPage(source, size)
        assertEquals(100f, page.pageSize.height, 0f)
        val box = selectionBounds(page.strokes, setOf(0))!!
        val ratio = (box.maxY-box.minY)*page.pageSize.height / ((box.maxX-box.minX)*page.pageSize.width)
        assertEquals(.001f/.8f, ratio, .000001f)
    }

    @Test fun currentPageScopePreservesOtherPagesAndKeepsBackgroundUnlessRequested() {
        val first = NoteDocument(template = PageTemplate.LINED)
        val second = imageNotebookPage(image(), size)
        val book = Notebook(listOf(first, second), current = 1)
        val paper = PaperStyle(color = 0xffffddcc.toInt())
        val changed = book.withPageAppearance(PageTemplate.GRID, paper, second.pageSize, false)
        assertSame(first, changed.pages[0]); assertEquals(1, changed.current)
        assertEquals(PageTemplate.GRID, changed.page.template)
        assertEquals(second.strokes, changed.page.strokes)
        val removed = book.withPageAppearance(PageTemplate.GRID, paper, second.pageSize, false, true)
        assertTrue(removed.page.strokes.isEmpty()); assertSame(first, removed.pages[0])
    }

    @Test fun wholeNotebookScopeAppliesAppearanceToEveryPageWithoutRemovingInk() {
        val ink = Ink(listOf(InkPoint(.2f, .2f)), 123, 3f)
        val book = Notebook(listOf(NoteDocument(strokes = listOf(ink), pageSize = size), NoteDocument(pageSize = size)))
        val style = PaperStyle(color = 0xfffaffee.toInt(), spacing = 1.5f, lineWidth = 2f)
        val changed = book.withPageAppearance(PageTemplate.DOTTED, style, size, true)
        assertTrue(changed.pages.all { it.template == PageTemplate.DOTTED && it.paperStyle == style })
        assertEquals(book.page.strokes, changed.page.strokes)
        val output = ByteArrayOutputStream().also { NotebookCodec.write(changed, it) }
        assertEquals(changed, NotebookCodec.read(output.toByteArray().inputStream()))
    }

    @Test fun penAndBrushGalleriesAreDisjointAndOldStylesRetainTheirMeaning() {
        assertEquals(listOf(PenStyle.NATURAL, PenStyle.BALL, PenStyle.CALLIGRAPHY), drawingStyles(false))
        assertTrue(PenStyle.BRUSH in drawingStyles(true))
        assertTrue(PenStyle.PENCIL in drawingStyles(true))
        assertTrue(drawingStyles(false).intersect(drawingStyles(true).toSet()).isEmpty())
        assertEquals(PenStyle.entries.toSet(), (drawingStyles(false)+drawingStyles(true)).toSet())
        assertEquals(3, PenStyle.BRUSH.ordinal)
        assertTrue(ToolboxItem.BRUSH in decodeToolboxOrder("PEN,ERASER"))
    }

    @Test fun imageBatchPreservesOrderAndRejectsInvalidCountsBeforeReading() {
        var reads = 0
        val reader: (Int) -> Ink = { index -> reads++; image().copy(image = "page-$index") }
        assertThrows(IllegalArgumentException::class.java) { imageNotebook(emptyList(), reader) }
        assertThrows(IllegalArgumentException::class.java) { imageNotebook((1..21).toList(), reader) }
        assertEquals(0, reads)
        val book = imageNotebook(listOf(3, 1, 2), reader)
        assertEquals(listOf("page-3", "page-1", "page-2"), book.pages.map { it.strokes.single().image })
        assertEquals(3, reads)
    }
}
