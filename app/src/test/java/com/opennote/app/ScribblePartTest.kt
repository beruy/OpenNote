package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScribblePartTest {
    private val page = PageSize()

    /** A zigzag over x 0.30..0.40 near y 0.30, as in ScribbleTest. */
    private fun zigzag(sweeps: Int = 6) = (0..sweeps * 8).map { i ->
        val phase = i % 16; val t = if (phase <= 8) phase / 8f else (16 - phase) / 8f
        InkPoint(0.30f + 0.10f * t, 0.30f + 0.0004f * i)
    }

    /** One joined-up stroke along a whole line, x 0.05..0.95. */
    private fun longLine() = Ink((0..90).map { InkPoint(0.05f + it * 0.01f, 0.302f + 0.002f * kotlin.math.sin(it * 0.8).toFloat()) }, 0, 3f)

    @Test fun scribblingOverOneWordOfALongStrokeKeepsTheRest() {
        val (removed, split) = scribbleErasure(listOf(longLine()), zigzag(), page, 1.5f)
        assertTrue(removed.isEmpty())
        val pieces = split.getValue(0)
        assertEquals(2, pieces.size)
        // The left piece still starts at the line's start, the right one still ends at its end.
        assertEquals(0.05f, pieces.first().points.first().x, 1e-4f)
        assertEquals(0.95f, pieces.last().points.last().x, 1e-4f)
        // Nothing is left under the scribble.
        assertTrue(pieces.flatMap { it.points }.none { it.x in 0.31f..0.39f })
        assertTrue(pieces.first().points.last().x < 0.31f && pieces.last().points.first().x > 0.39f)
    }

    @Test fun theCutLineIsOneUndoStepAndOtherWritingStays() {
        val other = Ink(listOf(InkPoint(.1f, .6f), InkPoint(.3f, .62f)), 0, 3f)
        val doc = NoteDocument(pageSize = page).add(longLine()).add(other)
        val edit = scribbleChanges(doc, zigzag(), 1.5f) { error("No text layout needed") }
        val next = edit.applyTo(doc)
        assertEquals(3, next.strokes.size)
        assertEquals(other, next.strokes.last())
        assertEquals(2, edit.newIndex(1))
        assertEquals(doc.strokes, next.undoLast().strokes)
    }

    @Test fun aShortWordUnderTheScribbleGoesEntirely() {
        val word = Ink(listOf(InkPoint(.32f, .302f), InkPoint(.35f, .305f), InkPoint(.38f, .302f)), 0, 3f)
        val (removed, split) = scribbleErasure(listOf(word), zigzag(), page, 1.5f)
        assertEquals(setOf(0), removed)
        assertTrue(split.isEmpty())
    }

    @Test fun writingTheScribbleDoesNotTouchIsKept() {
        val above = Ink(listOf(InkPoint(.05f, .2f), InkPoint(.95f, .2f)), 0, 3f)
        val (removed, split) = scribbleErasure(listOf(above), zigzag(), page, 1.5f)
        assertTrue(removed.isEmpty() && split.isEmpty())
    }
}
