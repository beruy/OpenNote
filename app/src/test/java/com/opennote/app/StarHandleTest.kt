package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** As in Notewise: the star's inner corner sets the depth, the tip after the top the number of points. */
class StarHandleTest {
    private val page = PageSize(1000f, 1000f)
    private val star = ShapeSpec(ShapeKind.STAR, listOf(InkPoint(0.3f, 0.3f), InkPoint(0.7f, 0.7f)))

    private fun at(degreesFromTop: Double, radius: Float): InkPoint {
        val a = Math.toRadians(degreesFromTop)
        return InkPoint(0.5f + 0.2f * radius * kotlin.math.sin(a).toFloat(), 0.5f - 0.2f * radius * kotlin.math.cos(a).toFloat())
    }

    @Test fun innerHandleOnlyChangesDepth() {
        val flatter = star.moveHandle(-1, at(20.0, 0.85f), 4f, page)
        assertEquals(5, flatter.corners)
        assertTrue(flatter.detail > star.detail)
        val sharper = star.moveHandle(-1, at(36.0, 0.2f), 4f, page)
        assertEquals(5, sharper.corners); assertTrue(sharper.detail < star.detail)
    }

    @Test fun tipHandleOnlyChangesThePointCount() {
        val tip = star.handles(4f, page).single { it.index == STAR_POINTS_HANDLE }.point
        assertEquals(72.0, Math.toDegrees(kotlin.math.atan2((tip.x - 0.5f).toDouble(), (0.5f - tip.y).toDouble())), 1.0)
        assertEquals(8, star.moveHandle(STAR_POINTS_HANDLE, at(45.0, 1f), 4f, page).corners)
        assertEquals(12, star.moveHandle(STAR_POINTS_HANDLE, at(30.0, 0.6f), 4f, page).corners)
        assertEquals(3, star.moveHandle(STAR_POINTS_HANDLE, at(120.0, 1f), 4f, page).corners)
        assertEquals(star.detail, star.moveHandle(STAR_POINTS_HANDLE, at(45.0, 0.3f), 4f, page).detail, 0f)
    }
}
