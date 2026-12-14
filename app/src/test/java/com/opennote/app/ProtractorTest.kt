package com.opennote.app

import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtractorTest {
    private val size = PageSize(1000f, 1414f)
    private val p = ProtractorState(0.5f, 0.5f, 0f, 300f)
    private fun page(x: Float, y: Float) = InkPoint(500f + x, 707f + y)

    @Test fun insideCoversHalfDiscAndBand() {
        assertTrue(insideProtractor(page(0f, -250f), p, size))
        assertTrue(insideProtractor(page(200f, 20f), p, size))
        assertFalse(insideProtractor(page(0f, -320f), p, size))
        assertFalse(insideProtractor(page(0f, 60f), p, size))
    }

    @Test fun edgesAreFound() {
        assertEquals(PROTRACTOR_ARC, protractorEdgeNear(page(0f, -305f), p, size, 20f))
        assertEquals(PROTRACTOR_BASE, protractorEdgeNear(page(50f, 35f), p, size, 20f))
        assertEquals(0, protractorEdgeNear(page(0f, -150f), p, size, 20f))
    }

    @Test fun projectionLandsOnArc() {
        val q = projectToProtractorEdge(InkPoint(0.7f, 0.3f), p, PROTRACTOR_ARC, size)
        val dx = q.x * size.width - 500f; val dy = q.y * size.height - 707f
        assertEquals(300f, sqrt(dx * dx + dy * dy), 0.5f)
        assertTrue(dy < 0f)
    }

    @Test fun rotatedProjectionLandsOnBase() {
        val turned = p.copy(angle = 90f)
        val q = projectToProtractorEdge(InkPoint(0.2f, 0.52f), turned, PROTRACTOR_BASE, size)
        val (_, across) = protractorLocal(InkPoint(q.x * size.width, q.y * size.height), turned, size)
        assertEquals(300f * PROTRACTOR_BAND, across, 0.5f)
    }

    @Test fun rulerSizeKeepsScaleButChangesBand() {
        val big = RulerState(0.5f, 0.5f, 0f, 2f)
        assertEquals(RULER_LENGTH * 2f, big.length, 0.01f)
        assertTrue(big.thickness > RULER_THICKNESS)
        assertEquals(RULER_LENGTH * RULER_MAX_SIZE, RulerState(0.5f, 0.5f, 0f, 10f).length, 0.01f)
        val edge = InkPoint(500f, 707f + big.thickness / 2 + 3f)
        assertEquals(1, rulerEdgeNear(edge, big, size, 10f))
    }
}
