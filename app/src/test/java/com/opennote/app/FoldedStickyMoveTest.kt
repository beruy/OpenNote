package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FoldedStickyMoveTest {
    private val page = PageSize()

    /** A note about 70% of the page wide with writing near its right side, folded. */
    private fun foldedWideNote(): NoteDocument {
        val wide = Ink(objectPoints(.1f, .3f, .8f, .7f), 0xFF000000.toInt(), 1f, InkTool.STICKY, fillColor = STICKY_COLORS.first())
        val doc = NoteDocument(pageSize = page).add(wide)
            .add(Ink(listOf(InkPoint(.7f, .5f), InkPoint(.75f, .52f)), 0, 3f))
        return doc.toggleSticky(0)
    }

    @Test fun theCircleGoesAnywhereAndTheHiddenWritingStaysOnThePage() {
        val folded = foldedWideNote()
        val circle = selectionBounds(folded.strokes, setOf(0))!!
        val moved = folded.transform(setOf(0), .85f - circle.minX, 0f, 1f)
        // The circle reaches the right side of the page, far beyond where the whole paper would fit.
        assertEquals(.85f, selectionBounds(moved.strokes, setOf(0))!!.minX, 1e-4f)
        assertTrue(moved.strokes.all { ink -> ink.points.all { it.x in 0f..1f && it.y in 0f..1f } })
        assertTrue(moved.strokes[0].stickyArea().all { it.x in -1e-4f..1.0001f })
    }

    @Test fun openingAfterAMoveBringsTheWritingOntoThePaper() {
        val moved = foldedWideNote().let { doc ->
            val circle = selectionBounds(doc.strokes, setOf(0))!!
            doc.transform(setOf(0), .85f - circle.minX, .1f, 1f)
        }
        val opened = moved.toggleSticky(0)
        assertTrue(!opened.strokes[0].isFoldedSticky)
        // The paper opens on the page and the writing lies on it, where it was on the paper before.
        assertEquals(setOf(1), containedObjects(opened.strokes, 0))
        val paper = selectionBounds(opened.strokes, setOf(0))!!
        val writing = opened.strokes[1].points.first()
        assertEquals(.6f / .7f, (writing.x - paper.minX) / (paper.maxX - paper.minX), 1e-3f)
        assertTrue(paper.minX >= 0f && paper.maxX <= 1f)
    }

    @Test fun olderFoldedNotesStillOpenWhereTheirCircleIs() {
        // Saved by an earlier version: the paper's corners as when folded, the circle moved since.
        val old = Ink(objectPoints(.3f, .3f, .35f, .34f), 0, 1f, InkTool.STICKY,
            text = "sticky-folded:0.1,0.3,0.5,0.3,0.5,0.6,0.1,0.6")
        assertTrue(old.isFoldedSticky)
        assertEquals(.3f, old.stickyArea().first().x, 1e-5f)
        assertEquals(.3f, old.unfoldedSticky().points.first().x, 1e-5f)
    }

    @Test fun aShiftedNoteFoldsBackWhereItsCircleWas() {
        val moved = foldedWideNote().let { doc ->
            val circle = selectionBounds(doc.strokes, setOf(0))!!
            doc.transform(setOf(0), .85f - circle.minX, .1f, 1f)
        }
        val circleBefore = selectionBounds(moved.strokes, setOf(0))!!
        val opened = moved.toggleSticky(0)
        // The paper had to move left to fit; folding again puts the circle back, writing still hidden.
        val refolded = opened.toggleSticky(0)
        val circleAfter = selectionBounds(refolded.strokes, setOf(0))!!
        assertEquals(circleBefore.minX, circleAfter.minX, 1e-4f)
        assertEquals(circleBefore.minY, circleAfter.minY, 1e-4f)
        assertEquals(setOf(1), hiddenByFoldedStickies(refolded.strokes))
        // Opening once more gives the same paper again.
        opened.strokes[0].points.zip(refolded.toggleSticky(0).strokes[0].points).forEach { (a, b) ->
            assertEquals(a.x, b.x, 1e-4f); assertEquals(a.y, b.y, 1e-4f)
        }
    }

    @Test fun anUnshiftedNoteFoldsAtItsCorner() {
        val small = stickyNote(InkPoint(.5f, .5f), page)
        val doc = NoteDocument(pageSize = page).add(small)
        val opened = doc.toggleSticky(0).toggleSticky(0)
        assertEquals(small.points, opened.strokes[0].points)
        assertEquals(null, opened.strokes[0].circleOffset)
        assertEquals(small.points[0], opened.toggleSticky(0).strokes[0].points[0])
    }

    @Test fun theRememberedCircleKeepsTheAuthor() {
        val note = Ink(objectPoints(.1f, .3f, .8f, .7f), 0, 1f, InkTool.STICKY).withStickyAuthor("Berna")
        val doc = NoteDocument(pageSize = page).add(note).toggleSticky(0)
        val circle = selectionBounds(doc.strokes, setOf(0))!!
        val opened = doc.transform(setOf(0), .85f - circle.minX, 0f, 1f).toggleSticky(0).strokes[0]
        assertTrue(opened.circleOffset != null)
        assertEquals("Berna", opened.stickyAuthor)
        assertEquals("Berna", opened.foldedSticky(page).stickyAuthor)
    }
}
