package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Corner rounding and side handles, as in Notewise's shape menu. */
class ShapeMenuTest {
    private val square = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(0.2f, 0.2f), InkPoint(0.6f, 0.4f)))

    @Test fun existingRectanglesStaySharp() {
        assertEquals(0f, cornerRounding(square.corners), 0f)
        assertEquals(5, square.outline(4f).size)
    }

    @Test fun roundingHandleRoundsTheCornersButKeepsFourCornerHandles() {
        val handle = square.handles(4f).single { it.index == ROUNDING_HANDLE }
        // Drag the handle far toward the centre: fully rounded.
        val rounded = square.moveHandle(ROUNDING_HANDLE, InkPoint(0.4f, 0.3f), 4f)
        assertEquals(1f, rounded.rounding, 0f)
        assertTrue(rounded.outline(4f).size > 30)
        assertEquals(4, rounded.handles(4f).count { it.index in 0..3 })
        assertTrue(handle.point.x > 0.2f && handle.point.y > 0.2f)
    }

    @Test fun sideHandleStretchesOnlyThatSide() {
        val wider = square.moveHandle(EDGE_HANDLE + 1, InkPoint(0.8f, 0.3f), 4f)
        assertEquals(listOf(InkPoint(0.2f, 0.2f), InkPoint(0.8f, 0.4f)), wider.controls)
        assertEquals(ShapeKind.RECTANGLE, wider.kind)
    }
}
