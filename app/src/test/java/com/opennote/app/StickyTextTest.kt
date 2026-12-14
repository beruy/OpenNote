package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class StickyTextTest {
    private val paper = stickyNote(InkPoint(.5f, .5f), PageSize()).withStickyAuthor("Berna")
    @Test fun newTextFollowsRotatedPaperAndTravelsAsItsContent() {
        val rotated = paper.copy(points = listOf(InkPoint(.2f,.2f), InkPoint(.6f,.25f), InkPoint(.8f,.65f), InkPoint(.4f,.6f)))
        val before = NoteDocument(strokes = listOf(rotated))
        val after = before.withStickyText(0, "Active site", 24f, 0, TextStyleSpec())
        assertEquals(rotated, after.strokes[0])
        assertEquals(setOf(0,1), withContents(after.strokes, setOf(0)))
        val local = after.strokes[1].points.map { rotated.stickyLocal(it, PageSize())!! }
        assertEquals(.08f, local[0].first, .00001f); assertEquals(.18f, local[0].second, .00001f)
        assertEquals(.92f, local[2].first, .00001f); assertEquals(.86f, local[2].second, .00001f)
        assertEquals(before.strokes, after.undoLast().strokes)
        val folded = after.replace(mapOf(0 to rotated.foldedSticky(PageSize())))
        assertEquals(setOf(1), hiddenByFoldedStickies(folded.strokes))
    }
    @Test fun editsKeepTextFrameAndHandwritingWithoutDuplicatingObjects() {
        val handwriting = Ink(listOf(InkPoint(.5f,.5f)), 0, 3f)
        val before = NoteDocument(strokes = listOf(paper, handwriting))
            .withStickyText(0, "First", 24f, 0, TextStyleSpec())
        val after = before.withStickyText(0, "Updated", 30f, 123, TextStyleSpec(bold = true))
        assertEquals(3, after.strokes.size)
        assertEquals(handwriting, after.strokes[1]); assertEquals(paper, after.strokes[0])
        assertEquals(before.strokes[2].points, after.strokes[2].points)
        assertEquals("Updated", after.strokes[2].text); assertTrue(after.strokes[2].textStyle.bold)
        assertEquals(before.strokes, after.undoLast().strokes)
    }
    @Test fun closedLockedAndInvalidTargetsCannotBeEdited() {
        for (ink in listOf(paper.copy(locked = true), paper.foldedSticky(PageSize()), paper.copy(tool = InkTool.IMAGE))) {
            val page = NoteDocument(strokes = listOf(ink))
            assertEquals(page, page.withStickyText(0, "Text", 24f, 0, TextStyleSpec()))
        }
        val page = NoteDocument(strokes = listOf(paper))
        assertEquals(page, page.withStickyText(0, " ", 24f, 0, TextStyleSpec()))
        assertEquals(page, page.withStickyText(0, "Text", Float.NaN, 0, TextStyleSpec()))
        assertEquals(page, page.withStickyText(-1, "Text", 24f, 0, TextStyleSpec()))
    }
}
