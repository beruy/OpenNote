package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class ShapeReferenceGeometryTest {
    private val a = InkPoint(100f, 200f)
    private val b = InkPoint(400f, 500f)

    @Test fun wavesUseTheWholeDraggedHeight() {
        for (kind in listOf(ShapeKind.SINE, ShapeKind.COSINE)) {
            val points = shapeOutlinePage(kind, a, b, 4f)
            assertEquals(200f, points.minOf { it.y }, 0.001f)
            assertEquals(500f, points.maxOf { it.y }, 0.001f)
        }
    }

    @Test fun cubicFollowsBothEndpointsInAllFourDragDirections() {
        for (end in listOf(b, InkPoint(400f, 50f), InkPoint(20f, 500f), InkPoint(20f, 50f))) {
            val points = shapeOutlinePage(ShapeKind.CUBIC, a, end, 4f)
            assertEquals(a, points.first())
            assertEquals(end, points.last())
            assertEquals((a.y + end.y)/2, points[48].y, 0.001f)
        }
    }

    @Test fun parabolaFlipsWhenDraggingUpward() {
        val down = shapeOutlinePage(ShapeKind.PARABOLA, a, b, 4f)
        val up = shapeOutlinePage(ShapeKind.PARABOLA, b, a, 4f)
        assertEquals(500f, down[48].y, 0.001f)
        assertEquals(200f, up[48].y, 0.001f)
    }

    @Test fun sphereHasNoStraightDiameterConnector() {
        val points = shapeOutlinePage(ShapeKind.SPHERE, a, b, 4f)
        assertEquals(points[72].x, points[73].x, 0.001f)
        assertEquals(points[72].y, points[73].y, 0.001f)
        assertEquals(387.5f, points.drop(73).maxOf { it.y }, 0.001f)
    }

    @Test fun curveStartsAndEndsAtThePointerAndBendsToBothSidesEvenForHorizontalDrag() {
        val end = InkPoint(400f, a.y)
        val points = shapeOutlinePage(ShapeKind.CURVE, a, end, 4f)
        assertEquals(a, points.first()); assertEquals(end, points.last())
        assertTrue(points.minOf { it.y } < a.y)
        assertTrue(points.maxOf { it.y } > a.y)
        val flat = shapeOutlinePage(ShapeKind.CURVE, a, end, 4f, detail = 0f)
        assertTrue(flat.all { kotlin.math.abs(it.y-a.y) < 0.001f })
    }

    @Test fun amplitudeHandlesLieOnTheCurveAndDoNotJumpOnTouch() {
        val page = PageSize(800f,1200f)
        for (kind in listOf(ShapeKind.CURVE,ShapeKind.SINE,ShapeKind.COSINE)) {
            val spec = ShapeSpec(kind,listOf(InkPoint(0.2f,0.3f),InkPoint(0.7f,0.6f)),rotation=0.3f,detail=0.35f)
            val handle = spec.handles(4f,page).single { it.index == -1 }
            assertEquals(spec.detail,spec.moveHandle(-1,handle.point,4f,page).detail,0.0001f)
            assertTrue(spec.outline(4f,page).any { kotlin.math.hypot(it.x-handle.point.x,it.y-handle.point.y)<0.0001f })
        }
    }
}
