package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class MagicCleanupTest {
    private val area = objectPoints(.3f, .3f, .7f, .7f)
    private fun line(vararg points: Pair<Float, Float>) = Ink(points.map { InkPoint(it.first, it.second) }, 123, 3f)

    @Test fun removesScribbleAsOneUndoableEditAndKeepsPaper() {
        val scribble = line(.4f to .4f, .6f to .6f, .4f to .5f)
        val original = NoteDocument(strokes = listOf(scribble), template = PageTemplate.GRID)
        val cleaned = original.cleanMagicArea(area)
        assertTrue(cleaned.strokes.isEmpty()); assertEquals(PageTemplate.GRID, cleaned.template)
        assertEquals(original.undo.size + 1, cleaned.undo.size)
        assertEquals(original.strokes, cleaned.undoLast().strokes)
        assertEquals(cleaned.strokes, cleaned.undoLast().redoLast().strokes)
    }

    @Test fun sparseCrossingStrokeKeepsBothOutsideFragmentsAndPressure() {
        val ink = Ink(listOf(InkPoint(.1f, .5f, .2f), InkPoint(.9f, .5f, 1f)), 789, 4f,
            penStyle = PenStyle.NATURAL, opacity = .4f)
        val result = NoteDocument(strokes = listOf(ink)).cleanMagicArea(area).strokes
        assertEquals(2, result.size)
        assertEquals(.3f, result[0].points.last().x, 1e-6f)
        assertEquals(.7f, result[1].points.first().x, 1e-6f)
        assertEquals(.4f, result[0].points.last().pressure, 1e-6f)
        result.forEach { assertEquals(ink.copy(points = it.points), it) }
    }

    @Test fun protectsLockedInkBackgroundsOtherObjectsAndLayers() {
        val pen = line(.4f to .4f, .6f to .5f)
        val protected = listOf(pen.copy(locked = true), pen.copy(tool = InkTool.IMAGE, locked = true, isBackground = true),
            pen.copy(tool = InkTool.TEXT, text = "Keep"), pen.copy(tool = InkTool.IMAGE), pen.copy(tool = InkTool.SHAPE))
        val original = NoteDocument(strokes = protected.take(2) + pen + protected.drop(2))
        assertEquals(protected, original.cleanMagicArea(area).strokes)
    }

    @Test fun objectSelectionOnlyCleansSelectedInkEvenWhenAnotherStrokeOverlaps() {
        val ink = line(.4f to .4f, .6f to .6f)
        val original = NoteDocument(strokes = listOf(ink, ink.copy(color = 987)))
        assertEquals(listOf(original.strokes[1]), original.cleanMagicArea(area, setOf(0)).strokes)
        assertSame(original, original.cleanMagicArea(area, emptySet()))
    }

    @Test fun dotAndHighlighterCanBeCleaned() {
        val dot = line(.5f to .5f)
        val highlighter = line(.4f to .4f, .6f to .6f).copy(tool = InkTool.HIGHLIGHTER)
        assertTrue(NoteDocument(strokes = listOf(dot, highlighter)).cleanMagicArea(area).strokes.isEmpty())
    }

    @Test fun untouchedAreaDoesNotCreateHistory() {
        val original = NoteDocument(strokes = listOf(line(.1f to .1f, .2f to .2f)))
        assertSame(original, original.cleanMagicArea(area))
    }

    @Test fun lassoDoesNotEraseOutsidePolygonWithinItsBounds() {
        val triangle = listOf(InkPoint(.2f,.2f), InkPoint(.8f,.2f), InkPoint(.2f,.8f))
        val outside = line(.7f to .7f)
        assertEquals(listOf(outside), NoteDocument(strokes = listOf(outside, line(.3f to .3f))).cleanMagicArea(triangle).strokes)
    }

    @Test fun concaveLassoSplitsAtEveryCrossing() {
        val polygon = listOf(.2f to .2f, .8f to .2f, .8f to .8f, .6f to .8f, .6f to .4f,
            .4f to .4f, .4f to .8f, .2f to .8f).map { InkPoint(it.first, it.second) }
        val result = NoteDocument(strokes = listOf(line(.1f to .6f, .9f to .6f))).cleanMagicArea(polygon).strokes
        assertEquals(3, result.size)
        assertEquals(.4f, result[1].points.first().x, 1e-6f)
        assertEquals(.6f, result[1].points.last().x, 1e-6f)
    }

    @Test fun collinearBorderIsSplitWithoutRemovingOutsidePortions() {
        val result = NoteDocument(strokes = listOf(line(.1f to .3f, .9f to .3f))).cleanMagicArea(area).strokes
        assertEquals(2, result.size)
        assertEquals(.3f, result[0].points.last().x, 1e-6f)
        assertEquals(.7f, result[1].points.first().x, 1e-6f)
    }

    @Test fun invalidRegionsDoNotModifyNotes() {
        val original = NoteDocument(strokes = listOf(line(.5f to .5f)))
        for (invalid in listOf(emptyList(), listOf(InkPoint(0f,0f)), objectPoints(.3f,.3f,.3f,.7f),
            area + InkPoint(Float.NaN, .5f), area + InkPoint(2f, 0f))) assertSame(original, original.cleanMagicArea(invalid))
    }

    @Test fun explicitEnglishAndTurkishCleanupCommandsAreLocalButQuestionsStayQuestions() {
        listOf("Clean the area, please.", " CLEAR THE SELECTED AREA! ", "Seçili alanı temizle.", "Alanı temizle")
            .forEach { assertTrue(it, isMagicCleanupRequest(it)) }
        listOf("Explain how to clean the area", "Do not clean the area", "What does alanı temizle mean?", "")
            .forEach { assertFalse(it, isMagicCleanupRequest(it)) }
    }
}
