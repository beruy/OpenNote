package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class CreativeBrushesTest {
    @Test fun marksHaveTheSameSpacingForSparseAndDenseInput() {
        val page = PageSize(1000f, 1000f)
        val sparse = listOf(InkPoint(0f, 0f), InkPoint(0.1f, 0f))
        val dense = List(11) { InkPoint(it * 0.01f, 0f) }
        val a = brushMarks(sparse, page, 20f); val b = brushMarks(dense, page, 20f)
        assertEquals(a.size, b.size)
        a.zip(b).forEach { (x, y) -> assertEquals(x.point.x, y.point.x, 0.00001f) }
        assertEquals(6, a.size)
    }
    @Test fun extendingAStrokeNeverMovesItsEarlierDecorations() {
        val points = listOf(InkPoint(0.1f, 0.1f, 0.2f), InkPoint(0.3f, 0.1f, 0.8f))
        val before = brushMarks(points, PageSize(), 13f)
        val after = brushMarks(points + InkPoint(0.5f, 0.3f), PageSize(), 13f)
        assertEquals(before.map { it.point }, after.take(before.size).map { it.point })
        // The symmetric direction window may rotate marks within one spacing of the old tip.
        assertEquals(before.dropLast(1), after.take(before.size - 1))
        assertTrue(before.all { it.point.pressure in 0.2f..0.8f })
        assertEquals(1, brushMarks(listOf(points.first()), PageSize(), 0f).size)
    }
    @Test fun originalPenOrdinalsAreUnchanged() {
        assertEquals(listOf("NATURAL", "BALL", "CALLIGRAPHY", "BRUSH", "PENCIL"), PenStyle.entries.take(5).map { it.name })
        assertEquals(9, PenStyle.entries.drop(5).size)
    }
    @Test fun eraserCoversTheVisibleGlowAndSpillWithoutChangingOrdinaryPens() {
        val pen = Ink(listOf(InkPoint(0.5f, 0.5f)), 0, 10f)
        val at = InkPoint(516f, 500f)
        assertFalse(pen.hitByEraser(at, at, 1000f, 1000f, 0f))
        assertTrue(pen.copy(penStyle = PenStyle.GLOW).hitByEraser(at, at, 1000f, 1000f, 0f))
        assertEquals(30f, pen.copy(penStyle = PenStyle.SPILL).visualStrokeWidth, 0.001f)
    }
}
