package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NoteCodecTest {
    private val ink = Ink(listOf(InkPoint(0f, 1f), InkPoint(0.25f, 0.5f)), 0xFF2456D9.toInt(), 6f)
    private fun encode(note: NoteDocument): ByteArray = ByteArrayOutputStream().also {
        NoteCodec.write(note, it)
    }.toByteArray()

    @Test fun restoresCoordinatesColorsWidthsAndRedo() {
        val note = NoteDocument(color = 0xFFBA2535.toInt(), width = 10f).add(ink).add(ink.copy(width = 2f)).undoLast()
        assertEquals(note, NoteCodec.read(ByteArrayInputStream(encode(note))))
    }

    @Test fun erasedStrokesCanBeRestoredAfterReload() {
        val original = NoteDocument().add(ink).add(ink.copy(width = 9f)).add(ink.copy(width = 2f))
        val erased = original.erase(setOf(0, 2))
        val restored = NoteCodec.read(ByteArrayInputStream(encode(erased)))
        assertEquals(original.strokes, restored.undoLast().strokes)
        assertEquals(erased.strokes, restored.undoLast().redoLast().strokes)
    }

    @Test fun versionOneNotesAndRedoMigrateWithoutLoss() {
        val bytes = ByteArrayOutputStream()
        val out = java.io.DataOutputStream(bytes)
        out.writeInt(0x4F4E4F54); out.writeInt(1); out.writeInt(ink.color); out.writeFloat(5f)
        fun writeInk(value: Ink) {
            out.writeInt(value.color); out.writeFloat(value.width); out.writeInt(value.points.size)
            value.points.forEach { out.writeFloat(it.x); out.writeFloat(it.y) }
        }
        out.writeInt(1); writeInk(ink)
        out.writeInt(2); writeInk(ink.copy(width = 9f)); writeInk(ink.copy(width = 4f))
        val migrated = NoteCodec.read(ByteArrayInputStream(bytes.toByteArray()))
        assertEquals(listOf(ink), migrated.strokes)
        assertEquals(listOf(ink, ink.copy(width = 4f), ink.copy(width = 9f)), migrated.redoLast().redoLast().strokes)
        assertEquals(emptyList<Ink>(), migrated.undoLast().strokes)
        assertEquals(migrated, NoteCodec.read(ByteArrayInputStream(encode(migrated))))
    }

    @Test fun pressureToolAndHighlighterColorRoundTrip() {
        val pen = Ink(listOf(InkPoint(0.1f, 0.2f, 0.25f), InkPoint(0.3f, 0.4f, 0.8f)), ink.color, 4f)
        val marker = Ink(listOf(InkPoint(0.5f, 0.5f)), DEFAULT_HIGHLIGHTER_COLOR, highlighterWidth(3f), InkTool.HIGHLIGHTER)
        val note = NoteDocument(highlighterColor = 0xFFB2F2A0.toInt()).add(pen).add(marker).undoLast()
        assertEquals(note, NoteCodec.read(ByteArrayInputStream(encode(note))))
    }

    @Test fun versionTwoNotesLoadAsFullPressurePenStrokes() {
        val bytes = ByteArrayOutputStream()
        val out = java.io.DataOutputStream(bytes)
        out.writeInt(0x4F4E4F54); out.writeInt(2); out.writeInt(ink.color); out.writeFloat(5f)
        fun writeInk(value: Ink) {
            out.writeInt(value.color); out.writeFloat(value.width); out.writeInt(value.points.size)
            value.points.forEach { out.writeFloat(it.x); out.writeFloat(it.y) }
        }
        out.writeInt(1); writeInk(ink)
        out.writeInt(1); out.writeInt(1); out.writeInt(0); writeInk(ink); out.writeInt(0)
        out.writeInt(0)
        val migrated = NoteCodec.read(ByteArrayInputStream(bytes.toByteArray()))
        assertEquals(listOf(ink), migrated.strokes)
        assertEquals(InkTool.PEN, migrated.strokes.single().tool)
        assertEquals(DEFAULT_HIGHLIGHTER_COLOR, migrated.highlighterColor)
        assertEquals(emptyList<Ink>(), migrated.undoLast().strokes)
    }

    @Test fun pageTemplateRoundTripsAndOlderNotesOpenBlank() {
        for (template in PageTemplate.entries) {
            val note = NoteDocument(template = template).add(ink)
            assertEquals(note, NoteCodec.read(ByteArrayInputStream(encode(note))))
        }
        val bytes = ByteArrayOutputStream()
        val out = java.io.DataOutputStream(bytes)
        out.writeInt(0x4F4E4F54); out.writeInt(3); out.writeInt(ink.color); out.writeFloat(5f)
        out.writeInt(DEFAULT_HIGHLIGHTER_COLOR)
        out.writeInt(1); out.writeInt(ink.color); out.writeFloat(ink.width); out.writeByte(0)
        out.writeInt(ink.points.size); ink.points.forEach { out.writeFloat(it.x); out.writeFloat(it.y); out.writeFloat(1f) }
        out.writeInt(0); out.writeInt(0)
        val migrated = NoteCodec.read(ByteArrayInputStream(bytes.toByteArray()))
        assertEquals(PageTemplate.BLANK, migrated.template)
        assertEquals(listOf(ink), migrated.strokes)
    }

    @Test fun unknownTemplateIsRejected() {
        val bytes = encode(NoteDocument())
        bytes[20] = 99
        assertThrows(IllegalArgumentException::class.java) {
            NoteCodec.read(ByteArrayInputStream(bytes))
        }
    }

    @Test fun invalidPressureCannotBeSaved() {
        assertThrows(IllegalArgumentException::class.java) {
            encode(NoteDocument(listOf(ink.copy(points = listOf(InkPoint(0f, 0f, 1.5f))))))
        }
    }

    @Test fun clearedPageRemainsEmptyOnReload() {
        val note = NoteDocument(color = ink.color, width = 5f)
        assertEquals(note, NoteCodec.read(ByteArrayInputStream(encode(note))))
    }

    @Test fun truncatedFileIsRejectedRatherThanLoadedAsEmpty() {
        val bytes = encode(NoteDocument(listOf(ink)))
        assertThrows(Exception::class.java) {
            NoteCodec.read(ByteArrayInputStream(bytes.copyOf(bytes.size - 1)))
        }
    }

    @Test fun unknownVersionIsRejected() {
        val bytes = encode(NoteDocument())
        bytes[7] = 99
        assertThrows(IllegalArgumentException::class.java) {
            NoteCodec.read(ByteArrayInputStream(bytes))
        }
    }

    @Test fun invalidCoordinatesCannotBeSaved() {
        assertThrows(IllegalArgumentException::class.java) {
            encode(NoteDocument(listOf(ink.copy(points = listOf(InkPoint(Float.NaN, 0f))))))
        }
    }

    @Test fun unreasonableStrokeCountIsRejectedBeforeAllocation() {
        val bytes = encode(NoteDocument())
        // An empty note ends with its stroke count, undo count, and redo count.
        // Locate the count from the end so optional header fields do not invalidate the test.
        java.nio.ByteBuffer.wrap(bytes).putInt(bytes.size - 12, Int.MAX_VALUE)
        assertThrows(IllegalArgumentException::class.java) {
            NoteCodec.read(ByteArrayInputStream(bytes))
        }
    }
}
