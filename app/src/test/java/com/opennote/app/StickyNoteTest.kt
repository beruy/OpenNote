package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StickyNoteTest {
    private val page = PageSize()
    private fun stroke(vararg p: Pair<Float, Float>) = Ink(p.map { InkPoint(it.first, it.second) }, 0xFF000000.toInt(), 3f)
    private fun bounds(ink: Ink) = selectionBounds(listOf(ink), setOf(0))!!

    private fun noteWithWriting(): NoteDocument {
        val sticky = stickyNote(InkPoint(0.5f, 0.4f), page)
        return NoteDocument(pageSize = page)
            .add(stroke(0.1f to 0.1f, 0.15f to 0.12f))          // 0: off the note, below it in the layers
            .add(sticky)                                          // 1: the note
            .add(stroke(0.45f to 0.38f, 0.55f to 0.42f))        // 2: writing on the note
            .add(stroke(0.9f to 0.9f, 0.92f to 0.95f))          // 3: elsewhere
    }

    @Test fun newNoteIsAboutThreeInchesSquareAndOnThePage() {
        val box = bounds(stickyNote(InkPoint(0.98f, 0.02f), page))
        assertEquals(STICKY_SIZE_MM / page.widthMm, box.maxX - box.minX, 1e-4f)
        assertEquals(STICKY_SIZE_MM / page.heightMm, box.maxY - box.minY, 1e-4f)
        assertTrue(box.minX >= 0f && box.maxX <= 1f && box.minY >= 0f && box.maxY <= 1f)
    }

    @Test fun selectingTheNoteTakesTheWritingOnIt() {
        val doc = noteWithWriting()
        assertEquals(setOf(1, 2), withContents(doc.strokes, setOf(1)))
        // Writing alone stays alone.
        assertEquals(setOf(2), withContents(doc.strokes, setOf(2)))
    }

    @Test fun inkUnderTheNoteIsNotCarried() {
        val doc = NoteDocument(pageSize = page).add(stroke(0.48f to 0.4f, 0.52f to 0.41f)).add(stickyNote(InkPoint(0.5f, 0.4f), page))
        assertEquals(setOf(1), withContents(doc.strokes, setOf(1)))
    }

    @Test fun movingTheNoteMovesItsWriting() {
        val doc = noteWithWriting()
        val moved = doc.transform(withContents(doc.strokes, setOf(1)), 0.1f, 0.05f, 1f)
        assertEquals(bounds(doc.strokes[2]).minX + 0.1f, bounds(moved.strokes[2]).minX, 1e-4f)
        assertEquals(doc.strokes[3], moved.strokes[3])
    }

    @Test fun draggingASideStretchesOnlyThePaper() {
        val doc = noteWithWriting()
        val chosen = withContents(doc.strokes, setOf(1))
        val box = selectionBounds(doc.strokes, chosen)!!
        val wider = edgeResizedBounds(box, 1, InkPoint(box.maxX + 0.1f, 0.4f))
        assertEquals(box.maxX + 0.1f, wider.maxX, 1e-4f)
        assertEquals(box.minY, wider.minY, 1e-6f)
        val resized = doc.resizeContainers(chosen, wider)
        assertEquals(box.maxX + 0.1f, bounds(resized.strokes[1]).maxX, 1e-4f)
        assertEquals(doc.strokes[2], resized.strokes[2])
    }

    @Test fun sidesNeverCrossOrLeaveThePage() {
        val box = SelectionBounds(0.2f, 0.2f, 0.4f, 0.4f)
        assertEquals(0.2f + MIN_CONTAINER_SIZE, edgeResizedBounds(box, 1, InkPoint(0.1f, 0.3f)).maxX, 1e-6f)
        assertEquals(0f, edgeResizedBounds(box, 0, InkPoint(0.3f, -0.5f)).minY, 1e-6f)
        assertEquals(1f, edgeResizedBounds(box, 2, InkPoint(0.3f, 1.5f)).maxY, 1e-6f)
    }

    @Test fun stickyNotesSurviveSaving() {
        val doc = NoteDocument(pageSize = page).add(stickyNote(InkPoint(0.5f, 0.5f), page, STICKY_COLORS[3]))
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(doc, it) }.toByteArray()
        val back = NoteCodec.read(ByteArrayInputStream(bytes)).strokes.single()
        assertEquals(InkTool.STICKY, back.tool)
        assertEquals(STICKY_COLORS[3], back.fillColor)
    }

    @Test fun eraserLeavesStickyNotesAlone() {
        assertEquals(InkCategory.STICKY_NOTES, stickyNote(InkPoint(0.5f, 0.5f), page).category)
    }

    @Test fun turningAPageBackAndForthRestoresIt() {
        val doc = noteWithWriting()
        val turned = doc.rotatedQuarter(true)
        assertEquals(page.height, turned.pageSize.width, 0f)
        // Clockwise: the top-left corner of a portrait page goes to the top right.
        val p = turned.strokes[0].points.first()
        assertEquals(1f - 0.1f, p.x, 1e-5f)
        assertEquals(0.1f, p.y, 1e-5f)
        val back = turned.rotatedQuarter(false)
        assertEquals(page, back.pageSize)
        doc.strokes.zip(back.strokes).forEach { (a, b) ->
            a.points.zip(b.points).forEach { (x, y) -> assertEquals(x.x, y.x, 1e-5f); assertEquals(x.y, y.y, 1e-5f) }
        }
        assertTrue(turned.undo.isEmpty())
    }

    @Test fun turnedShapesKeepTheirSize() {
        val spec = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(0.2f, 0.2f), InkPoint(0.4f, 0.3f)))
        val doc = NoteDocument(pageSize = page).add(Ink(spec.outline(3f, page), 0, 3f, InkTool.SHAPE, spec))
        val turned = doc.rotatedQuarter(true).strokes.single()
        val before = bounds(doc.strokes.single()); val after = bounds(turned)
        // Width on the old page becomes height on the turned one (in page units).
        assertEquals((before.maxX - before.minX) * page.width, (after.maxY - after.minY) * page.width, 2f)
        assertEquals((before.maxY - before.minY) * page.height, (after.maxX - after.minX) * page.height, 2f)
    }

    @Test fun foldingHidesTheWritingAndOpeningBringsItBack() {
        val doc = noteWithWriting()
        val open = doc.strokes[1]
        val folded = open.foldedSticky(page)
        assertTrue(folded.isFoldedSticky)
        val box = bounds(folded)
        assertEquals(FOLDED_STICKY_MM / page.widthMm, box.maxX - box.minX, 1e-4f)
        val foldedDoc = doc.replace(mapOf(1 to folded))
        assertEquals(setOf(2), hiddenByFoldedStickies(foldedDoc.strokes))
        assertEquals(3, foldedDoc.shownStrokes().size)
        // The hidden writing still belongs to the note, so it moves with the circle.
        assertEquals(setOf(1, 2), withContents(foldedDoc.strokes, setOf(1)))
        val reopened = folded.unfoldedSticky()
        assertEquals(open.points, reopened.points)
        assertEquals("", reopened.text)
    }

    @Test fun aMovedCircleOpensWhereItIs() {
        val folded = noteWithWriting().strokes[1].foldedSticky(page)
        val moved = folded.copy(points = folded.points.map { it.copy(x = it.x - 0.1f) })
        val opened = moved.unfoldedSticky()
        assertEquals(moved.points[0].x, opened.points[0].x, 1e-5f)
    }

    @Test fun theTopBarHasTheFoldButtonAtItsRightEnd() {
        val note = stickyNote(InkPoint(0.5f, 0.4f), page)
        val box = bounds(note)
        val barY = box.minY + 0.5f * STICKY_BAR_MM / page.heightMm
        assertEquals(StickyBarPart.FOLD, note.stickyBarPart(InkPoint(box.maxX - 0.005f, barY), page))
        assertEquals(StickyBarPart.MOVE, note.stickyBarPart(InkPoint((box.minX + box.maxX) / 2, barY), page))
        assertEquals(null, note.stickyBarPart(InkPoint((box.minX + box.maxX) / 2, (box.minY + box.maxY) / 2), page))
    }

    @Test fun everyStraightSidedShapeCanBeRoundedButNotCircles() {
        val triangle = ShapeSpec(ShapeKind.TRIANGLE, listOf(InkPoint(0.2f, 0.2f), InkPoint(0.5f, 0.5f)))
        val round = triangle.copy(rounding = 0.5f)
        assertTrue(round.outline(3f, page).size > triangle.outline(3f, page).size)
        // The top point is cut back: no outline point is as high as the sharp apex.
        assertTrue(round.outline(3f, page).minOf { it.y } > triangle.outline(3f, page).minOf { it.y } + 1e-4f)
        assertTrue(!ShapeKind.ELLIPSE.roundable)
        val circle = ShapeSpec(ShapeKind.ELLIPSE, listOf(InkPoint(0.2f, 0.2f), InkPoint(0.4f, 0.3f)))
        assertEquals(4, circle.handles(3f, page).count { it.index >= EDGE_HANDLE })
    }

    @Test fun oneCornerCanBeRoundedAlone() {
        val triangle = ShapeSpec(ShapeKind.TRIANGLE, listOf(InkPoint(0.2f, 0.2f), InkPoint(0.5f, 0.5f)))
        val handles = triangle.handles(3f, page, individual = true).filter { it.index <= CORNER_ROUND_HANDLE }
        assertEquals(3, handles.size)
        val corner = triangle.sharpCorners(3f, page)[1]
        val moved = triangle.moveHandle(CORNER_ROUND_HANDLE - 1, InkPoint(corner.x - 0.06f, corner.y - 0.04f), 3f, page)
        assertEquals(3, moved.cornerRounds.size)
        assertTrue(moved.cornerRounds[1] > 0f && moved.cornerRounds[0] == 0f && moved.cornerRounds[2] == 0f)
    }

    @Test fun keepAspectRatioKeepsTheFrameProportions() {
        val box = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(0.2f, 0.2f), InkPoint(0.4f, 0.3f)))
        val moved = box.moveHandle(2, InkPoint(0.6f, 0.32f), 3f, page, keepAspect = true)
        val (a, b) = moved.controls
        val before = 0.2f * page.width / (0.1f * page.height)
        assertEquals(before, (b.x - a.x) * page.width / ((b.y - a.y) * page.height), 1e-3f)
    }

    @Test fun roundedShapesSurviveSaving() {
        val spec = ShapeSpec(ShapeKind.STAR, listOf(InkPoint(0.2f, 0.2f), InkPoint(0.5f, 0.5f)), rounding = 0.3f,
            cornerRounds = List(10) { it / 10f })
        val doc = NoteDocument(pageSize = page).add(Ink(spec.outline(3f, page), 0, 3f, InkTool.SHAPE, spec))
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(doc, it) }.toByteArray()
        assertEquals(spec, NoteCodec.read(ByteArrayInputStream(bytes)).strokes.single().shape)
    }
}
