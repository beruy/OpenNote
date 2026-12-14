package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PageLayersTest {
    private val page = PageSize()
    private fun picture(name: String, left: Float = .1f) = Ink(objectPoints(left, .1f, left + .3f, .4f), 0, 1f, InkTool.IMAGE, image = name)
    private fun stroke() = Ink(listOf(InkPoint(.5f, .5f), InkPoint(.6f, .6f)), 0, 3f)
    private fun names(doc: NoteDocument) = doc.layerEntries().map { doc.strokes[it.index].image }

    @Test fun layersListObjectsTopFirstWithoutHandwriting() {
        val doc = NoteDocument(pageSize = page).add(picture("a")).add(stroke()).add(picture("b")).add(picture("c"))
        assertEquals(listOf("c", "b", "a"), names(doc))
        assertEquals("Picture", doc.layerEntries().first().label)
    }

    @Test fun oneStepUpPassesOnlyTheNextObject() {
        val doc = NoteDocument(pageSize = page).add(picture("a")).add(stroke()).add(picture("b")).add(picture("c"))
        val moved = doc.moveLayer(0, up = true)
        assertEquals(listOf("c", "a", "b"), names(moved))
        // The handwriting between them keeps its place below the moved picture's new neighbour.
        assertEquals(InkTool.PEN, moved.strokes[0].tool)
        val down = moved.moveLayer(moved.strokes.indexOfFirst { it.image == "c" }, up = false)
        assertEquals(listOf("a", "c", "b"), names(down))
    }

    @Test fun endsAndLockedObjectsDoNotMove() {
        val doc = NoteDocument(pageSize = page).add(picture("a")).add(picture("b").copy(locked = true))
        assertSame(doc, doc.moveLayer(1, up = true))
        assertSame(doc, doc.moveLayer(0, up = false))
        assertSame(doc, doc.moveLayer(1, up = false))
    }

    @Test fun writingOnAStickyNoteMovesWithIt() {
        val sticky = stickyNote(InkPoint(.5f, .4f), page)
        val doc = NoteDocument(pageSize = page).add(sticky)
            .add(Ink(listOf(InkPoint(.48f, .4f), InkPoint(.52f, .41f)), 0, 3f))
            .add(picture("over", left = .6f))
        // The writing on the note is not a layer of its own.
        assertEquals(listOf(2, 0), doc.layerEntries().map { it.index })
        val moved = doc.moveLayer(0, up = true)
        assertEquals(listOf(InkTool.IMAGE, InkTool.STICKY, InkTool.PEN), moved.strokes.map { it.tool })
    }

    @Test fun pdfPagesAndFileCardsAreNamed() {
        val id = java.util.UUID.randomUUID().toString()
        val doc = NoteDocument(pageSize = page).add(picture(PdfSource(id, 2).encode()))
            .add(picture("card").copy(text = attachedFileText(AttachedFile("Plan.docx", "application/octet-stream", 10))))
        assertEquals(listOf("File: Plan.docx", "PDF page 3"), doc.layerEntries().map { it.label })
    }
}
