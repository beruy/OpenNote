package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TableCellStyleTest {
    private val red = 0xFFFFADAD.toInt()

    @Test fun aCellsOwnFillWinsOverTheHeaderAndTheTable() {
        val table = TableData(3, 3, fillColor = 0xFFFFFFFF.toInt()).withCellStyle(TableMerge(0, 1, 0, 1)) { it.copy(fill = red) }
        assertEquals(red, table.cellBackground(0, 1))
        assertEquals(DEFAULT_TABLE_HEADER, table.cellBackground(0, 0))
        assertEquals(0xFFFFFFFF.toInt(), table.cellBackground(1, 1))
    }

    @Test fun lineWidthsComeFromTheCellsOnEitherSide() {
        val table = TableData(2, 2, borderWidth = 1.6f).withCellStyle(TableMerge(0, 0, 0, 0)) { it.copy(border = 4f) }
        assertEquals(4f, table.edgeWidth(null, 0 to 0), 0f)          // its outer line
        assertEquals(4f, table.edgeWidth(0 to 0, 0 to 1), 0f)        // shared with a plain neighbour
        assertEquals(1.6f, table.edgeWidth(0 to 1, 1 to 1), 0f)      // elsewhere the table's width
    }

    @Test fun stylesFollowTheirCellsWhenRowsAndColumnsChange() {
        val table = TableData(3, 3).withCellStyle(TableMerge(1, 1, 1, 1)) { it.copy(fill = red) }
        assertEquals(red, table.insertRow(0).cellBackground(2, 1))
        assertEquals(red, table.insertColumn(0).cellBackground(1, 2))
        assertEquals(red, table.removeRow(0).cellBackground(0, 1))
        assertEquals(red, table.removeColumn(0).cellBackground(1, 0))
        assertTrue(table.removeRow(1).cellStyles.isEmpty())
        assertTrue(table.removeColumn(1).cellStyles.isEmpty())
    }

    @Test fun anAreaIsStyledAndResetTogether() {
        val area = TableMerge(0, 0, 1, 1)
        val styled = TableData(3, 3).withCellStyle(area) { it.copy(fill = red, border = 3f) }
        assertEquals(4, styled.cellStyles.size)
        assertTrue(styled.withCellStyle(area) { CellStyle() }.cellStyles.isEmpty())
    }

    @Test fun mergedCellsShareTheirLook() {
        val merged = TableData(3, 3).mergeCells(TableMerge(1, 0, 1, 2)).withCellStyle(TableMerge(1, 2, 1, 2)) { it.copy(fill = red) }
        assertEquals(1, merged.cellStyles.size)
        assertEquals(red, merged.cellBackground(1, 0))
        assertEquals(red, merged.cellBackground(1, 1))
    }

    @Test fun styledTablesSurviveSavingAndPlainOnesKeepTheOldFormat() {
        val plain = TableData(2, 2, cells = listOf("a", "b", "c", "d"), headerRow = false)
        assertTrue(plain.encode().startsWith("OPENNOTE-TABLE-4\n"))
        val styled = plain.withCellStyle(TableMerge(1, 1, 1, 1)) { CellStyle(red, 2.5f) }
            .withCellStyle(TableMerge(0, 0, 0, 0)) { CellStyle(border = 6f) }
        assertTrue(styled.encode().startsWith("OPENNOTE-TABLE-5\n"))
        assertEquals(styled, TableData.decode(styled.encode()))
        val merged = TableData(3, 3).mergeCells(TableMerge(0, 0, 1, 1)).withCellStyle(TableMerge(2, 2, 2, 2)) { CellStyle(red) }
        assertEquals(merged, TableData.decode(merged.encode()))
        assertNull(TableData.decode("OPENNOTE-TABLE-5\n1\n1\n1\n1\n-\nff000000\nfalse\n1.6\n-\n\ntrue\n0:zz:-\nx"))
    }
}
