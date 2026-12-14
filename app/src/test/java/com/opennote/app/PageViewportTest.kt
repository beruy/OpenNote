package com.opennote.app

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.*
import org.junit.Test

class PageViewportTest {
    @Test fun libraryDropUsesTheScrolledPageAndRejectsItsClippedPart() {
        val view = PageViewport(600f, 850f, zoom = 2f, pageSize = PageSize(1200f, 800f))
        val origin = androidx.compose.ui.geometry.Offset(80f, -100f)
        val area = CanvasDropArea(origin, Rect(80f, 60f, 680f, 750f), view)
        assertNull(area.normalizedAt(androidx.compose.ui.geometry.Offset(300f, 20f)))
        val center = view.toScreen(InkPoint(600f, 400f))
        val mapped = area.normalizedAt(origin + androidx.compose.ui.geometry.Offset(center.x, center.y))!!
        assertEquals(.5f, mapped.x, .0001f)
        assertEquals(.5f, mapped.y, .0001f)
    }
    @Test fun zoomFitsInkInTheVisiblePartOfAScrolledPage() {
        val view = PageViewport(1000f, 1414f, edgeToEdge = true)
        val visible = Rect(0f, 450f, 1000f, 1050f)
        val bounds = SelectionBounds(.25f, .5f, .65f, .72f)
        val fitted = view.fitContent(bounds, visible)
        val top = fitted.toScreen(InkPoint(bounds.minX * PAGE_WIDTH, bounds.minY * PAGE_HEIGHT))
        val bottom = fitted.toScreen(InkPoint(bounds.maxX * PAGE_WIDTH, bounds.maxY * PAGE_HEIGHT))
        assertTrue(visible.contains(androidx.compose.ui.geometry.Offset(top.x, top.y)))
        assertTrue(visible.contains(androidx.compose.ui.geometry.Offset(bottom.x, bottom.y)))
        assertTrue(fitted.zoom > 1f)
        assertEquals(2.5f, fitted.zoomTo(2.5f, visible).zoom, .001f)
    }

    @Test fun selectionMenuRemainsInTheVisibleSliceOfThePage() {
        val visible = Rect(80f, 500f, 950f, 1050f)
        val above = selectionMenuPosition(100f, 510f, 200f, 550f, 1000f, 1414f,
            300f, 48f, 8f, 56f, visible)
        val below = selectionMenuPosition(900f, 1060f, 970f, 1240f, 1000f, 1414f,
            300f, 48f, 8f, 56f, visible)
        for (position in listOf(above, below)) {
            assertTrue(position.x >= visible.left && position.x + 300f <= visible.right)
            assertTrue(position.y >= visible.top && position.y + 48f <= visible.bottom)
        }
    }
    @Test fun continuousSheetsFillNewTabletWidthsWithoutDistortingPaper() {
        for (width in listOf(600f, 900f, 1200f, 1848f, 2960f)) {
            val height = width * PAGE_HEIGHT / PAGE_WIDTH
            val view = PageViewport(0f, 0f, edgeToEdge = true).resized(width, height)
            assertEquals(0f, view.left, 0.001f)
            assertEquals(0f, view.top, 0.001f)
            val corner = view.toScreen(InkPoint(PAGE_WIDTH, PAGE_HEIGHT))
            assertEquals(width, corner.x, 0.001f)
            assertEquals(height, corner.y, 0.001f)
            val restored = view.toPage(view.toScreen(InkPoint(250f, 500f)))
            assertEquals(250f, restored.x, 0.001f)
            assertEquals(500f, restored.y, 0.001f)
        }
    }

    @Test fun rotationPreservesZoomAndPageFocus() {
        val portrait = PageViewport(1600f, 2000f, zoom = 5.55f, panX = 80f, panY = -120f)
        val focus = portrait.toPage(InkPoint(portrait.width / 2, portrait.height / 2))
        val landscape = portrait.resized(2560f, 1200f)
        val rotatedFocus = landscape.toPage(InkPoint(landscape.width / 2, landscape.height / 2))
        assertEquals(5.55f, landscape.zoom, 0.001f)
        assertEquals(focus.x, rotatedFocus.x, 0.001f)
        assertEquals(focus.y, rotatedFocus.y, 0.001f)
        val roundTrip = landscape.resized(portrait.width, portrait.height)
        assertEquals(portrait.panX, roundTrip.panX, 0.01f)
        assertEquals(portrait.panY, roundTrip.panY, 0.01f)
    }

    @Test fun initialMeasurementFitsButZeroMeasurementDoesNotResetExistingView() {
        assertEquals(PageViewport(1000f, 1400f), PageViewport(0f, 0f).resized(1000f, 1400f))
        val view = PageViewport(1000f, 1400f, zoom = 3f, panY = 60f)
        assertEquals(view, view.resized(0f, 0f))
        assertEquals(view, view.resized(1000f, 1400f))
    }

