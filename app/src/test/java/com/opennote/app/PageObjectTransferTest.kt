package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class PageObjectTransferTest {
    private val a4 = PageSize(1000f, 1414f)

    @Test fun neighboursFollowThePageArrangement() {
        assertEquals(3, neighbourPage(2, 5, PageArrangement.VERTICAL, PageExit.BOTTOM))
        assertEquals(1, neighbourPage(2, 5, PageArrangement.VERTICAL, PageExit.TOP))
        assertNull(neighbourPage(2, 5, PageArrangement.VERTICAL, PageExit.RIGHT))
        assertNull(neighbourPage(4, 5, PageArrangement.VERTICAL, PageExit.BOTTOM))
        assertNull(neighbourPage(0, 5, PageArrangement.VERTICAL, PageExit.TOP))
        assertEquals(3, neighbourPage(2, 5, PageArrangement.HORIZONTAL, PageExit.RIGHT))
        assertNull(neighbourPage(2, 5, PageArrangement.HORIZONTAL, PageExit.BOTTOM))
        assertEquals(1, neighbourPage(0, 5, PageArrangement.TWO_PAGES, PageExit.RIGHT))
        assertNull(neighbourPage(1, 5, PageArrangement.TWO_PAGES, PageExit.RIGHT))
        assertEquals(0, neighbourPage(1, 5, PageArrangement.TWO_PAGES, PageExit.LEFT))
        assertEquals(3, neighbourPage(1, 5, PageArrangement.TWO_PAGES, PageExit.BOTTOM))
        assertNull(neighbourPage(3, 5, PageArrangement.TWO_PAGES, PageExit.BOTTOM))
    }

    @Test fun exitNeedsThePointerBeyondTheMargin() {
        assertNull(pageExit(500f, 1420f, a4, 12f))
        assertEquals(PageExit.BOTTOM, pageExit(500f, 1430f, a4, 12f))
        assertEquals(PageExit.TOP, pageExit(500f, -20f, a4, 12f))
        assertEquals(PageExit.RIGHT, pageExit(1050f, 700f, a4, 12f))
        // Past a corner, the side crossed farther wins.
        assertEquals(PageExit.BOTTOM, pageExit(1020f, 1500f, a4, 12f))
    }

    @Test fun droppingBelowLandsOnTheNextPageUnderTheFinger() {
        // Top-left 100 units below the page plus a 10-unit gap: 90 units into the next, equal-sized page.
        val landing = crossPagePlacement(200f, 1414f + 100f, a4, a4, PageExit.BOTTOM, 10f)
        assertEquals(0.2f, landing.x, 1e-5f)
        assertEquals(90f / 1414f, landing.y, 1e-5f)
        val above = crossPagePlacement(200f, -60f, a4, a4, PageExit.TOP, 10f)
        assertEquals((1414f - 50f) / 1414f, above.y, 1e-5f)
    }

    @Test fun movedObjectsLeaveTheSourceAndKeepTheirPhysicalSize() {
        val small = PageSize(500f, 707f)
        val box = Ink(objectPoints(0.1f, 0.1f, 0.3f, 0.2f), 0, 2f, InkTool.SHAPE)
        val keep = Ink(listOf(InkPoint(0.5f, 0.5f), InkPoint(0.6f, 0.6f)), 0, 2f)
        val source = NoteDocument(strokes = listOf(box, keep), pageSize = a4)
        val target = NoteDocument(strokes = listOf(keep), pageSize = small)
        val (from, to, placed) = transferObjects(source, target, setOf(0), 0.1f, 0.1f)!!
        assertEquals(listOf(keep), from.strokes)
        assertEquals(setOf(1), placed)
        val moved = selectionBounds(to.strokes, placed)!!
        // 200 units wide on the large page is 200 units (0.4) on the half-width page.
        assertEquals(0.4f, moved.maxX - moved.minX, 1e-4f)
        assertEquals(0.1f, moved.minX, 1e-4f)
    }

    @Test fun objectsAreKeptInsideTheTargetPage() {
        val box = Ink(objectPoints(0.1f, 0.1f, 0.3f, 0.2f), 0, 2f, InkTool.SHAPE)
        val source = NoteDocument(strokes = listOf(box), pageSize = a4)
        val target = NoteDocument(pageSize = a4)
        val (_, to, placed) = transferObjects(source, target, setOf(0), 0.95f, -0.2f)!!
        val moved = selectionBounds(to.strokes, placed)!!
        assertEquals(1f, moved.maxX, 1e-4f)
        assertEquals(0f, moved.minY, 1e-4f)
    }

    @Test fun lockedObjectsAreNotMoved() {
        val locked = Ink(objectPoints(0.1f, 0.1f, 0.3f, 0.2f), 0, 2f, InkTool.SHAPE, locked = true)
        val source = NoteDocument(strokes = listOf(locked), pageSize = a4)
        assertNull(transferObjects(source, NoteDocument(pageSize = a4), setOf(0), 0f, 0f))
    }
}

