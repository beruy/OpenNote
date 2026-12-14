package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class ScreenshotRegionTest {
    private val size = PageSize(1000f, 1400f)
    @Test fun regionUsesTwiceTheScreenResolutionAndKeepsItsPageOffset() {
        val region = ScreenshotRegion.create(objectPoints(0.2f, 0.3f, 0.6f, 0.8f), size, 1.5f)
        assertEquals(1200, region.width)
        assertEquals(2100, region.height)
        assertEquals(3f, region.pixelsPerUnit, 0f)
        assertEquals(0.2f, region.left, 0f)
        assertEquals(0.3f, region.top, 0f)
    }
    @Test fun zoomedRegionsAreCappedWithoutChangingAspectRatio() {
        val region = ScreenshotRegion.create(objectPoints(0f, 0f, 1f, 1f), size, 12f)
        assertEquals(4096, region.height)
        assertTrue(region.width <= 4096)
        assertEquals(1000f / 1400f, region.width.toFloat() / region.height, 0.001f)
    }
    @Test fun freeformMaskIsPreservedInsteadOfBecomingItsBoundingRectangle() {
        val triangle = listOf(InkPoint(0.1f, 0.1f), InkPoint(0.9f, 0.1f), InkPoint(0.5f, 0.9f))
        val region = ScreenshotRegion.create(triangle, size, 1f)
        assertEquals(triangle, region.outline)
        assertFalse(insidePolygon(InkPoint(0.15f, 0.8f), region.outline))
        assertTrue(insidePolygon(InkPoint(0.5f, 0.5f), region.outline))
    }
    @Test fun invalidEmptyAndDegenerateRegionsAreRejected() {
        for (outline in listOf(emptyList(), objectPoints(0.5f, 0.2f, 0.5f, 0.8f),
            listOf(InkPoint(Float.NaN, 0f), InkPoint(0f, 1f), InkPoint(1f, 0f)))) {
            assertThrows(IllegalArgumentException::class.java) { ScreenshotRegion.create(outline, size, 1f) }
        }
    }
    @Test fun transparentCaptureOmitsBackgroundLayersButKeepsOrdinaryPictures() {
        val background = Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f, InkTool.IMAGE, locked = true, isBackground = true)
        val picture = background.copy(locked = false, isBackground = false)
        val pen = Ink(listOf(InkPoint(0.5f, 0.5f)), 0, 3f)
        val page = NoteDocument(strokes = listOf(background, picture, pen))
        assertEquals(listOf(background, picture, pen), screenshotStrokes(page, true))
        assertEquals(listOf(picture, pen), screenshotStrokes(page, false))
        assertEquals(listOf(background, picture, pen), page.strokes)
    }
    @Test fun foldedStickyContentsStayHiddenWithEitherBackgroundSetting() {
        val sticky = stickyNote(InkPoint(0.5f, 0.5f), size).foldedSticky(size)
        val hidden = Ink(listOf(InkPoint(0.5f, 0.5f)), 0, 3f)
        val page = NoteDocument(strokes = listOf(sticky, hidden))
        assertEquals(listOf(sticky), screenshotStrokes(page, true))
        assertEquals(listOf(sticky), screenshotStrokes(page, false))
    }
    @Test fun selectionBoundsIncludeStrokeEdgesAndStayOnThePage() {
        val pen = Ink(listOf(InkPoint(0f, 0.2f), InkPoint(0.5f, 0.2f)), 0, 20f)
        val outline = requireNotNull(selectionScreenshotOutline(listOf(pen), setOf(0), size))
        assertEquals(0f, outline.minOf { it.x }, 0f)
        assertTrue(outline.maxOf { it.x } > 0.5f)
        assertTrue(outline.minOf { it.y } < 0.2f)
        assertNotNull(ScreenshotRegion.create(outline, size, 1f))
        assertNull(selectionScreenshotOutline(listOf(pen), emptySet(), size))
    }
}
