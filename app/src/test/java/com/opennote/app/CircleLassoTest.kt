package com.opennote.app

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class CircleLassoTest {
    private val loop = List(49) { i ->
        val angle = 2 * PI * i / 48
        InkPoint(0.5f + 0.3f * cos(angle).toFloat(), 0.5f + 0.3f * sin(angle).toFloat())
    }
    private val ink = Ink(listOf(InkPoint(0.45f, 0.5f), InkPoint(0.55f, 0.5f)), 0, 3f)
    @Test fun closedLoopSelectsContentButEmptyLoopKeepsShapeRecognition() {
        assertEquals(setOf(0), circleLassoSelection(listOf(ink), loop, PageSize()))
        assertTrue(circleLassoSelection(emptyList(), loop, PageSize()).isEmpty())
        assertEquals(ShapeKind.ELLIPSE, recognizeShapeSpec(loop, pageSize = PageSize(), lenient = true)?.kind)
    }
    @Test fun writingHiddenByFoldedStickiesIsNotSelected() {
        val sticky = stickyNote(InkPoint(0.5f, 0.5f), PageSize()).foldedSticky(PageSize())
        val strokes = listOf(sticky, ink)
        assertTrue(1 in hiddenByFoldedStickies(strokes))
        assertFalse(1 in circleLassoSelection(strokes, loop, PageSize()))
    }
    @Test fun openLoopsLockedObjectsAndFilteredCategoriesAreIgnored() {
        assertTrue(circleLassoSelection(listOf(ink), loop.take(30), PageSize()).isEmpty())
        assertTrue(circleLassoSelection(listOf(ink.copy(locked = true)), loop, PageSize()).isEmpty())
        assertTrue(circleLassoSelection(listOf(ink), loop, PageSize(), SelectionOptions(categories = emptySet())).isEmpty())
    }
}
