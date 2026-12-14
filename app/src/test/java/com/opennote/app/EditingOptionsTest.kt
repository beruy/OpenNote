package com.opennote.app

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.*
import org.junit.Test

class EditingOptionsTest {
    private val box = listOf(InkPoint(0.1f,0.1f),InkPoint(0.9f,0.1f),InkPoint(0.9f,0.9f),InkPoint(0.1f,0.9f))
    private val line = Ink(listOf(InkPoint(0.2f,0.2f),InkPoint(0.8f,0.8f)),123,3f)
    private fun reload(note: NoteDocument): NoteDocument {
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(note,it) }.toByteArray()
        return NoteCodec.read(bytes.inputStream())
    }
    @Test fun richTextSurvivesHistoryCopyAndReload() {
        val style = TextStyleSpec(true,true,true,true,TextFont.MONO,TextAlignment.RIGHT,0xFFFFF3B0.toInt())
        val text = line.copy(tool = InkTool.TEXT,text = "Styled text",textStyle = style)
        val note = NoteDocument().add(text).transform(setOf(0),0.01f,0f,0.5f)
        assertEquals(note,reload(note))
        assertEquals(style,reload(note).undoLast().strokes.single().textStyle)
        assertEquals(style,note.strokes.single().textStyle)
    }
    @Test fun legacyVersionEightInkKeepsDefaultTextStyle() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeInt(0x4F4E4F54);writeInt(8);writeInt(123);writeFloat(3f)
            writeInt(DEFAULT_HIGHLIGHTER_COLOR);writeByte(0);writeBoolean(false);writeInt(0)
            writeInt(1);writeInt(123);writeFloat(3f);writeByte(InkTool.TEXT.ordinal)
            writeBoolean(false);writeByte(0);writeBoolean(false);writeUTF("Legacy text")
            writeInt(-1);writeBoolean(false);writeByte(0)
            writeInt(1);writeFloat(0.5f);writeFloat(0.5f);writeFloat(1f)
            writeInt(0);writeInt(0)
        }
        val note = NoteCodec.read(bytes.toByteArray().inputStream())
        assertEquals(TextStyleSpec(),note.strokes.single().textStyle)
        assertEquals("Legacy text",note.strokes.single().text)
    }
    @Test fun categoryFiltersDoNotSelectProtectedOrDisabledInk() {
        val text = line.copy(tool = InkTool.TEXT,text = "text")
        val locked = line.copy(locked = true)
        val options = SelectionOptions(categories = setOf(InkCategory.TEXT))
        assertEquals(setOf(1),selectByLasso(listOf(line,text,locked),box,options))
        assertTrue(selectByLasso(listOf(line,text),box,options.copy(categories = emptySet())).isEmpty())
    }
    @Test fun fullContainmentRejectsCrossingStrokeAndIncludesBoundary() {
        val crossing = line.copy(points = line.points + InkPoint(1f,0.8f))
        assertEquals(setOf(0),selectByLasso(listOf(crossing),box))
        assertTrue(selectByLasso(listOf(crossing),box,SelectionOptions(fullyContained = true)).isEmpty())
        assertEquals(setOf(0),selectByLasso(listOf(line.copy(points = box)),box,SelectionOptions(fullyContained = true)))
    }
    @Test fun fullContainmentRejectsLineCrossingConcaveLasso() {
        val concave = listOf(InkPoint(0f,0f),InkPoint(1f,0f),InkPoint(1f,1f),InkPoint(0.7f,1f),
            InkPoint(0.7f,0.4f),InkPoint(0.3f,0.4f),InkPoint(0.3f,1f),InkPoint(0f,1f))
        val bridge = line.copy(points = listOf(InkPoint(0.1f,0.8f),InkPoint(0.9f,0.8f)))
        assertTrue(selectByLasso(listOf(bridge),concave,SelectionOptions(fullyContained = true)).isEmpty())
    }
    @Test fun rectangleWorksInBothDragDirections() {
        val forward = selectionPolygon(listOf(InkPoint(0.1f,0.1f),InkPoint(0.9f,0.9f)),true)
        val reverse = selectionPolygon(listOf(InkPoint(0.9f,0.9f),InkPoint(0.1f,0.1f)),true)
        assertEquals(forward,reverse)
        assertEquals(setOf(0),selectByLasso(listOf(line),reverse))
    }
    @Test fun searchReportsCorrectPageObjectAndExcerpt() {
        val first = NoteDocument().add(line.copy(tool = InkTool.TEXT,text = "A physics note"))
        val second = NoteDocument().add(line).add(line.copy(tool = InkTool.TEXT,text = "PHYSICS\nsecond match"))
        val book = Notebook(listOf(first,second))
        val results = book.searchText(" physics ")
        assertEquals(listOf(0,1),results.map { it.pageIndex })
        assertEquals(listOf(0,1),results.map { it.objectIndex })
        assertFalse(results.last().excerpt.contains('\n'))
        assertTrue(book.searchText(" ").isEmpty())
    }
    @Test fun insertsAtBeginningBeforeCurrentAndEndWithoutLosingPages() {
        val original = NoteDocument(template = PageTemplate.GRID).add(line)
        val book = Notebook(listOf(original))
        val beginning = book.insertPage(0)
        assertEquals(0,beginning.current);assertEquals(original,beginning.pages[1])
        assertEquals(PageTemplate.GRID,beginning.page.template)
        val appended = beginning.insertPage(2,PageTemplate.MUSIC)
        assertEquals(2,appended.current);assertEquals(PageTemplate.MUSIC,appended.page.template)
        assertEquals(original,appended.pages[1])
        assertEquals(appended,appended.insertPage(-1))
        assertEquals(appended,appended.insertPage(4))
    }
    @Test fun paperStylePersistsAndInsertedPagesInheritIt() {
        val style = PaperStyle(0xFFFFF8DC.toInt(),0xFF535B6C.toInt(),1.8f)
        val note = NoteDocument(paperStyle = style).add(line)
        assertEquals(note,reload(note))
        assertEquals(style,Notebook(listOf(note)).insertPage(0).page.paperStyle)
        assertThrows(IllegalArgumentException::class.java) { PaperStyle(spacing = Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { PaperStyle(spacing = 0f) }
    }
    @Test fun pageRangesAreBoundedDeduplicatedAndRejectInvalidInput() {
        assertEquals(listOf(0,1,2,4),parsePageRange("1-3, 5,2",5))
        listOf("", "0", "6", "3-1", "1-99999999999", "1,", "abc", "-1").forEach {
            assertNull("Must reject $it",parsePageRange(it,5))
        }
    }
    @Test fun bulkDeleteKeepsTheCorrectSurvivingPageOrLeavesFreshPaper() {
        val pages = (0..4).map { NoteDocument().add(line.copy(color = it)) }
        val book = Notebook(pages,2)
        val deleted = book.deletePages(setOf(0,2))
        assertEquals(listOf(pages[1],pages[3],pages[4]),deleted.pages)
        assertEquals(1,deleted.current)
        val last = book.deletePages(setOf(2,3,4))
        assertEquals(1,last.current)
        assertEquals(1,book.deletePages((0..4).toSet()).pages.size)
        assertTrue(book.deletePages((0..4).toSet()).page.strokes.isEmpty())
        assertEquals(book,book.deletePages(setOf(-1,5)))
    }
    @Test fun mediaRotationKeepsCornerOrderStyleAndUndoAcrossReload() {
        val text = Ink(listOf(InkPoint(0.3f,0.3f),InkPoint(0.6f,0.3f),InkPoint(0.6f,0.5f),InkPoint(0.3f,0.5f)),
            123,28f,InkTool.TEXT,text = "Rotated",textStyle = TextStyleSpec(bold = true))
        val note = NoteDocument().add(text)
        val rotated = note.rotateObjects(setOf(0),90f)
        assertEquals(text.textStyle,rotated.strokes.single().textStyle)
        assertTrue(rotated.strokes.single().points[1].y > rotated.strokes.single().points[0].y)
        assertEquals(rotated,reload(rotated))
        assertEquals(note.strokes,rotated.undoLast().strokes)
    }
    @Test fun rotatedShapeRetainsEditableDefinitionInStepWithOutline() {
        val spec = ShapeSpec(ShapeKind.ELLIPSE,listOf(InkPoint(0.3f,0.3f),InkPoint(0.6f,0.5f)))
        val ink = line.copy(tool = InkTool.SHAPE,shape = spec,points = spec.outline(3f))
        val rotated = NoteDocument().add(ink).rotateObjects(setOf(0),90f).strokes.single()
        rotated.points.zip(rotated.shape!!.outline(rotated.width)).forEach { (a,b) ->
            assertEquals(a.x,b.x,0.00001f);assertEquals(a.y,b.y,0.00001f)
        }
    }
    @Test fun rotationProtectsLockedInkAndRefusesOversizeSelection() {
        val locked = NoteDocument().add(line.copy(locked = true))
        assertEquals(locked,locked.rotateObjects(setOf(0),90f))
        val tall = NoteDocument().add(line.copy(points = listOf(InkPoint(0.5f,0f),InkPoint(0.5f,1f))))
        assertEquals(tall,tall.rotateObjects(setOf(0),90f))
        assertEquals(tall,tall.rotateObjects(setOf(0),Float.NaN))
    }
}
