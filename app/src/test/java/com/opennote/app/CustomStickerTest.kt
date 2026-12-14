package com.opennote.app

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class CustomStickerTest {
    private val page = PageSize(1000f, 1000f)
    private val outline = Ink(listOf(InkPoint(.3f, .3f, .4f), InkPoint(.5f, .5f, .9f)),
        0xFF18243B.toInt(), 19f, penStyle = PenStyle.OIL)
    private val color = outline.copy(color = 0xFF77AADD.toInt(), width = 12f, penStyle = PenStyle.WATERCOLOR)

    @Test fun customStickerKeepsEditableBrushesAndPressureAfterLibraryReload() {
        val original = NoteDocument(strokes = listOf(outline, color), pageSize = page)
        val element = elementFromSelection("My cat", original, setOf(0, 1))!!.asSticker()
        val bytes = ByteArrayOutputStream().also { ElementLibraryCodec.write(listOf(element), it) }.toByteArray()
        val loaded = ElementLibraryCodec.read(bytes.inputStream()).single()
        assertEquals(element, loaded)
        assertEquals(listOf(PenStyle.OIL, PenStyle.WATERCOLOR), loaded.content.strokes.map { it.penStyle })
        assertEquals(.4f, loaded.content.strokes[0].points.first().pressure)
        assertEquals(.9f, loaded.content.strokes[0].points.last().pressure)
        assertEquals(1, loaded.content.strokes.map { it.groupId }.distinct().size)
        assertNotNull(loaded.content.strokes.first().groupId)
        assertEquals(listOf(outline, color), original.strokes)
    }

    @Test fun copiesAreIndependentGroupsAndEachInsertionHasOneUndoStep() {
        val element = elementFromSelection("Sticker", NoteDocument(strokes = listOf(outline, color), pageSize = page), setOf(0, 1))!!.asSticker()
        val first = element.placedOn(page, InkPoint(.3f, .3f)).withFreshGroups()
        val second = element.placedOn(page, InkPoint(.7f, .7f)).withFreshGroups()
        assertNotEquals(first[0].groupId, second[0].groupId)
        val note = NoteDocument(pageSize = page).addAll(first).addAll(second)
        assertEquals(setOf(0, 1), withContents(note.strokes, setOf(0)))
        assertEquals(setOf(2, 3), withContents(note.strokes, setOf(2)))
        assertEquals(first, note.undoLast().strokes)
        assertTrue(note.undoLast().undoLast().strokes.isEmpty())
        assertEquals(4, note.ungroupObjects(setOf(0)).strokes.size)
    }

    @Test fun searchKeepsTheOriginalLibraryIndices() {
        val a = LibraryElement("Cat with book", NoteDocument())
        val b = LibraryElement("Flower", NoteDocument())
        val c = LibraryElement("Cat with pencil", NoteDocument())
        assertEquals(listOf(0, 2), findCustomStickers(listOf(a, b, c), " CAT ").map { it.index })
        assertEquals(listOf(1), findCustomStickers(listOf(a, b, c), "flower").map { it.index })
        assertTrue(findCustomStickers(listOf(a), "dog").isEmpty())
    }

    @Test fun wideBrushHalosHaveEnoughRoomInTheSavedFrame() {
        val ink = outline.copy(width = 40f, penStyle = PenStyle.GLOW)
        val element = elementFromSelection("Glow", NoteDocument(strokes = listOf(ink), pageSize = page), setOf(0))!!
        val first = element.content.strokes.single().points.first()
        assertTrue(first.x * element.content.pageSize.width >= ink.visualStrokeWidth / 2)
        assertTrue(first.y * element.content.pageSize.height >= ink.visualStrokeWidth / 2)
    }
}
