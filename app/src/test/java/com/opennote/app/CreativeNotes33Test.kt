package com.opennote.app

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.*
import org.junit.Test

class CreativeNotes33Test {
    @Test fun version17TextKeepsItsFillAndGetsZeroPaddingAndRounding() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeInt(0x4F4E4F54); writeInt(17); writeInt(123); writeFloat(3f)
            writeInt(DEFAULT_HIGHLIGHTER_COLOR); writeByte(0); writeBoolean(false)
            writeInt(0xFFFFFFFF.toInt()); writeInt(0xFFE0E0E0.toInt()); writeFloat(1f); writeFloat(1f)
            writeFloat(PAGE_WIDTH); writeFloat(PAGE_HEIGHT); writeBoolean(false); writeInt(0)
            writeInt(1); writeInt(123); writeFloat(28f); writeByte(InkTool.TEXT.ordinal)
            writeBoolean(false); writeByte(0); writeBoolean(false); writeUTF("Legacy text")
            writeInt(-1); writeBoolean(false); writeByte(0)
            repeat(4) { writeBoolean(false) }; writeByte(0); writeByte(0)
            writeBoolean(true); writeInt(0xFF77AADD.toInt())
            writeBoolean(false); writeFloat(1f); writeBoolean(false)
            writeInt(1); writeFloat(.5f); writeFloat(.5f); writeFloat(1f)
            writeInt(0); writeInt(0)
        }
        val ink = NoteCodec.read(bytes.toByteArray().inputStream()).strokes.single()
        assertEquals("Legacy text", ink.text)
        assertEquals(TextStyleSpec(background = 0xFF77AADD.toInt()), ink.textStyle)
    }
    @Test fun customTextBackgroundSurvivesSaveAndUndo() {
        val style = TextStyleSpec(background = 0x8077AADD.toInt(), backgroundRounding = .73f, padding = 25f)
        val ink = Ink(objectPoints(.1f, .2f, .6f, .5f), 123, 28f, InkTool.TEXT, text = "Creative notes", textStyle = style)
        val page = NoteDocument().add(ink).replace(mapOf(0 to ink.copy(textStyle = style.copy(padding = 10f))))
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(page, it) }.toByteArray()
        val loaded = NoteCodec.read(bytes.inputStream())
        assertEquals(page, loaded)
        assertEquals(10f, loaded.strokes.single().textStyle.padding)
        assertEquals(style, loaded.undoLast().strokes.single().textStyle)
    }

    @Test fun paddingAddsRoomAndDoesNotMakeNarrowLayoutsNegative() {
        val style = TextStyleSpec(padding = 30f)
        val page = PageSize()
        assertTrue(textBoxWidth("Creative notes", 28f, page, style) > textBoxWidth("Creative notes", 28f, page))
        assertTrue(textBoxHeight("Creative notes", 28f, .3f, page, style) > textBoxHeight("Creative notes", 28f, .3f, page))
        assertEquals(0f, style.inset(1f))
        assertTrue(8f - 2 * style.inset(8f) >= 1f)
    }

    @Test fun invalidBackgroundGeometryIsRejected() {
        for (padding in listOf(-1f, 41f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) { TextStyleSpec(padding = padding) }
        }
        for (radius in listOf(-.1f, 1.1f, Float.NaN)) {
            assertThrows(IllegalArgumentException::class.java) { TextStyleSpec(backgroundRounding = radius) }
        }
    }
}
