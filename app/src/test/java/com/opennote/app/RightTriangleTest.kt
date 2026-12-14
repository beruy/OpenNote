package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class RightTriangleTest {
    private fun page(p: InkPoint) = InkPoint(p.x * PAGE_WIDTH, p.y * PAGE_HEIGHT)
    private fun ctrl(x: Float, y: Float) = controlPoint(InkPoint(x, y))
    private fun dot(a: InkPoint, b: InkPoint, c: InkPoint) = (a.x - b.x) * (c.x - b.x) + (a.y - b.y) * (c.y - b.y)

    @Test fun rightTriangleHasARightAngleAtTheBottomLeft() {
        val corners = ShapeSpec(ShapeKind.RIGHT_TRIANGLE, listOf(ctrl(100f, 200f), ctrl(400f, 500f))).outline(4f).map(::page)
        assertEquals(4, corners.size)
        assertEquals(corners.first(), corners.last())
        assertEquals(100f, corners[1].x, 0.05f)
        assertEquals(500f, corners[1].y, 0.05f)
        assertEquals(0f, dot(corners[0], corners[1], corners[2]), 1f)
    }

    @Test fun rightTriangleShowsOneHandlePerCornerAndFills() {
        val spec = ShapeSpec(ShapeKind.RIGHT_TRIANGLE, listOf(ctrl(100f, 200f), ctrl(400f, 500f)))
        // Three corners and the frame's fourth, plus the corner-radius handle.
        assertEquals(4, spec.handles(4f).count { it.index >= 0 })
        assertEquals(1, spec.handles(4f).count { it.index == ROUNDING_HANDLE })
        assertTrue(ShapeKind.RIGHT_TRIANGLE.canFill && ShapeKind.RIGHT_TRIANGLE.drawable)
    }

    @Test fun aRecognizedTriangleKeepsItsVertexHandles() {
        // Free polygons from shape recognition are still edited corner by corner.
        val polygon = ShapeSpec(ShapeKind.POLYGON, listOf(ctrl(100f, 500f), ctrl(250f, 200f), ctrl(400f, 500f)))
        val handles = polygon.handles(4f).filter { it.index >= 0 }
        assertEquals(3, handles.size)
        val moved = polygon.moveHandle(1, InkPoint(handles[0].point.x, handles[1].point.y), 4f)
        val corners = moved.outline(4f).dropLast(1).map(::page)
        assertEquals(0f, dot(corners[1], corners[0], corners[2]), 1f)
    }

    private fun hypotOf(a: InkPoint, b: InkPoint) = kotlin.math.hypot(a.x - b.x, a.y - b.y)

    @Test fun rightTrianglesSurviveSaveAndReload() {
        val spec = ShapeSpec(ShapeKind.RIGHT_TRIANGLE, listOf(ctrl(100f, 200f), ctrl(400f, 500f)))
        val note = NoteDocument().add(Ink(spec.outline(4f), 0, 4f, InkTool.SHAPE, spec))
        val bytes = java.io.ByteArrayOutputStream().also { NoteCodec.write(note, it) }.toByteArray()
        assertEquals(note, NoteCodec.read(java.io.ByteArrayInputStream(bytes)))
    }
}
