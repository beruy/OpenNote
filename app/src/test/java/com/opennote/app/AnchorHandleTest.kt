package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnchorHandleTest {
    private val page = PageSize()
    private fun box(kind: ShapeKind) = ShapeSpec(kind, listOf(InkPoint(0.2f, 0.2f), InkPoint(0.6f, 0.4f)))

    @Test fun oldShapesLookTheSame() {
        // The default detail keeps the triangle's point centred and the usual parallelogram slant.
        val triangle = box(ShapeKind.TRIANGLE).outline(3f, page)
        assertEquals(0.4f, triangle.first().x, 1e-4f)
        assertEquals(0.3f, box(ShapeKind.PARALLELOGRAM).outline(3f, page).first().x, 1e-4f)
    }

    @Test fun movingTheTopPointMakesAnyTriangle() {
        val spec = box(ShapeKind.TRIANGLE)
        assertEquals(1, spec.handles(3f, page).count { it.index == ANCHOR_HANDLE })
        val right = spec.moveHandle(ANCHOR_HANDLE, InkPoint(0.2f, 0.2f), 3f, page)
        assertEquals(0f, right.detail, 1e-4f)
        assertEquals(0.2f, right.outline(3f, page).first().x, 1e-4f)
    }

    @Test fun parallelogramTrapezoidAndCylinderReshape() {
        val slanted = box(ShapeKind.PARALLELOGRAM).moveHandle(ANCHOR_HANDLE, InkPoint(0.36f, 0.2f), 3f, page)
        assertEquals(0.8f, slanted.detail, 1e-3f)
        val narrow = box(ShapeKind.TRAPEZOID).moveHandle(ANCHOR_HANDLE, InkPoint(0.35f, 0.2f), 3f, page)
        assertTrue(narrow.detail > 0.5f)
        val deep = box(ShapeKind.CYLINDER).moveHandle(ANCHOR_HANDLE, InkPoint(0.4f, 0.28f), 3f, page)
        assertTrue(deep.detail > 0.5f)
    }

    @Test fun newShapesStartInTheirUsualForm() {
        assertEquals(0.5f, startDetail(ShapeKind.TRIANGLE, 0.2f), 0f)
        assertEquals(0.2f, startDetail(ShapeKind.STAR, 0.2f), 0f)
    }
}

class ManyPointedStarTest {
    @Test fun aStarCanHaveSixteenPoints() {
        val spec = ShapeSpec(ShapeKind.STAR, listOf(InkPoint(0.2f, 0.2f), InkPoint(0.5f, 0.5f)), corners = 16)
        assertEquals(33, spec.outline(3f).size)
        // Pulling the points handle close to the top gives the most points.
        val h = spec.handles(3f).single { it.index == STAR_POINTS_HANDLE }.point
        val more = spec.moveHandle(STAR_POINTS_HANDLE, InkPoint(0.35f + (h.x - 0.35f) * 0.5f, 0.2f), 3f)
        assertTrue(more.corners > 16 && more.corners <= MAX_STAR_POINTS)
    }
}
