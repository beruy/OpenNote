package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.hypot
import org.junit.Assert.*
import org.junit.Test

class ShapesTest {
    private fun page(p: InkPoint) = InkPoint(p.x * PAGE_WIDTH, p.y * PAGE_HEIGHT)
    private val a = InkPoint(100f, 200f)
    private val b = InkPoint(400f, 500f)

    @Test fun rectangleIsClosedAndUsesBothCornersInAnyDragDirection() {
        val forward = shapeOutline(ShapeKind.RECTANGLE, a, b, 4f).map(::page)
        val backward = shapeOutline(ShapeKind.RECTANGLE, b, a, 4f).map(::page)
        assertEquals(5, forward.size)
        assertEquals(forward.first(), forward.last())
        assertEquals(100f, forward.minOf { it.x }, 0.01f)
        assertEquals(500f, forward.maxOf { it.y }, 0.01f)
        assertEquals(forward, backward)
    }

    @Test fun ellipsePointsLieOnTheEllipseAndCloseTheLoop() {
        val points = shapeOutline(ShapeKind.ELLIPSE, a, b, 4f).map(::page)
        assertEquals(points.first().x, points.last().x, 0.01f)
        assertEquals(points.first().y, points.last().y, 0.01f)
        points.forEach {
            val nx = (it.x - 250f) / 150f
            val ny = (it.y - 350f) / 150f
            assertEquals(1f, nx * nx + ny * ny, 0.01f)
        }
    }

    @Test fun arrowEndsAtTipWithSymmetricHead() {
        val points = shapeOutline(ShapeKind.ARROW, a, b, 4f).map(::page)
        assertEquals(5, points.size)
        assertEquals(b.x, points[1].x, 0.01f)
        assertEquals(points[1], points[3])
        val left = hypot(points[2].x - b.x, points[2].y - b.y)
        val right = hypot(points[4].x - b.x, points[4].y - b.y)
        assertEquals(left, right, 0.01f)
        assertTrue(left > 0f)
    }

    @Test fun triangleHasApexAtTopCentre() {
        val points = shapeOutline(ShapeKind.TRIANGLE, a, b, 4f).map(::page)
        assertEquals(4, points.size)
        assertEquals(250f, points[0].x, 0.01f)
        assertEquals(200f, points[0].y, 0.01f)
        assertEquals(points.first(), points.last())
    }

    @Test fun tinyDragIsADotAndShapesStayOnThePage() {
        assertEquals(1, shapeOutline(ShapeKind.LINE, a, InkPoint(101f, 201f), 4f).size)
        val outside = shapeOutline(ShapeKind.ELLIPSE, InkPoint(-200f, -200f), InkPoint(1300f, 1700f), 4f)
        assertTrue(outside.all { it.x in 0f..1f && it.y in 0f..1f })
    }

    @Test fun shapesSurviveSaveAndReload() {
        val ink = Ink(shapeOutline(ShapeKind.RECTANGLE, a, b, 4f), 0xFF2456D9.toInt(), 4f, InkTool.SHAPE)
        val note = NoteDocument().add(ink)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(note, it) }.toByteArray()
        val restored = NoteCodec.read(ByteArrayInputStream(bytes))
        assertEquals(note, restored)
        assertEquals(InkTool.SHAPE, restored.strokes.single().tool)
    }
}
