package com.opennote.app

import kotlin.math.PI
import org.junit.Assert.*
import org.junit.Test

class ArcTest {
    private val controls = listOf(InkPoint(0.2f, 0.2f), InkPoint(0.8f, 0.6f))
    @Test fun appendedOrdinalAndDefaults() {
        assertEquals(ShapeKind.LOGARITHM.ordinal + 1, ShapeKind.ARC.ordinal)
        assertEquals(ShapeKind.ARC.ordinal + 1, ShapeKind.OPEN_ARC.ordinal)
        val arc = ShapeSpec(ShapeKind.ARC, controls)
        assertEquals(0.25f, arc.detail)
        assertTrue(arc.kind.canFill)
        assertFalse(arc.kind.roundable)
        val outline = arc.outline(3f)
        assertEquals(outline.first(), outline.last())
        assertEquals(0.5f, outline.first().x, 0.0001f)
        assertEquals(0.8f, outline[1].x, 0.0001f)
        assertEquals(0.6f, outline[outline.lastIndex - 1].y, 0.0001f)
    }
    @Test fun sweepHandleSurvivesRotationAndNonSquarePage() {
        val page = PageSize(1200f, 800f)
        for (sweep in listOf(MIN_ARC_SWEEP, 0.25f, 0.5f, 0.75f, 1f)) {
            val arc = ShapeSpec(ShapeKind.ARC, controls, rotation = (PI / 6).toFloat(), detail = sweep)
            val handle = arc.handles(3f, page).single { it.index == ARC_ANGLE_HANDLE }
            assertEquals(sweep, arc.moveHandle(handle.index, handle.point, 3f, page).detail, 0.0001f)
            assertTrue(arc.outline(3f, page).all { it.x.isFinite() && it.y.isFinite() })
        }
    }

    @Test fun legacyZeroSweepProducesVisibleGeometry() {
        for (kind in listOf(ShapeKind.ARC, ShapeKind.OPEN_ARC)) {
            assertTrue(ShapeSpec(kind, controls, detail = 0f).outline(3f).distinct().size >= 2)
        }
    }
}
