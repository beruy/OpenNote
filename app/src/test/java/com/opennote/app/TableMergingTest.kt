package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class TableMergingTest {
    private val table = TableData(3, 3, cells = (1..9).map(Int::toString))
    private val area = TableMerge(0, 0, 1, 1)

    @Test fun mergePreservesWordsAndSplitDoesNotDuplicateThem() {
        val merged = table.mergeCells(area)
        assertEquals("1\n2\n4\n5", merged.cell(1, 1))
        assertTrue(merged.hiddenCell(1, 1))
        assertEquals("3", merged.cell(0, 2))
        val split = merged.splitCell(1, 1)
        assertTrue(split.merges.isEmpty())
        assertEquals("", split.cell(1, 1))
        assertEquals("1\n2\n4\n5", split.cell(0, 0))
    }
    @Test fun mergedFormatRoundTripsAndPlainTablesKeepVersionTwo() {
        assertTrue(table.encode().startsWith("OPENNOTE-TABLE-2\n"))
        assertEquals(table, TableData.decode(table.encode()))
        val merged = table.mergeCells(area)
        assertTrue(merged.encode().startsWith("OPENNOTE-TABLE-3\n"))
        assertEquals(merged, TableData.decode(merged.encode()))
        assertNull(TableData.decode(merged.encode().replace("0,0,1,1", "0,0,10,10")))
    }
    @Test fun partialIntersectionsAreRejectedButCompleteMergesCanBeAbsorbed() {
        val merged = table.mergeCells(area)
        assertSame(merged, merged.mergeCells(TableMerge(1, 1, 2, 2)))
        val all = merged.mergeCells(TableMerge(0, 0, 2, 2))
        assertEquals(1, all.merges.size)
        assertEquals(9, all.cell(0, 0).lines().size)
    }
    @Test fun insertionExpandsOrMovesMergedCellsWithoutDuplicatingText() {
        val merged = table.mergeCells(area)
        assertEquals(TableMerge(0, 0, 2, 1), merged.insertRow(1).merges.single())
        assertEquals(TableMerge(1, 0, 2, 1), merged.insertRow(0).merges.single())
        assertEquals(TableMerge(0, 0, 1, 2), merged.insertColumn(1).merges.single())
        val moved = merged.insertColumn(0)
        assertEquals(TableMerge(0, 1, 1, 2), moved.merges.single())
        assertEquals("1\n2\n4\n5", moved.cell(1, 2))
        assertEquals("", moved.cells[1 * moved.columns + 2])
    }
    @Test fun deletingAnAnchorPreservesSurvivingMergedText() {
        val merged = table.mergeCells(area)
        assertEquals("1\n2\n4\n5", merged.removeRow(0).cell(0, 0))
        assertEquals("1\n2\n4\n5", merged.removeColumn(0).cell(0, 0))
        val vertical = table.mergeCells(TableMerge(0, 0, 1, 0)).removeRow(0)
        assertTrue(vertical.merges.isEmpty())
        assertEquals("1\n4", vertical.cell(0, 0))
    }
    @Test fun coveredCellHitTestingAndTypingResolveToTheAnchor() {
        val merged = table.mergeCells(area)
        assertEquals(0 to 0, merged.cellAt(0.5f, 0.5f))
        assertEquals("Updated", merged.withCell(1, 1, "Updated").cell(0, 0))
        assertEquals(2 to 2, merged.cellAt(0.9f, 0.9f))
    }
    @Test fun tableEditsAndMergesRemainOneUndoStepAndSurviveNoteSaving() {
        val ink = tableInk(table.rows, table.columns, PageSize(), data = table)
        val before = NoteDocument().add(ink)
        val after = before.replace(mapOf(0 to ink.copy(text = table.mergeCells(area).encode())))
        assertEquals(before.strokes, after.undoLast().strokes)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(after, it) }.toByteArray()
        val restored = NoteCodec.read(ByteArrayInputStream(bytes))
        assertEquals(after.strokes, restored.strokes)
        assertEquals(before.strokes, restored.undoLast().strokes)
    }
    @Test(expected = IllegalArgumentException::class) fun overlappingMergedRangesAreInvalid() {
        table.copy(merges = listOf(area, TableMerge(1, 1, 2, 2)))
    }
}
