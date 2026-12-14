package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionEditingTest {
    private val box = SelectionBounds(0.2f, 0.2f, 0.4f, 0.3f)
    private val stroke = Ink(listOf(InkPoint(0.2f, 0.2f), InkPoint(0.3f, 0.25f), InkPoint(0.4f, 0.3f)), 123, 3f)

    @Test fun cornerResizeKeepsOppositeCorner() {
        val r = resizedBounds(box, 0, InkPoint(0.1f, 0.15f), keepAspect = false)
        assertEquals(0.4f, r.maxX, 1e-5f); assertEquals(0.3f, r.maxY, 1e-5f)
        assertEquals(0.1f, r.minX, 1e-5f); assertEquals(0.15f, r.minY, 1e-5f)
    }

    @Test fun keepAspectScalesBothSides() {
        val r = resizedBounds(box, 2, InkPoint(0.6f, 0.3f), keepAspect = true)
        assertEquals((r.maxX - r.minX) / 0.2f, (r.maxY - r.minY) / 0.1f, 1e-4f)
        assertEquals(0.2f, r.minX, 1e-5f)
    }

    @Test fun resizeStaysOnPageAndNeverTurnsInsideOut() {
        val big = resizedBounds(box, 2, InkPoint(5f, 5f), keepAspect = false)
        assertTrue(big.maxX <= 1f && big.maxY <= 1f)
        val small = resizedBounds(box, 2, InkPoint(0f, 0f), keepAspect = false)
        assertTrue(small.maxX > small.minX && small.maxY > small.minY)
    }

    @Test fun resizeMapsInkIntoTarget() {
        val target = SelectionBounds(0.2f, 0.2f, 0.8f, 0.4f)
        val document = NoteDocument().add(stroke).resizeObjects(setOf(0), target)
        val bounds = selectionBounds(document.strokes, setOf(0))!!
        assertEquals(0.8f, bounds.maxX, 1e-5f); assertEquals(0.4f, bounds.maxY, 1e-5f)
        assertEquals(3f * kotlin.math.sqrt(3f * 2f), document.strokes[0].width, 1e-3f)
    }

    @Test fun flipMirrorsStrokesInPlace() {
        val flipped = NoteDocument().add(stroke).flipObjects(setOf(0), horizontal = true).strokes[0]
        assertEquals(0.4f, flipped.points[0].x, 1e-5f)
        assertEquals(0.2f, flipped.points[2].x, 1e-5f)
        val after = selectionBounds(listOf(flipped), setOf(0))!!
        assertEquals(0.2f, after.minX, 1e-5f); assertEquals(0.4f, after.maxX, 1e-5f)
    }

    @Test fun flipMovesTextWithoutMirroringIt() {
        val text = Ink(objectPoints(0.6f, 0.2f, 0.7f, 0.25f), 123, 3f, InkTool.TEXT, text = "Hi")
        val document = NoteDocument().add(stroke).add(text).flipObjects(setOf(0, 1), horizontal = true)
        val moved = document.strokes[1]
        assertEquals(0.2f, moved.points[0].x, 1e-5f)
        assertEquals(0.3f, moved.points[1].x, 1e-5f)
    }

    @Test fun flippedShapeStaysEditable() {
        val spec = ShapeSpec(ShapeKind.TRIANGLE, listOf(InkPoint(0.2f, 0.2f), InkPoint(0.4f, 0.4f)), rotation = 0.3f)
        val shape = Ink(spec.outline(3f, PageSize()), 123, 3f, InkTool.SHAPE, shape = spec)
        val flipped = NoteDocument().add(shape).flipObjects(setOf(0), horizontal = false).strokes[0]
        assertEquals(-0.3f, flipped.shape!!.rotation, 1e-6f)
        assertEquals(flipped.shape.outline(3f, PageSize()), flipped.points)
    }
}
