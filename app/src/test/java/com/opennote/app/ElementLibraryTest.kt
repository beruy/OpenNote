package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class ElementLibraryTest {
    private val size = PageSize()
    private fun pageWithFoldedNote(): NoteDocument {
        val sticky = stickyNote(InkPoint(.5f, .4f), size).withStickyAuthor("Berna")
        val writing = Ink(listOf(InkPoint(.45f, .38f), InkPoint(.55f, .42f)), 0xff123456.toInt(), 3f)
        val outside = Ink(listOf(InkPoint(.85f, .8f), InkPoint(.9f, .85f)), 0, 2f)
        return NoteDocument(strokes = listOf(sticky.foldedSticky(size), writing, outside), pageSize = size)
    }

    @Test fun savingFoldedNoteAlsoKeepsItsHiddenWriting() {
        val page = pageWithFoldedNote()
        assertEquals(setOf(1), hiddenByFoldedStickies(page.strokes))
        val element = elementFromSelection("Note", page, setOf(0))!!
        assertEquals(2, element.content.strokes.size)
        assertEquals(setOf(1), hiddenByFoldedStickies(element.content.strokes))
        val bytes = ByteArrayOutputStream().also { ElementLibraryCodec.write(listOf(element), it) }.toByteArray()
        val loaded = ElementLibraryCodec.read(ByteArrayInputStream(bytes)).single()
        val inserted = loaded.placedOn(PageSize(1400f, 1000f), InkPoint(.5f, .5f))
        assertEquals(2, inserted.size)
        assertEquals("Berna", inserted[0].stickyAuthor)
        assertEquals(setOf(1), hiddenByFoldedStickies(inserted))
        val opened = inserted[0].unfoldedSticky()
        val openPage = NoteDocument(strokes = listOf(opened, inserted[1]))
        assertTrue(hiddenByFoldedStickies(openPage.strokes).isEmpty())
        assertEquals(setOf(1), containedObjects(openPage.strokes, 0))
        val width = (opened.points[1].x - opened.points[0].x) * 1400f
        assertEquals(STICKY_SIZE_MM * 1000f / 210f, width, .001f)
    }

    @Test fun emptyFoldedNoteRetainsPaperSizeRatherThanOnlyMarkerSize() {
        val folded = pageWithFoldedNote().strokes.first()
        val element = elementFromSelection("Empty", NoteDocument(strokes = listOf(folded)), setOf(0))!!
        assertTrue(element.content.pageSize.width > STICKY_SIZE_MM * 1000f / 210f)
        val inserted = element.placedOn(size, InkPoint(.5f, .5f)).single().unfoldedSticky()
        assertEquals(STICKY_SIZE_MM / size.widthMm, inserted.points[1].x - inserted.points[0].x, .00001f)
    }

    @Test fun clipboardReframingKeepsHiddenInkInsideTheFoldedPaper() {
        val before = pageWithFoldedNote()
        val after = before.withPageSize(PageSize(600f, 1000f))
        assertEquals(setOf(1), hiddenByFoldedStickies(after.strokes))
        val open = after.strokes[0].unfoldedSticky()
        assertEquals("Berna", open.stickyAuthor)
        assertEquals(setOf(1), containedObjects(listOf(open, after.strokes[1]), 0))
        val reframedAgain = after.withPageSize(size)
        assertEquals(setOf(1), hiddenByFoldedStickies(reframedAgain.strokes))
        assertEquals("Berna", reframedAgain.strokes[0].unfoldedSticky().stickyAuthor)
    }

    @Test fun savingContainerAlsoKeepsEditableShapesAndText() {
        val sticky = stickyNote(InkPoint(.5f, .4f), size)
        val shape = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(.4f, .35f), InkPoint(.45f, .4f)))
        val square = Ink(shape.outline(3f, size), 0xff000000.toInt(), 3f, InkTool.SHAPE, shape)
        val text = Ink(objectPoints(.46f, .35f, .58f, .4f), 0xff000000.toInt(), 20f, InkTool.TEXT, text = "Task")
        val page = NoteDocument(strokes = listOf(sticky, square, text))
        val element = elementFromSelection("Checklist", page, setOf(0))!!
        val inks = element.placedOn(size, InkPoint(.5f, .5f))
        assertEquals(listOf(InkTool.STICKY, InkTool.SHAPE, InkTool.TEXT), inks.map { it.tool })
        assertEquals(ShapeKind.RECTANGLE, inks[1].shape!!.kind)
        assertEquals("Task", inks[2].text)
        assertEquals(setOf(1, 2), containedObjects(inks, 0))
    }
}
