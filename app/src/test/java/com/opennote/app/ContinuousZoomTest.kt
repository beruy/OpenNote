package com.opennote.app

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.*
import org.junit.Test

class ContinuousZoomTest {
    private val pages = listOf(PageSize(), PageSize(1100f, 800f), PageSize(1000f, 1300f))
    private val layout = ContinuousLayout(pages, IntSize(900, 1100), false, false, 8, 72)

    @Test fun focalPointStaysOnTheSamePaperAcrossDifferentPageSizes() {
        val oldAxis = layout.axis(1f)
        val newAxis = layout.axis(3f)
        val scroll = oldAxis.starts[1] + 100f
        val before = 150f
        val after = 190f
        val next = layout.focalScroll(oldAxis, newAxis, 1f, 3f, scroll, before, after)
        val fraction = (scroll + before - oldAxis.starts[1]) / layout.mainSize(1, 1f)
        assertEquals(newAxis.starts[1] + fraction * layout.mainSize(1, 3f), next + after, .002f)
        val back = layout.focalScroll(newAxis, oldAxis, 3f, 1f, next, after, before)
        assertEquals(scroll, back, .002f)
    }

    @Test fun betweenPageFocusPreservesGapAndScrollClampsAtBothEnds() {
        val fit = layout.axis(1f)
        val zoomed = layout.axis(4f)
        val next = layout.focalScroll(fit, zoomed, 1f, 4f, fit.starts[1] - 104f, 100f, 100f)
        assertEquals(zoomed.starts[1] - 4f, next + 100f, .002f)
        assertEquals(0f, layout.focalScroll(fit, zoomed, 1f, 4f, 0f, 0f, 200f), 0f)
        assertEquals(fit.maxScroll.toFloat(),
            layout.focalScroll(zoomed, fit, 4f, 1f, zoomed.maxScroll.toFloat(), 1000f, 0f), 0f)
        val (index, offset) = zoomed.anchor(next)
        assertEquals(next, zoomed.scrollPosition(index, offset).toFloat(), .5f)
    }

    @Test fun measuredSheetConvertsScreenInkUsingTheSameScrollAndPan() {
        val scroll = layout.axis(3f).starts[1] + 540f
        val (origin, measured) = layout.sheetBounds(1, 3f, -400f, scroll)
        assertEquals(3 * 900, measured.width)
        assertEquals(-540, origin.y)
        val view = PageViewport(measured.width.toFloat(), measured.height.toFloat(), pageSize = pages[1], edgeToEdge = true)
        val point = InkPoint(.66f * pages[1].width, .63f * pages[1].height)
        val local = view.toScreen(point)
        val screen = InkPoint(origin.x + local.x, origin.y + local.y)
        val back = view.toPage(InkPoint(screen.x - origin.x, screen.y - origin.y))
        assertEquals(point.x, back.x, .001f)
        assertEquals(point.y, back.y, .001f)
        assertEquals(0f, layout.crossPan(50f, MIN_PAGE_ZOOM), 0f)
        assertEquals(2250f, layout.crossPan(Float.MAX_VALUE, MAX_PAGE_ZOOM), 0f)
    }

    @Test fun horizontalSpreadScalesBothSlotsAndKeepsAnOddLastSlot() {
        val horizontal = ContinuousLayout(List(3) { PageSize() }, IntSize(1100, 900), true, true, 8, 72)
        val (left, leftSize) = horizontal.sheetBounds(0, 2f, 0f, 0f)
        val (right, rightSize) = horizontal.sheetBounds(1, 2f, 0f, 0f)
        val (_, lastSize) = horizontal.sheetBounds(2, 2f, 0f, 0f)
        assertEquals(leftSize, rightSize)
        assertEquals(leftSize, lastSize)
        assertEquals(left.y, right.y)
        assertEquals(16, right.x - left.x - leftSize.width)
    }
}
