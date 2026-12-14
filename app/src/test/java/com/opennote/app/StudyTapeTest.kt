package com.opennote.app

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class StudyTapeTest {
    private val page = PageSize(1200f, 800f)
    private val from = InkPoint(.2f, .25f)
    private val to = InkPoint(.7f, .75f)

    @Test fun markerKeepsLegacyPatternsAndPreservesNewSuffixWhenToggled() {
        val legacy = studyTape(listOf(from, to), DEFAULT_TAPE_COLOR, 40f)
        assertEquals("opennote-study-tape:covered", legacy.text)
        assertEquals(StudyTapeShape.LINE, legacy.studyTapeShape)
        assertEquals(StudyTapePattern.SOLID, legacy.studyTapePattern)
        assertEquals(StudyTapePattern.GRID, legacy.copy(text = "${legacy.text}|GRID").studyTapePattern)
        val shaped = studyTape(framedTapeOutline(ShapeKind.RECTANGLE, from, to, page),
            DEFAULT_TAPE_COLOR, 40f, StudyTapePattern.DIAGONAL, StudyTapeShape.RECTANGLE)
        assertEquals("opennote-study-tape:covered|DIAGONAL|RECT", shaped.text)
        val revealed = shaped.toggledStudyTape()
        assertEquals("opennote-study-tape:revealed|DIAGONAL|RECT", revealed.text)
        assertEquals(shaped, revealed.toggledStudyTape())
        assertEquals(StudyTapePattern.DIAGONAL, revealed.studyTapePattern)
        assertEquals(StudyTapeShape.RECTANGLE, revealed.studyTapeShape)
        assertEquals(StudyTapeShape.LINE, shaped.copy(tool = InkTool.PEN).studyTapeShape)
        val unknown = legacy.copy(text = "${legacy.text}|DOTS|FUTURE|EXTRA")
        assertEquals(StudyTapeShape.LINE, unknown.studyTapeShape)
        assertEquals(unknown, unknown.toggledStudyTape().toggledStudyTape())
        assertEquals("opennote-study-tape:covered|SOLID|ELLIPSE",
            studyTape(emptyList(), 0, 40f, shape = StudyTapeShape.ELLIPSE).text)
    }

    @Test fun rectangleAndEllipseUseClosedOutlinesOnNonSquarePaper() {
        val rect = framedTapeOutline(ShapeKind.RECTANGLE, to, from, page)
        assertEquals(objectPoints(from.x, from.y, to.x, to.y) + from, rect)
        val ellipse = framedTapeOutline(ShapeKind.ELLIPSE, from, to, page)
        assertTrue(ellipse.size > 50)
        assertEquals(ellipse.first(), ellipse.last())
        ellipse.forEach { point ->
            val x = (point.x - .45f) / .25f
            val y = (point.y - .5f) / .25f
            assertEquals(1f, x * x + y * y, .0001f)
        }
        assertTrue(framedTapeOutline(ShapeKind.RECTANGLE, from, from.copy(y = .65f), page).isEmpty())
        val collinear = listOf(from, InkPoint(.3f, .35f), InkPoint(.4f, .45f))
        assertTrue(closeFreeformTape(collinear, page).isEmpty())
        val freeform = listOf(from, InkPoint(.6f,.25f), InkPoint(.5f,.7f))
        assertEquals(freeform + from, closeFreeformTape(freeform, page))
    }

    @Test fun areaHitUsesTheActualInteriorAndErasesAsOneObject() {
        val ellipse = studyTape(framedTapeOutline(ShapeKind.ELLIPSE, from, to, page),
            DEFAULT_TAPE_COLOR, 120f, shape = StudyTapeShape.ELLIPSE)
        val centre = InkPoint(.45f * page.width, .5f * page.height)
        val outside = InkPoint(.199f * page.width, .5f * page.height)
        val boxCorner = InkPoint(.21f * page.width, .26f * page.height)
        for (ink in listOf(ellipse, ellipse.toggledStudyTape())) {
            assertTrue(ink.hitByEraser(centre, centre, page.width, page.height, 0f))
            assertFalse(ink.hitByEraser(outside, outside, page.width, page.height, 0f))
            assertTrue(ink.hitByEraser(outside, outside, page.width, page.height, 2f))
            assertFalse(ink.hitByEraser(boxCorner, boxCorner, page.width, page.height, 0f))
            assertTrue(ink.eraseSegment(centre, centre, 2f, page).isEmpty())
            assertEquals(listOf(ink), ink.eraseSegment(boxCorner, boxCorner, 2f, page))
            assertTrue(ink.hitByEraser(InkPoint(0f, centre.y), InkPoint(page.width, centre.y), page.width, page.height, 0f))
        }
        val innerLasso = objectPoints(.41f, .47f, .49f, .53f)
        assertEquals(setOf(0), selectByLasso(listOf(ellipse), innerLasso))
        assertTrue(selectByLasso(listOf(ellipse), innerLasso, SelectionOptions(fullyContained = true)).isEmpty())
        assertEquals(setOf(0), selectByLasso(listOf(ellipse), objectPoints(.1f,.1f,.8f,.9f), SelectionOptions(fullyContained = true)))
        val line = studyTape(listOf(from, to), DEFAULT_TAPE_COLOR, 120f)
        assertEquals(120f, line.visualStrokeWidth, 0f)
        assertEquals(0f, ellipse.visualStrokeWidth, 0f)
    }

    @Test fun framedTapesAreAlignmentTargets() {
        val rectangle = studyTape(framedTapeOutline(ShapeKind.RECTANGLE, from, to, page),
            DEFAULT_TAPE_COLOR, 40f, shape = StudyTapeShape.RECTANGLE)
        val result = snapShapePoint(InkPoint(.699f,.749f), listOf(rectangle), emptySet(), .005f, .005f, page)
        assertEquals(to, result.point)
        assertEquals(AlignmentTargetKind.SHAPE_OR_OBJECT, result.alignmentX?.kind)
        assertEquals(AlignmentTargetKind.SHAPE_OR_OBJECT, result.alignmentY?.kind)
    }

    @Test fun shapedTapeSurvivesNoteStorageAndTheLocalSyncPatch() {
        val tape = studyTape(framedTapeOutline(ShapeKind.ELLIPSE, from, to, page),
            DEFAULT_TAPE_COLOR, 40f, StudyTapePattern.DOTS, StudyTapeShape.ELLIPSE).toggledStudyTape()
        val blank = NoteDocument(pageSize = page)
        val document = blank.add(tape)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(document, it) }.toByteArray()
        assertEquals(document, NoteCodec.read(bytes.inputStream()))
        val book = NamedNotebook("tape-test", "Study", Notebook(listOf(blank)), modified = 1)
        val base = NotebookLibrary(listOf(book), book.id)
        val next = base.metadata(book.id) { it.copy(notebook = Notebook(listOf(document)), modified = 2) }
        val patch = LocalSyncMedia().decode(LocalSyncMedia().encode(LocalSyncPatch.between(base, next)))
        assertEquals(tape, patch.applyTo(base).selected!!.notebook.page.strokes.single())
    }
}
