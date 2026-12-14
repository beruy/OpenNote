package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class TablePanelTest {
    @Test fun columnOnlyHeaderTintAndMergedCellsSurviveSaving() {
        val tint = 0x663864DE
        val table = TableData(3, 3, headerColor = tint, headerColumn = true, headerRow = false,
            merges = listOf(TableMerge(1, 1, 1, 2)))
        assertEquals(tint, table.cellBackground(2, 0))
        assertNull(table.cellBackground(0, 1))
        assertEquals(table, TableData.decode(table.encode()))
        val page = NoteDocument(strokes = listOf(tableInk(3, 3, PageSize(), data = table)))
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(page, it) }.toByteArray()
        java.io.DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            input.readInt()
            assertEquals(23, input.readInt())
        }
        assertEquals(table, NoteCodec.read(ByteArrayInputStream(bytes)).strokes.single().table)
    }

    @Test fun versionOneTablesReceiveDefaultsWithoutLosingEscapedCellsOrWeights() {
        val old = "OPENNOTE-TABLE-1\n2\n2\n1.0,2.0\n3.0,1.0\nffdce8f7\nff123456\nName\tA\\tB\tC\\nD\tE\\\\F"
        val data = requireNotNull(TableData.decode(old))
        assertFalse(data.headerColumn)
        assertEquals(1.6f, data.borderWidth, 0f)
        assertNull(data.fillColor)
        assertEquals(listOf("Name", "A\tB", "C\nD", "E\\F"), data.cells)
        assertEquals(listOf(1f, 2f), data.columnWeights)
        assertEquals(0xFF123456.toInt(), data.borderColor)
        assertEquals(data, TableData.decode(data.encode()))
    }

    @Test fun versionTwoRoundTripsAllOptionsAndMultilineUnicodeText() {
        val data = TableData(2, 2, cells = listOf("A\nB", "Ca²⁺", "C\tD", "E\\F"), headerColor = null,
            borderColor = 0xFF117766.toInt(), headerColumn = true, borderWidth = 7.5f, fillColor = 0x66FFCCAA)
        assertTrue(data.encode().startsWith("OPENNOTE-TABLE-2\n"))
        assertEquals(data, TableData.decode(data.encode()))
        assertEquals(11, data.encode().split('\n').size)
    }

    @Test fun headerRowAndColumnAreIndependentAndOverrideTheCellFill() {
        val fill = 0xFFFFEEDD.toInt()
        val both = TableData(2, 2, headerColumn = true, fillColor = fill)
        assertTrue(both.isHeaderCell(0, 1))
        assertTrue(both.isHeaderCell(1, 0))
        assertFalse(both.isHeaderCell(1, 1))
        assertEquals(DEFAULT_TABLE_HEADER, both.cellBackground(1, 0))
        assertEquals(fill, both.cellBackground(1, 1))
        val columnOnly = both.copy(headerColor = null)
        assertFalse(columnOnly.isHeaderCell(0, 1))
        assertTrue(columnOnly.isHeaderCell(1, 0))
        assertEquals(DEFAULT_TABLE_HEADER, columnOnly.cellBackground(1, 0))
        assertEquals(fill, columnOnly.cellBackground(0, 1))
        assertNull(columnOnly.copy(headerColumn = false, fillColor = null).cellBackground(1, 0))
    }

    @Test fun structuralEditsPreserveStyleAndCellContents() {
        val original = TableData(2, 2, headerColumn = true, borderWidth = 4f, fillColor = 0xFFFFCCAA.toInt())
            .withCell(1, 1, "Keep me")
        val changed = original.insertColumn(1).insertRow(0)
        assertEquals("Keep me", changed.cell(2, 2))
        assertEquals(original, changed.removeRow(0).removeColumn(1))
        assertEquals(original.borderWidth, changed.borderWidth, 0f)
        assertEquals(original.fillColor, changed.fillColor)
        assertTrue(changed.headerColumn)
    }

    @Test fun malformedOptionsAndOutOfRangeBorderWidthsAreRejected() {
        for (width in listOf(0.49f, 8.01f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) { TableData(1, 1, borderWidth = width) }
        }
        val valid = TableData(1, 1).encode()
        assertNull(TableData.decode(valid.replace("OPENNOTE-TABLE-2", "OPENNOTE-TABLE-3")))
        assertNull(TableData.decode(valid.replace("\nfalse\n", "\ninvalid\n")))
        assertNull(TableData.decode(valid.replace("\n1.6\n", "\n9.0\n")))
        assertNull(TableData.decode("OPENNOTE-TABLE-2\n2147483647\n2147483647"))
    }

    @Test fun tableStyleEditUsesOneUndoStepAndTheExistingNoteCodec() {
        val ink = tableInk(3, 2, PageSize())
        val original = NoteDocument().add(ink)
        val style = requireNotNull(ink.table).copy(headerColumn = true, borderWidth = 0.5f, fillColor = 0x55AABBCC)
        val changed = original.replace(mapOf(0 to ink.copy(text = style.encode())))
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(changed, it) }.toByteArray()
        assertEquals(19, java.io.DataInputStream(ByteArrayInputStream(bytes)).let { it.readInt(); it.readInt() })
        val loaded = NoteCodec.read(ByteArrayInputStream(bytes))
        assertEquals(style, loaded.strokes.single().table)
        assertEquals(original.undo.size + 1, changed.undo.size)
        assertEquals(original.strokes, loaded.undoLast().strokes)
        assertEquals(changed.strokes, loaded.undoLast().redoLast().strokes)
    }
}
