package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class InkEditingTest {
    private val line = Ink(listOf(InkPoint(0.1f, 0.5f), InkPoint(0.9f, 0.5f)), 0, 2f)

    @Test fun fastEraserSweepHitsBetweenSamples() {
        assertTrue(line.hitByEraser(InkPoint(50f, 10f), InkPoint(50f, 90f), 100f, 100f, 2f))
    }

    @Test fun eraserMissesDistantParallelAndCollinearSegments() {
        assertFalse(line.hitByEraser(InkPoint(10f, 70f), InkPoint(90f, 70f), 100f, 100f, 2f))
        assertFalse(line.hitByEraser(InkPoint(100f, 50f), InkPoint(120f, 50f), 100f, 100f, 2f))
    }

    @Test fun tapAndDotAccountForInkThickness() {
        val dot = line.copy(points = listOf(InkPoint(0.5f, 0.5f)), width = 10f)
        assertTrue(dot.hitByEraser(InkPoint(56f, 50f), InkPoint(56f, 50f), 100f, 100f, 2f))
        assertFalse(dot.hitByEraser(InkPoint(60f, 50f), InkPoint(60f, 50f), 100f, 100f, 2f))
    }


    @Test fun multiStrokeEraseRestoresOriginalLayerOrder() {
        val original = NoteDocument().add(line).add(line.copy(color = 1)).add(line.copy(color = 2))
        val erased = original.erase(setOf(0, 2))
        assertEquals(listOf(line.copy(color = 1)), erased.strokes)
        assertEquals(original.strokes, erased.undoLast().strokes)
        assertEquals(erased.strokes, erased.undoLast().redoLast().strokes)
    }

    @Test fun erasingLastStrokeStillAllowsUndo() {
        val erased = NoteDocument().add(line).erase(setOf(0))
        assertTrue(erased.strokes.isEmpty())
        assertTrue(erased.undo.isNotEmpty())
        assertEquals(listOf(line), erased.undoLast().strokes)
    }

    @Test fun newEditClearsRedoButEraserMissDoesNot() {
        val undone = NoteDocument().add(line).add(line).undoLast()
        assertEquals(undone, undone.erase(emptySet()))
        assertTrue(undone.erase(setOf(0)).redo.isEmpty())
        assertTrue(undone.add(line).redo.isEmpty())
    }
}