    @Test fun pageKeepsSameAspectRatioInPortraitAndLandscape() {
        for (view in listOf(PageViewport(1600f, 2000f), PageViewport(2560f, 1100f))) {
            val origin = view.toScreen(InkPoint(0f, 0f))
            val corner = view.toScreen(InkPoint(PAGE_WIDTH, PAGE_HEIGHT))
            assertEquals(PAGE_WIDTH / PAGE_HEIGHT, (corner.x - origin.x) / (corner.y - origin.y), 0.0001f)
            assertTrue(origin.x >= 0 && origin.y >= 0)
            assertTrue(corner.x <= view.width && corner.y <= view.height)
        }
    }

    @Test fun screenMappingRoundTripsAfterZoomAndPan() {
        val view = PageViewport(1000f, 1414f).transform(InkPoint(500f, 707f), InkPoint(600f, 750f), 3f)
        val point = InkPoint(234f, 567f)
        val restored = view.toPage(view.toScreen(point))
        assertEquals(point.x, restored.x, 0.001f)
        assertEquals(point.y, restored.y, 0.001f)
    }

    @Test fun zoomKeepsPagePointUnderFingerCentroid() {
        val view = PageViewport(1000f, 1414f)
        val oldCenter = InkPoint(400f, 600f)
        val newCenter = InkPoint(430f, 620f)
        val anchor = view.toPage(oldCenter)
        val transformed = view.transform(oldCenter, newCenter, 2f).toScreen(anchor)
        assertEquals(newCenter.x, transformed.x, 0.001f)
        assertEquals(newCenter.y, transformed.y, 0.001f)
    }

    @Test fun zoomAndPanAreBoundedAndFitIsRecoverable() {
        val view = PageViewport(1000f, 1414f)
        val extreme = view.transform(InkPoint(500f, 707f), InkPoint(100000f, -100000f), 100f)
        assertEquals(6f, extreme.zoom, 0f)
        assertTrue(extreme.left < view.width)
        assertTrue(extreme.top + PAGE_HEIGHT * extreme.scale > 0)
        val small = extreme.transform(InkPoint(500f, 707f), InkPoint(500f, 707f), 0.001f)
        assertEquals(.5f, small.zoom, 0f)
        assertEquals(view, PageViewport(view.width, view.height))
    }

    @Test fun editorPageStartsJustBelowTheToolbarAndKeepsItsMapping() {
        // A tall phone screen: the page is limited by width and used to float in the middle.
        val view = PageViewport(0f, 0f, alignTop = true).resized(1000f, 2000f)
        assertEquals(20f, view.top, 0.001f)
        assertTrue(PageViewport(1000f, 2000f).top > view.top)
        val corner = view.toScreen(InkPoint(PAGE_WIDTH, PAGE_HEIGHT))
        assertTrue(corner.y <= view.height)
        // Zooming keeps the page point under the fingers, and rotation keeps the vertical focus.
        val oldCenter = InkPoint(400f, 600f); val newCenter = InkPoint(430f, 620f)
        val anchor = view.toPage(oldCenter)
        val zoomed = view.transform(oldCenter, newCenter, 2f)
        assertEquals(newCenter.x, zoomed.toScreen(anchor).x, 0.001f)
        assertEquals(newCenter.y, zoomed.toScreen(anchor).y, 0.001f)
        val focus = zoomed.toPage(InkPoint(500f, 1000f))
        val rotated = zoomed.resized(2000f, 1000f)
        val rotatedFocus = rotated.toPage(InkPoint(1000f, 500f))
        assertEquals(focus.y, rotatedFocus.y, 0.01f)
        // Zoomed out, the page still rests at the top; continuous sheets are unaffected.
        assertEquals(20f, view.transform(InkPoint(500f, 20f), InkPoint(500f, 20f), 0.5f).top, 0.001f)
        assertEquals(0f, PageViewport(1000f, 1414f, edgeToEdge = true, alignTop = true).top, 0.001f)
    }

    @Test fun marginTouchesAreOutsidePaper() {
        val view = PageViewport(2560f, 1100f)
        assertFalse(view.contains(InkPoint(10f, 550f)))
        assertTrue(view.contains(InkPoint(1280f, 550f)))
    }

    @Test fun eraserHitsSameInkAfterTransform() {
        val ink = Ink(listOf(InkPoint(0.2f, 0.5f), InkPoint(0.8f, 0.5f)), 0, 4f)
        val view = PageViewport(2560f, 1100f, zoom = 4f, panX = 60f, panY = -40f)
        val screen = view.toScreen(InkPoint(PAGE_WIDTH / 2, PAGE_HEIGHT / 2))
        val point = view.toPage(screen)
        assertTrue(ink.hitByEraser(point, point, PAGE_WIDTH, PAGE_HEIGHT, 12f / view.scale))
        val normalized = view.normalized(screen)
        assertEquals(0.5f, normalized.x, 0.001f)
        assertEquals(0.5f, normalized.y, 0.001f)
    }
}
