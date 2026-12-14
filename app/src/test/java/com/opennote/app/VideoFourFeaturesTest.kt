package com.opennote.app

import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoFourFeaturesTest {
    private val size = PageSize()

    /** A hyperbola-like arm drawn with a shaky hand. */
    private fun shakyArm(): List<InkPoint> = List(120) { i ->
        val t = i / 119f
        val y = 0.2f + 0.5f * t
        val x = 0.6f + 0.15f * (2 * t - 1) * (2 * t - 1) + 0.004f * sin(i * 1.7f)
        InkPoint(x, y)
    }

    private fun wobble(points: List<InkPoint>): Float = points.windowed(3).sumOf { (a, b, c) ->
        abs((a.x + c.x) / 2 - b.x).toDouble() * size.width + abs((a.y + c.y) / 2 - b.y).toDouble() * size.height
    }.toFloat() / points.size

    @Test fun shakyCurveBecomesSmoothAndKeepsItsEnds() {
        val drawn = shakyArm()
        val smooth = assertNotNull(smoothCurve(drawn, size)).let { smoothCurve(drawn, size)!! }
        assertEquals(drawn.first().x, smooth.first().x, 1e-3f); assertEquals(drawn.first().y, smooth.first().y, 1e-3f)
        assertEquals(drawn.last().x, smooth.last().x, 1e-3f); assertEquals(drawn.last().y, smooth.last().y, 1e-3f)
        assertTrue("wobble ${wobble(smooth)} vs ${wobble(drawn)}", wobble(smooth) < wobble(drawn) / 3)
    }

    @Test fun shortStrokesAndHandwritingAreLeftAlone() {
        assertNull(smoothCurve(List(20) { InkPoint(0.5f + it * 0.001f, 0.5f) }, size))
        // Cursive "mmmm": many sharp turns.
        val writing = List(200) { i -> InkPoint(0.2f + i * 0.002f, 0.5f - 0.03f * abs(sin(i * 0.25f))) }
        assertNull(smoothCurve(writing, size))
    }

    @Test fun exportChoicesNameTheRightFileType() {
        assertEquals("application/pdf", ExportOptions(listOf(0, 1), ExportFormat.PDF).mimeType)
        assertEquals("png", ExportOptions(listOf(2), ExportFormat.IMAGE, quality = true).extension)
        assertEquals("image/jpeg", ExportOptions(listOf(2), ExportFormat.IMAGE, quality = false).mimeType)
        assertEquals("zip", ExportOptions(listOf(0, 1), ExportFormat.IMAGE).extension)
        assertEquals("onlb", ExportOptions(listOf(0), ExportFormat.NOTEBOOK).extension)
    }
}
