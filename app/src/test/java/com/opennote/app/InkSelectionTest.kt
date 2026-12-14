package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class InkSelectionTest {
    private fun line(x: Float, y: Float) = Ink(listOf(InkPoint(x, y), InkPoint(x + 0.1f, y)), 0, 2f)
    private val square = listOf(InkPoint(0.1f, 0.1f), InkPoint(0.5f, 0.1f), InkPoint(0.5f, 0.5f), InkPoint(0.1f, 0.5f))

    @Test fun lassoSelectsStrokesMostlyInside() {
        val strokes = listOf(line(0.2f, 0.2f), line(0.7f, 0.7f), line(0.45f, 0.3f))
        assertEquals(setOf(0, 2), selectByLasso(strokes, square))
    }

    @Test fun tooShortLassoSelectsNothing() {
        assertTrue(selectByLasso(listOf(line(0.2f, 0.2f)), square.take(2)).isEmpty())
    }

    @Test fun moveIsOneUndoableEditAndKeepsLayerOrder() {
        val doc = NoteDocument().add(line(0.2f, 0.2f)).add(line(0.6f, 0.6f)).add(line(0.3f, 0.3f))
        val moved = doc.transform(setOf(0, 2), 0.1f, 0.05f, 1f)
        assertEquals(doc.strokes[1], moved.strokes[1])
        assertEquals(0.3f, moved.strokes[0].points[0].x, 1e-5f)
        assertEquals(0.25f, moved.strokes[0].points[0].y, 1e-5f)
        assertEquals(doc.undo.size + 1, moved.undo.size)
        assertEquals(doc.strokes, moved.undoLast().strokes)
        assertEquals(moved.strokes, moved.undoLast().redoLast().strokes)
    }

    @Test fun moveIsClampedToPage() {
        val moved = NoteDocument().add(line(0.8f, 0.5f)).transform(setOf(0), 0.5f, 0f, 1f)
        assertEquals(0.9f, moved.strokes[0].points[0].x, 1e-5f)
        assertEquals(1f, moved.strokes[0].points[1].x, 1e-5f)
    }

    @Test fun scaleGrowsFromTopLeftAndScalesWidth() {
        val ink = NoteDocument().add(line(0.2f, 0.2f)).transform(setOf(0), 0f, 0f, 2f).strokes[0]
        assertEquals(0.2f, ink.points[0].x, 1e-5f)
        assertEquals(0.4f, ink.points[1].x, 1e-5f)
        assertEquals(4f, ink.width, 1e-5f)
    }

    @Test fun scaleIsLimitedByPageEdgeAndDotsCannotScale() {
        assertEquals(2f, SelectionBounds(0.5f, 0.5f, 0.75f, 0.6f).clampScale(5f), 1e-5f)
        assertEquals(0.1f, SelectionBounds(0.5f, 0.5f, 0.75f, 0.6f).clampScale(0f), 1e-5f)
        assertEquals(1f, SelectionBounds(0.3f, 0.3f, 0.3f, 0.3f).clampScale(3f), 0f)
    }

    @Test fun noOpOrInvalidTransformLeavesHistoryUntouched() {
        val doc = NoteDocument().add(line(0.2f, 0.2f))
        assertSame(doc, doc.transform(setOf(0), 0f, 0f, 1f))
        assertSame(doc, doc.transform(setOf(5), 0.1f, 0f, 1f))
    }

    @Test fun movedNoteSurvivesSaveAndReload() {
        val moved = NoteDocument().add(line(0.2f, 0.2f)).add(line(0.4f, 0.6f)).transform(setOf(1), -0.1f, 0.1f, 1.5f)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(moved, it) }.toByteArray()
        val restored = NoteCodec.read(ByteArrayInputStream(bytes))
        assertEquals(moved, restored)
        assertEquals(NoteDocument().add(line(0.2f, 0.2f)).add(line(0.4f, 0.6f)).strokes, restored.undoLast().strokes)
    }
}
