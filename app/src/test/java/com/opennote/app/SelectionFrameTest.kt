package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class SelectionFrameTest {
    private val page = PageSize(1000f, 1414f)
    private fun at(x: Float, y: Float) = InkPoint(x / page.width, y / page.height)

    @Test fun aStraightTapeIsFramedWithItsWholeWidth() {
        val tape = studyTape(listOf(at(100f, 500f), at(500f, 500f)), DEFAULT_TAPE_COLOR, 20f)
        val frame = selectionFrame(listOf(tape), setOf(0), page)!!
        assertEquals(300f, frame.centerX, 1e-3f); assertEquals(500f, frame.centerY, 1e-3f)
        assertEquals(200f, frame.halfWidth, 1e-3f)
        assertEquals("A flat tape no longer collapses the frame and its handles onto one line", 10f, frame.halfHeight, 1e-3f)
    }

    @Test fun aTurnedFrameHugsATurnedTape() {
        val tape = studyTape(listOf(at(100f, 100f), at(400f, 400f)), DEFAULT_TAPE_COLOR, 30f)
        val turned = selectionFrame(listOf(tape), setOf(0), page, 45f)!!
        assertEquals(15f, turned.halfHeight, 1e-2f)
        assertEquals(kotlin.math.hypot(300f, 300f) / 2, turned.halfWidth, 1e-2f)
        // The upright frame covers the tape's square ends, which stick out past its centre line.
        val upright = selectionFrame(listOf(tape), setOf(0), page)!!
        val corner = 15f / kotlin.math.sqrt(2f)
        assertEquals(150f + corner, upright.halfWidth, 1e-2f)
        assertEquals(150f + corner, upright.halfHeight, 1e-2f)
    }

    @Test fun otherInkKeepsItsPointBoundsAndTheFrameMapsBothWays() {
        val ink = Ink(listOf(at(200f, 300f), at(260f, 380f)), 0, 4f)
        val frame = selectionFrame(listOf(ink), setOf(0), page)!!
        val bounds = selectionBounds(listOf(ink), setOf(0))!!
        assertEquals((bounds.minX + bounds.maxX) / 2 * page.width, frame.centerX, 1e-2f)
        assertEquals((bounds.maxY - bounds.minY) / 2 * page.height, frame.halfHeight, 1e-2f)
        val turned = selectionFrame(listOf(ink), setOf(0), page, 30f)!!
        val local = turned.local(turned.point(12f, -7f))
        assertEquals(12f, local.x, 1e-3f); assertEquals(-7f, local.y, 1e-3f)
        val corners = turned.corners()
        assertEquals(4, corners.size)
        // The top side faces the turned "up" direction.
        val top = turned.point(0f, -turned.halfHeight)
        assertEquals(turned.upX * turned.halfHeight, top.x - turned.centerX, 1e-3f)
        assertEquals(turned.upY * turned.halfHeight, top.y - turned.centerY, 1e-3f)
        assertNull(selectionFrame(listOf(ink), emptySet(), page))
    }
}