class WholePercentSliderTest {
    private val ranges = listOf(1f..10f, 1f..30f, 1f..40f)

    @Test fun everyWholePercentRoundTrips() {
        for (range in ranges) for (percent in 0..100) {
            val value = sliderValue(percent.toFloat(), range)
            assertEquals("$range $percent", "$percent%", sliderPercentText(wholePercentValue(value, range), range))
            assertEquals(value, wholePercentValue(value, range), 1e-5f)
        }
    }

    @Test fun buttonsMoveOnePercentAndClamp() {
        val range = 1f..10f
        var value = range.start
        repeat(10) { value = stepWholePercent(value, range, 1) }
        assertEquals("10%", sliderPercentText(value, range))
        assertEquals(range.start, stepWholePercent(range.start, range, -1), 0f)
        assertEquals(range.endInclusive, stepWholePercent(range.endInclusive, range, 1), 0f)
    }

    @Test fun oldWholeNumberWidthsStillWork() {
        // A width of 4 saved before this change shows as 33% and steps to 34%.
        assertEquals("33%", sliderPercentText(4f, 1f..10f))
        assertEquals("34%", sliderPercentText(stepWholePercent(4f, 1f..10f, 1), 1f..10f))
    }
}

class CrossPageDragGeometryTest {
    @Test fun landingKeepsTheGrabbedPointUnderTheFinger() {
        val a4 = PageSize(1000f, 1414f)
        // Held 50 units right and 20 units below the selection's top-left corner at (0.2, 0.3) on the source.
        val grab = InkPoint(0.2f * 1000f + 50f, 0.3f * 1414f + 20f)
        val landing = landingUnderFinger(InkPoint(0.5f, 0.5f), a4, grab, 0.2f, 0.3f, a4)
        assertEquals((500f - 50f) / 1000f, landing.x, 1e-5f)
        assertEquals((707f - 20f) / 1414f, landing.y, 1e-5f)
        // On a page half as wide, the same physical offset is twice as large in normalized units.
        val small = PageSize(500f, 707f)
        val onSmall = landingUnderFinger(InkPoint(0.5f, 0.5f), small, grab, 0.2f, 0.3f, a4)
        assertEquals((250f - 50f) / 500f, onSmall.x, 1e-5f)
    }

    @Test fun autoScrollOnlyNearTheEdges() {
        assertEquals(0f, edgeScrollSpeed(500f, 0f, 1000f, 50f, 20f), 0f)
        assertEquals(-20f, edgeScrollSpeed(0f, 0f, 1000f, 50f, 20f), 1e-5f)
        assertEquals(10f, edgeScrollSpeed(975f, 0f, 1000f, 50f, 20f), 1e-5f)
        assertEquals(20f, edgeScrollSpeed(1200f, 0f, 1000f, 50f, 20f), 1e-5f)
        // A list too small for two edge zones never scrolls by itself.
        assertEquals(0f, edgeScrollSpeed(10f, 0f, 80f, 50f, 20f), 0f)
    }

    @Test fun placedViewportPutsThePageWhereAsked() {
        val page = PageSize(1000f, 1414f)
        val view = placedViewport(page, 800f, 1200f, 0.5f, 30f, 40f)
        assertEquals(0.5f, view.scale, 1e-5f)
        assertEquals(30f, view.left, 1e-3f)
        assertEquals(40f, view.top, 1e-3f)
        val corner = view.toScreen(InkPoint(1000f, 1414f))
        assertEquals(30f + 500f, corner.x, 1e-3f)
        assertEquals(40f + 707f, corner.y, 1e-3f)
    }
}
