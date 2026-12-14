package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class ZoomWritingTest {
    @Test fun windowMatchesPhysicalPageAspectAndViewportMapsBothCorners() {
        val page = PageSize(1000f, 1400f)
        val window = fitWritingWindow(SelectionBounds(0.1f, 0.2f, 0.5f, 0.4f), page, 1200f, 300f)
        assertEquals(100f / 1400, window.maxY - window.minY, 0.00001f)
        val view = writingViewport(window, page, 1200f, 300f)
        val a = view.toScreen(InkPoint(window.minX * page.width, window.minY * page.height))
        val b = view.toScreen(InkPoint(window.maxX * page.width, window.maxY * page.height))
        assertEquals(0f, a.x, 0.001f); assertEquals(0f, a.y, 0.001f)
        assertEquals(1200f, b.x, 0.001f); assertEquals(300f, b.y, 0.001f)
    }
    @Test fun movingAndResizingAtThePageEdgeNeverChangesItsExtentOrLeavesThePage() {
        val box = SelectionBounds(0.6f, 0.8f, 1f, 1f)
        val moved = moveWritingWindow(box, 0.5f, 0.5f)
        assertEquals(box, moved)
        val fitted = fitWritingWindow(box, PageSize(), 800f, 400f)
        assertTrue(fitted.minX >= 0f && fitted.minY >= 0f && fitted.maxX <= 1f && fitted.maxY <= 1f)
        val origin = moveWritingWindow(fitted, -3f, -3f)
        assertEquals(0f, origin.minX, 0.00001f); assertEquals(0f, origin.minY, 0.00001f)
        assertEquals(fitted.maxX - fitted.minX, origin.maxX - origin.minX, 0.00001f)
    }
}
