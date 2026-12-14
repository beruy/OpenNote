package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PasteOntoTest {
    private val page = PageSize()

    @Test fun pastedWritingLandsOnTheNoteAndBelongsToIt() {
        val sticky = stickyNote(InkPoint(.5f, .5f), page)
        val writing = Ink(listOf(InkPoint(.05f, .05f), InkPoint(.15f, .1f)), 0, 3f)
        val area = selectionBounds(listOf(sticky), setOf(0))!!
        val pasted = pastedOnto(listOf(writing), area)
        val doc = NoteDocument(pageSize = page).add(sticky).addAll(pasted)
        assertEquals(setOf(1), containedObjects(doc.strokes, 0))
        val box = selectionBounds(pasted, setOf(0))!!
        assertEquals((area.minX + area.maxX) / 2, (box.minX + box.maxX) / 2, 1e-4f)
        assertEquals((area.minY + area.maxY) / 2, (box.minY + box.maxY) / 2, 1e-4f)
    }

    @Test fun largeContentShrinksToFitTheNote() {
        val sticky = stickyNote(InkPoint(.5f, .5f), page)
        val picture = Ink(objectPoints(.05f, .05f, .95f, .6f), 0, 1f, InkTool.IMAGE, image = "x")
        val area = selectionBounds(listOf(sticky), setOf(0))!!
        val box = selectionBounds(pastedOnto(listOf(picture), area), setOf(0))!!
        assertTrue(box.maxX - box.minX <= (area.maxX - area.minX) * 0.9f + 1e-4f)
        assertTrue(box.maxY - box.minY <= (area.maxY - area.minY) * 0.9f + 1e-4f)
        assertTrue(box.minX >= area.minX && box.maxX <= area.maxX && box.minY >= area.minY && box.maxY <= area.maxY)
    }

    @Test fun theSelectedContainerIsFoundWithItsWriting() {
        val sticky = stickyNote(InkPoint(.5f, .5f), page)
        val doc = NoteDocument(pageSize = page).add(sticky).add(Ink(listOf(InkPoint(.5f, .5f), InkPoint(.52f, .5f)), 0, 3f))
        assertEquals(0, selectedContainer(doc.strokes, setOf(0, 1)))
        assertNull(selectedContainer(doc.strokes, setOf(1)))
        val folded = doc.toggleSticky(0)
        assertNull(selectedContainer(folded.strokes, setOf(0)))
    }
}
