package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScribbleTest {
    private val page = PageSize()
    private fun line(vararg p: Pair<Float, Float>) = p.map { InkPoint(it.first, it.second) }

    /** A zigzag over x 0.30..0.40, sweeping [sweeps] times while drifting down a little. */
    private fun zigzag(sweeps: Int) = (0..sweeps * 8).map { i ->
        val phase = i % 16; val t = if (phase <= 8) phase / 8f else (16 - phase) / 8f
        InkPoint(0.30f + 0.10f * t, 0.30f + 0.0004f * i)
    }

    @Test fun backAndForthIsAScribble() {
        assertTrue(isScribble(zigzag(6), page))
    }

    @Test fun writingAlongTheLineIsNot() {
        // Loops moving on to the right, like joined-up "eeee".
        val cursive = (0..120).map { i -> val a = i * 0.35; InkPoint(0.2f + i * 0.002f + 0.01f * kotlin.math.cos(a).toFloat(), 0.3f + 0.01f * kotlin.math.sin(a).toFloat()) }
        assertFalse(isScribble(cursive, page))
        assertFalse(isScribble(line(0.1f to 0.1f, 0.5f to 0.1f), page))
    }

    @Test fun aScribbleErasesOnlyWhatItCrosses() {
        val word = Ink(line(0.31f to 0.302f, 0.35f to 0.304f, 0.39f to 0.302f), 0, 3f)
        val elsewhere = Ink(line(0.7f to 0.7f, 0.75f to 0.72f), 0, 3f)
        val picture = Ink(objectPoints(0.3f, 0.29f, 0.4f, 0.32f), 0, 1f, InkTool.IMAGE)
        val hit = scribbledOut(listOf(word, elsewhere, picture), zigzag(6), page, 2f)
        assertEquals(setOf(0), hit)
    }

    @Test fun shadingInsideShapeKeepsTheOutlineAndEarlierShading() {
        val spec = ShapeSpec(ShapeKind.RECTANGLE, line(.25f to .25f, .45f to .38f))
        val outline = Ink(spec.outline(3f,page),0,3f,InkTool.SHAPE,shape = spec)
        val shading = Ink(zigzag(6),0,3f)
        val doc = NoteDocument(strokes = listOf(outline,shading),pageSize = page)
        val nextPass = zigzag(6).map { it.copy(y = it.y + .003f) }
        assertTrue(isScribble(nextPass,page))
        assertTrue(isDrawingFill(doc,nextPass))
        assertTrue(scribbleChanges(doc,nextPass,2f) { error("No text layout needed") }.isEmpty)
        val painted = doc.add(Ink(nextPass,0,3f))
        assertEquals(3,painted.strokes.size)
        assertEquals(doc.strokes,painted.undoLast().strokes)
    }

    @Test fun shadingInsideFreehandClosedOutlineAlsoStaysInk() {
        val outline = Ink(line(.25f to .25f,.45f to .25f,.45f to .38f,.25f to .38f,.25f to .25f),0,3f)
        val doc = NoteDocument(strokes = listOf(outline,Ink(zigzag(6),0,3f)),pageSize = page)
        assertTrue(scribbleChanges(doc,zigzag(6),2f) { error("No text layout needed") }.isEmpty)
        val open = outline.copy(points = outline.points.dropLast(1))
        assertFalse(isDrawingFill(doc.copy(strokes = listOf(open)),zigzag(6)))
    }

    @Test fun scratchOutNeverRemovesStructuredOrFilledShapes() {
        val frame = line(.31f to .295f,.39f to .32f)
        val spec = ShapeSpec(ShapeKind.RECTANGLE,frame)
        val outline = Ink(spec.outline(3f,page),0,3f,InkTool.SHAPE,shape = spec)
        val filled = outline.copy(tool = InkTool.FILLED_SHAPE)
        assertTrue(scribbledOut(listOf(outline,filled),zigzag(6),page,2f).isEmpty())
    }

    @Test fun anotherDrawingDoesNotPreventCrossingOutWriting() {
        val outline = Ink(line(.7f to .7f,.9f to .7f,.9f to .9f,.7f to .9f,.7f to .7f),0,3f)
        val word = Ink(line(.31f to .302f,.35f to .304f,.39f to .302f),0,3f)
        val doc = NoteDocument(strokes = listOf(outline,word),pageSize = page)
        assertEquals(setOf(1),scribbleChanges(doc,zigzag(6),2f) { error("No text layout needed") }.remove)
    }

    @Test fun ellipseBoundingBoxAloneDoesNotCountAsItsInterior() {
        val spec = ShapeSpec(ShapeKind.ELLIPSE,line(.2f to .2f,.6f to .6f))
        val outline = Ink(spec.outline(3f,page),0,3f,InkTool.SHAPE,shape = spec)
        val corner = zigzag(6).map { InkPoint(.205f+(it.x-.3f)*.2f,.205f+(it.y-.3f)*.2f) }
        assertFalse(isDrawingFill(NoteDocument(strokes = listOf(outline),pageSize = page),corner))
    }

    @Test fun wordsAreJoinedWithOneSpace() {
        assertEquals("Red Blood", appendWords("Red", "Blood"))
        assertEquals("cell", appendWords("", " cell "))
        assertEquals("is ", appendWords("is ", " "))
    }

    @Test fun handwritingBecomesTextInOneUndoStep() {
        val box = Ink(objectPoints(0.1f, 0.1f, 0.5f, 0.15f), 0, 28f, InkTool.TEXT, text = "Red")
        val pen = Ink(line(0.2f to 0.3f, 0.3f to 0.31f), 0, 3f)
        val doc = NoteDocument(pageSize = page).add(box).add(pen)
        val next = doc.exchange(setOf(1), mapOf(0 to box.copy(text = "Red Blood")))
        assertEquals(listOf("Red Blood"), next.strokes.map { it.text })
        assertEquals(doc.strokes, next.undoLast().strokes)
    }
}
