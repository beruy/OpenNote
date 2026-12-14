package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class StickyPlanningTest {
    private val size = PageSize()
    private fun sticky() = stickyNote(InkPoint(.5f, .5f), size)

    @Test fun authorSurvivesFoldSaveMoveAndReopen() {
        val note = sticky().withStickyAuthor("Berna; Çağrı 👋")
        val folded = note.foldedSticky(size)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(NoteDocument(strokes = listOf(folded)), it) }.toByteArray()
        val restored = NoteCodec.read(ByteArrayInputStream(bytes)).strokes.single()
        val moved = restored.copy(points = restored.points.map { it.copy(x = it.x - .05f) })
        val opened = moved.unfoldedSticky()
        assertEquals(note.stickyAuthor, opened.stickyAuthor)
        note.points.zip(opened.points).forEach { (before, after) ->
            assertEquals(before.x - .05f, after.x, .00001f)
            assertEquals(before.y, after.y, .00001f)
        }
    }

    @Test fun authorEditAndRemovalPreserveCollapsedGeometryAndUndo() {
        val folded = sticky().withStickyAuthor("First").foldedSticky(size)
        val edited = folded.withStickyAuthor("Second")
        assertTrue(edited.isFoldedSticky)
        assertEquals(folded.stickyArea(), edited.stickyArea())
        assertEquals("Second", edited.stickyAuthor)
        val cleared = edited.withStickyAuthor("")
        assertEquals("", cleared.stickyAuthor)
        assertEquals(folded.stickyArea(), cleared.unfoldedSticky().points)
        val page = NoteDocument(strokes = listOf(folded))
        assertEquals(page.strokes, page.replace(mapOf(0 to edited)).undoLast().strokes)
    }

    @Test fun legacyFoldedNotesStillOpenAndInvalidAuthorDataIsIgnored() {
        val note = sticky()
        val legacy = note.foldedSticky(size)
        assertFalse(legacy.text.contains(';'))
        assertEquals("", legacy.stickyAuthor)
        assertEquals(note.points, legacy.unfoldedSticky().points)
        assertEquals("", note.copy(text = "sticky-author:invalid!").stickyAuthor)
    }

    @Test fun authorNameIsBoundedAndSingleLine() {
        assertEquals("A B C", sticky().withStickyAuthor(" A\nB\tC ").stickyAuthor)
        assertEquals(60, sticky().withStickyAuthor("a".repeat(100)).stickyAuthor.length)
        val ink = Ink(listOf(InkPoint(.1f, .1f)), 0, 1f)
        assertEquals(ink, ink.withStickyAuthor("Name"))
    }

    @Test fun resizedRotatedStickyUsesItsActualSkewedFrameForHitTesting() {
        val note = sticky().copy(points = listOf(InkPoint(.2f, .2f), InkPoint(.6f, .25f),
            InkPoint(.8f, .65f), InkPoint(.4f, .6f)))
        val (u, v) = note.stickyLocal(InkPoint(.46f, .495f), size)!!
        assertEquals(.3f, u, .00001f)
        assertEquals(.7f, v, .00001f)
        assertNull(note.stickyLocal(InkPoint(.26f, .395f), size)) // u=-.1, v=.5
        val foldButton = InkPoint(.2f + .4f * .95f + .2f * .02f, .2f + .05f * .95f + .4f * .02f)
        assertEquals(StickyBarPart.FOLD, note.stickyBarPart(foldButton, size))
    }

    private fun foldedPage(): NoteDocument {
        val paper = sticky().withStickyAuthor("Berna").foldedSticky(size)
        val writing = Ink(listOf(InkPoint(.44f, .45f), InkPoint(.52f, .52f)), 0xFF18243B.toInt(), 3f)
        return NoteDocument(strokes = listOf(paper, writing), pageSize = size)
    }

    private fun assertPoints(expected: List<InkPoint>, actual: List<InkPoint>) {
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (a, b) ->
            assertEquals(a.x, b.x, .00001f); assertEquals(a.y, b.y, .00001f)
        }
    }

    @Test fun onlyContentsPresentAtCollapseAreHiddenMovedAndRestoredAfterSaving() {
        val paper = sticky().withStickyAuthor("Review")
        val checkbox = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(.44f, .45f), InkPoint(.48f, .48f)))
        val shape = Ink(checkbox.outline(3f, size), 0xFF18243B.toInt(), 3f, InkTool.SHAPE, checkbox)
        val later = Ink(listOf(InkPoint(.45f, .46f), InkPoint(.51f, .49f)), 0xFF18243B.toInt(), 3f)
        val folded = NoteDocument(strokes = listOf(paper, shape)).toggleSticky(0).add(later)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(folded, it) }.toByteArray()
        val restored = NoteCodec.read(ByteArrayInputStream(bytes))
        assertEquals(folded, restored)
        assertEquals(setOf(1), hiddenByFoldedStickies(restored.strokes))
        assertEquals(listOf(2), handwritingForTextConversion(restored.strokes, setOf(1, 2)))
        val moved = restored.transform(setOf(0), .07f, 0f, 1f)
        assertEquals(later, moved.strokes[2])
        assertNotEquals(shape.shape, moved.strokes[1].shape)
        val open = moved.toggleSticky(0)
        assertEquals("Review", open.strokes[0].stickyAuthor)
        assertNull(open.strokes[1].stickyFoldOwner)
        assertEquals(later, open.strokes[2])
        assertTrue(hiddenByFoldedStickies(open.strokes).isEmpty())
        assertEquals(moved, open.undoLast().copy(redo = moved.redo))
    }

    @Test fun reopeningOuterNoteAndPastingACopyKeepInnerFoldIndependent() {
        val outer = sticky()
        val inner = outer.copy(points = objectPoints(.43f, .43f, .57f, .57f))
        val writing = Ink(listOf(InkPoint(.46f, .47f), InkPoint(.52f, .51f)), 0, 3f)
        val nested = NoteDocument(strokes = listOf(outer, inner, writing)).toggleSticky(1).toggleSticky(0)
        assertEquals(setOf(1, 2), hiddenByFoldedStickies(nested.strokes))
        val copied = nested.addAll(nested.strokes.withFreshGroups())
        val reopened = copied.toggleSticky(3)
        assertEquals(setOf(1, 2, 5), hiddenByFoldedStickies(reopened.strokes))
        assertEquals(setOf(1, 2), hiddenByFoldedStickies(reopened.toggleSticky(4).strokes))
    }

    @Test fun turningThePageKeepsCollapsedWritingHiddenAndTheAuthorAttached() {
        val page = foldedPage()
        val turned = page.rotatedQuarter(true)
        assertEquals(setOf(1), hiddenByFoldedStickies(turned.strokes))
        assertPoints(page.strokes[0].stickyArea().map { InkPoint(1f - it.y, it.x) }, turned.strokes[0].unfoldedSticky().points)
        assertEquals("Berna", turned.strokes[0].stickyAuthor)
        val back = turned.rotatedQuarter(false)
        assertPoints(page.strokes[0].stickyArea(), back.strokes[0].stickyArea())
        assertPoints(page.strokes[1].points, back.strokes[1].points)
    }

    @Test fun foldingARotatedNoteAtThePageEdgeDoesNotShiftItsPaper() {
        val paper = sticky().copy(points = listOf(InkPoint(.99f, .3f), InkPoint(.99f, .5f),
            InkPoint(.75f, .5f), InkPoint(.75f, .3f)))
        val folded = paper.foldedSticky(size)
        assertTrue(folded.points.all { it.x in 0f..1f && it.y in 0f..1f })
        assertPoints(paper.points, folded.stickyArea())
        assertPoints(paper.points, folded.unfoldedSticky().points)
    }

    @Test fun scalingCollapsedPaperAlsoScalesItsHiddenWritingAndCanBeUndone() {
        val page = foldedPage()
        val box = selectionBounds(page.strokes, setOf(0))!!
        val scaled = page.transform(setOf(0), .03f, .01f, 1.4f)
        fun map(p: InkPoint) = InkPoint(box.minX + (p.x - box.minX) * 1.4f + .03f,
            box.minY + (p.y - box.minY) * 1.4f + .01f)
        assertPoints(page.strokes[0].stickyArea().map(::map), scaled.strokes[0].stickyArea())
        assertPoints(page.strokes[1].points.map(::map), scaled.strokes[1].points)
        assertEquals(setOf(1), hiddenByFoldedStickies(scaled.strokes))
        assertEquals(page.strokes, scaled.undoLast().strokes)
    }

    @Test fun resizingCollapsedPaperMapsTheHiddenFrameAndWritingTogether() {
        val page = foldedPage()
        val box = selectionBounds(page.strokes, setOf(0))!!
        val target = box.copy(maxX = box.minX + (box.maxX - box.minX) * 1.3f,
            maxY = box.minY + (box.maxY - box.minY) * 1.5f)
        val resized = page.resizeObjects(setOf(0), target)
        fun map(p: InkPoint) = InkPoint(box.minX + (p.x - box.minX) * 1.3f, box.minY + (p.y - box.minY) * 1.5f)
        assertPoints(page.strokes[0].stickyArea().map(::map), resized.strokes[0].stickyArea())
        assertPoints(page.strokes[1].points.map(::map), resized.strokes[1].points)
        assertEquals(setOf(1), hiddenByFoldedStickies(resized.strokes))
        assertEquals(page.strokes, resized.undoLast().strokes)
    }

    @Test fun collapsedRotationRetainsHandwritingContainmentAndReverses() {
        val page = foldedPage()
        val rotated = page.rotateObjects(setOf(0), 35f)
        assertNotEquals(page.strokes[1], rotated.strokes[1])
        assertEquals(setOf(1), hiddenByFoldedStickies(rotated.strokes))
        val restored = rotated.rotateObjects(setOf(0), -35f)
        assertPoints(page.strokes[0].stickyArea(), restored.strokes[0].stickyArea())
        assertPoints(page.strokes[1].points, restored.strokes[1].points)
    }

    @Test fun movingOrGrowingACollapsedMarkerNeverCropsHiddenPaperOrWriting() {
        val page = foldedPage()
        val moved = page.transform(setOf(0), .9f, .9f, 1f)
        val footprint = selectionFootprintBounds(moved.strokes, setOf(0, 1))!!
        assertEquals(1f, footprint.maxX, .00001f); assertEquals(1f, footprint.maxY, .00001f)
        assertEquals(setOf(1), hiddenByFoldedStickies(moved.strokes))
        val box = selectionBounds(page.strokes, setOf(0))!!
        assertEquals(page, page.resizeObjects(setOf(0), box.scaled(5f)))
        val enlarged = page.transform(setOf(0), 0f, 0f, 10f)
        assertTrue(enlarged.strokes[0].stickyArea().all { it.x in 0f..1f && it.y in 0f..1f })
        assertEquals(setOf(1), hiddenByFoldedStickies(enlarged.strokes))
    }

    @Test fun flippingCollapsedPaperRetainsWritingAndCanBeReversed() {
        val page = foldedPage()
        val flipped = page.flipObjects(setOf(0), true)
        assertEquals(setOf(1), hiddenByFoldedStickies(flipped.strokes))
        val back = flipped.flipObjects(setOf(0), true)
        assertPoints(page.strokes[0].stickyArea(), back.strokes[0].stickyArea())
        assertPoints(page.strokes[1].points, back.strokes[1].points)
    }

    @Test fun stretchingAnOpenPaperSideLeavesCollapsedNotesAndTheirWritingIntact() {
        val folded = foldedPage()
        val open = stickyNote(InkPoint(.15f, .15f), size)
        val page = folded.copy(strokes = folded.strokes + open)
        val box = selectionBounds(page.strokes, setOf(0, 2))!!
        val resized = page.resizeContainers(setOf(0, 2), box.copy(maxX = box.maxX + .05f))
        assertEquals(page.strokes[0], resized.strokes[0])
        assertEquals(page.strokes[1], resized.strokes[1])
        assertNotEquals(page.strokes[2], resized.strokes[2])
    }
}
