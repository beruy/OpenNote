package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class ImageOpacityTest {
    private val image = Ink(listOf(InkPoint(0f, 0f), InkPoint(1f, 0f), InkPoint(1f, 1f), InkPoint(0f, 1f)),
        0, 1f, InkTool.IMAGE)

    @Test fun opacityAndUndoHistoryRoundTrip() {
        val original = NoteDocument().add(image)
        val changed = original.replace(mapOf(0 to image.copy(opacity = 0.35f)))
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(changed, it) }.toByteArray()
        val loaded = NoteCodec.read(ByteArrayInputStream(bytes))
        assertEquals(changed, loaded)
        assertEquals(original.strokes, loaded.undoLast().strokes)
        assertEquals(changed.strokes, loaded.undoLast().redoLast().strokes)
        assertEquals(original.undo.size + 1, changed.undo.size)
    }

    @Test fun versionThirteenImagesDefaultToFullOpacity() {
        // A fixed v13 record: it has no opacity field before its point count.
        val bytes = ByteArrayOutputStream()
        val out = java.io.DataOutputStream(bytes)
        out.writeInt(0x4F4E4F54); out.writeInt(13)
        val defaults = NoteDocument()
        out.writeInt(defaults.color); out.writeFloat(defaults.width); out.writeInt(defaults.highlighterColor)
        out.writeByte(0); out.writeBoolean(false)
        out.writeInt(defaults.paperStyle.color); out.writeInt(defaults.paperStyle.rulingColor); out.writeFloat(defaults.paperStyle.spacing)
        out.writeFloat(defaults.pageSize.width); out.writeFloat(defaults.pageSize.height); out.writeBoolean(false)
        out.writeInt(0); out.writeInt(1)
        out.writeInt(image.color); out.writeFloat(image.width); out.writeByte(InkTool.IMAGE.ordinal)
        out.writeBoolean(false); out.writeByte(0); out.writeBoolean(false); out.writeUTF(""); out.writeInt(-1)
        out.writeBoolean(false); out.writeByte(PenStyle.NATURAL.ordinal)
        repeat(4) { out.writeBoolean(false) }
        out.writeByte(0); out.writeByte(0); out.writeBoolean(false); out.writeBoolean(false)
        out.writeInt(image.points.size)
        image.points.forEach { out.writeFloat(it.x); out.writeFloat(it.y); out.writeFloat(it.pressure) }
        out.writeInt(0); out.writeInt(0)
        assertEquals(listOf(image), NoteCodec.read(ByteArrayInputStream(bytes.toByteArray())).strokes)
    }

    @Test fun invalidOpacityIsRejected() {
        for (opacity in listOf(-0.1f, 1.1f, Float.NaN)) {
            assertThrows(IllegalArgumentException::class.java) {
                NoteCodec.write(NoteDocument().add(image.copy(opacity = opacity)), ByteArrayOutputStream())
            }
        }
    }
}
