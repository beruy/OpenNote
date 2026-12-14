package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class HighlighterTipTest {
    private val marker = Ink(listOf(InkPoint(.4f,.5f),InkPoint(.6f,.5f)),0x80FFFF00.toInt(),100f,
        InkTool.HIGHLIGHTER,highlighterSquareTip = true)
    @Test fun tipPersistsInInkUndoRedoAndNestedNotebook() {
        val original = NoteDocument().add(marker)
        val page = original.replace(mapOf(0 to marker.copy(highlighterSquareTip=false)))
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(page,it) }.toByteArray()
        val restored = NoteCodec.read(bytes.inputStream())
        assertEquals(page,restored)
        assertTrue(restored.undoLast().strokes.single().highlighterSquareTip)
        assertFalse(restored.undoLast().redoLast().strokes.single().highlighterSquareTip)
        val book = Notebook(listOf(original,page))
        val saved = ByteArrayOutputStream().also { NotebookCodec.write(book,it) }.toByteArray()
        assertEquals(book,NotebookCodec.read(saved.inputStream()))
    }
    @Test fun previousVersion18HighlightersRetainRoundTips() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeInt(0x4F4E4F54);writeInt(18);writeInt(0);writeFloat(3f)
            writeInt(DEFAULT_HIGHLIGHTER_COLOR);writeByte(0);writeBoolean(false)
            writeInt(-1);writeInt(0);writeFloat(1f);writeFloat(1f)
            writeFloat(PAGE_WIDTH);writeFloat(PAGE_HEIGHT);writeBoolean(false);writeInt(0)
            writeInt(1);writeInt(marker.color);writeFloat(marker.width);writeByte(InkTool.HIGHLIGHTER.ordinal)
            writeBoolean(false);writeByte(0);writeBoolean(false);writeUTF("")
            writeInt(-1);writeBoolean(false);writeByte(0)
            repeat(4) { writeBoolean(false) };writeByte(0);writeByte(0);writeBoolean(false)
            writeFloat(0f);writeFloat(0f);writeBoolean(false);writeFloat(1f);writeBoolean(false)
            writeInt(1);writeFloat(.5f);writeFloat(.5f);writeFloat(1f)
            writeInt(0);writeInt(0)
        }
        assertFalse(NoteCodec.read(bytes.toByteArray().inputStream()).strokes.single().highlighterSquareTip)
    }
    @Test fun squareTipCornersCanBeErasedAndMovingKeepsTip() {
        val corner = InkPoint(648f,548f)
        assertTrue(marker.hitByEraser(corner,corner,1000f,1000f,1f))
        assertFalse(marker.copy(highlighterSquareTip=false).hitByEraser(corner,corner,1000f,1000f,1f))
        assertTrue(marker.copy(points=marker.points.map { it.copy(x=it.x+.1f) }).highlighterSquareTip)
        val far = InkPoint(660f,560f)
        assertFalse(marker.hitByEraser(far,far,1000f,1000f,1f))
    }
}
