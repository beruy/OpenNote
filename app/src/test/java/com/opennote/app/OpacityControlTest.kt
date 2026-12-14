package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class OpacityControlTest {
    @Test fun opacityAndRgbEditsKeepTheOtherComponent() {
        assertEquals(0x70123456,withInkOpacity(0xFF123456.toInt(),.44f))
        assertEquals(0x70ABCDEF,withInkRgb(0x70123456,0xFFABCDEF.toInt()))
        assertEquals(0x00123456,withInkOpacity(0xFF123456.toInt(),-1f))
        assertEquals(0xFF123456.toInt(),withInkOpacity(0x00123456,2f))
    }
    @Test fun penOpacityAndPresetSurviveSavingAndUndo() {
        val ink = Ink(listOf(InkPoint(.2f,.3f),InkPoint(.7f,.3f)),withInkOpacity(0xFF123456.toInt(),.44f),8f)
        val page = NoteDocument(color=ink.color).add(ink)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(page,it) }.toByteArray()
        assertEquals(page,NoteCodec.read(bytes.inputStream()))
        val preset = PenPreset(ink.color,3f,PenStyle.BRUSH)
        assertEquals(preset,decodePenPreset(encodePenPreset(preset)))
        assertTrue(page.undoLast().strokes.isEmpty())
    }
}
