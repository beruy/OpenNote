package com.opennote.app

import java.util.Locale
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class ArcRecognitionTest {
    private val page = PageSize()
    private val noSnap = SnapOptions(angle = false, aspectRatio = false)
    private fun arc(sweep: Double, start: Double = 0.0, radius: Double = 180.0,
        noise: Double = .001, size: PageSize = page, count: Int = 181): List<InkPoint> = List(count) { i ->
        val t = i.toDouble() / (count - 1)
        val a = Math.toRadians(start + sweep * t)
        val r = radius * (1 + noise * sin(i * 2.37) * sin(PI * t))
        size.control(InkPoint((500 + r * cos(a)).toFloat(), (650 + r * sin(a)).toFloat()))
    }
    private fun recognize(points: List<InkPoint>, held: Boolean = true, size: PageSize = page,
        snap: SnapOptions = noSnap) = recognizeShapeSpec(points,
            if (held) MIN_RECOGNIZED_SIZE else AUTO_SHAPE_MIN_SIZE, snap, size, lenient = held)
    private fun angleError(a: Double, b: Double) = abs((a - b + 540) % 360 - 180)

    @Test fun noisyArcsInBothDirectionsAndAllQuadrantsRetainTheirPhysicalCircle() {
        for (size in listOf(page, PageSize(1400f, 1000f))) {
            for (sweep in listOf(30.0, 90.0, 180.0, 270.0)) for (sign in listOf(-1, 1)) {
                for (start in listOf(17.0, 107.0, 197.0, 287.0)) {
                    val spec = requireNotNull(recognize(arc(sweep * sign, start, size = size), size = size))
                    assertEquals("sweep=$sweep sign=$sign start=$start", ShapeKind.OPEN_ARC, spec.kind)
                    val (a, b) = spec.controls.map { InkPoint(it.x * size.width, it.y * size.height) }
                    assertEquals(500f, (a.x + b.x) / 2, 5.4f)
                    assertEquals(650f, (a.y + b.y) / 2, 5.4f)
                    assertEquals(180f, (b.x - a.x) / 2, 5.4f)
                    assertEquals(b.x - a.x, b.y - a.y, .001f)
                    assertEquals(sweep, spec.detail * 360.0, 3.0)
                    val expectedStart = start + if (sign < 0) -sweep else 0.0
                    assertTrue(angleError(Math.toDegrees(spec.rotation.toDouble()), expectedStart) <= 3.0)
                    val outline = spec.outline(3f, size)
                    val source = arc(sweep * sign, start, size = size)
                    val endpoints = if (sign > 0) source.first() to source.last() else source.last() to source.first()
                    assertTrue(distanceOnPage(outline.first(), endpoints.first, size) < 6f)
                    assertTrue(distanceOnPage(outline.last(), endpoints.second, size) < 6f)
                }
            }
        }
    }

    @Test fun largeAccurateAutomaticArcsHaveStricterSizeSweepAndErrorRequirements() {
        for (sweep in listOf(45.0, 90.0, 180.0, 270.0, 300.0, 330.0)) {
            assertEquals(ShapeKind.OPEN_ARC, recognize(arc(sweep, noise = 0.0), held = false)?.kind)
        }
        val rough = arc(180.0, noise = .065)
        assertEquals(ShapeKind.OPEN_ARC, recognize(rough)?.kind)
        assertNotEquals(ShapeKind.OPEN_ARC, recognize(rough, held = false)?.kind)
        assertNotEquals(ShapeKind.OPEN_ARC, recognize(arc(40.0), held = false)?.kind)
        // Ordinary-size c, reversed c and parentheses remain pen ink on automatic completion.
        for (sweep in listOf(-270.0, -90.0, 90.0, 180.0, 270.0)) {
            val ink = Ink(arc(sweep, 135.0, radius = 12.0, noise = .03), 0, 3f)
            assertNull(completePenShape(ink, page, noSnap, held = false))
        }
    }

    @Test fun fullLoopsLinesArrowsAndSCurvesKeepTheirRecognitionPriority() {
        for (held in listOf(false, true)) {
            for (sweep in listOf(350.0, 360.0, 468.0)) {
                assertEquals(ShapeKind.ELLIPSE, recognize(arc(sweep), held)?.kind)
            }
            assertEquals(ShapeKind.LINE, recognize(arc(20.0, radius = 600.0, noise = 0.0), held)?.kind)
            val wave = List(161) { i -> page.control(InkPoint(150f + 4f * i, 650f + 150f * sin(i * 2 * PI / 160).toFloat())) }
            assertEquals(ShapeKind.FREE_CURVE, completePenShape(Ink(wave, 0, 3f), page, noSnap, held)?.shape?.kind)
            val arrow = listOf(InkPoint(150f, 500f), InkPoint(650f, 500f), InkPoint(600f, 450f))
                .zipWithNext { a, b -> List(31) { i -> page.control(InkPoint(a.x + (b.x-a.x)*i/30, a.y + (b.y-a.y)*i/30)) } }.flatten()
            assertEquals(ShapeKind.ARROW, recognize(arrow, held)?.kind)
        }
        val retraced = arc(90.0) + arc(90.0).reversed().drop(1)
        assertNotEquals(ShapeKind.OPEN_ARC, recognize(retraced)?.kind)
    }

    @Test fun snappingUsesFourDegreeToleranceAndCanBeDisabled() {
        for ((start, sweep, expectedStart, expectedSweep) in listOf(
            listOf(2.0, 92.0, 0.0, 90.0), listOf(5.0, 95.0, 5.0, 95.0),
            listOf(358.0, -92.0, 270.0, 90.0))) {
            val points = arc(sweep, start, noise = 0.0)
            val spec = requireNotNull(recognize(points, snap = SnapOptions()))
            assertTrue("start=$start sweep=$sweep recognized=$spec", angleError(expectedStart, Math.toDegrees(spec.rotation.toDouble())) < .2)
            assertEquals(expectedSweep, spec.detail * 360.0, .2)
            val free = requireNotNull(recognize(points))
            assertEquals(abs(sweep), free.detail * 360.0, .2)
            assertTrue(angleError(start + if (sweep < 0) sweep else 0.0, Math.toDegrees(free.rotation.toDouble())) < .2)
        }
    }

    @Test fun heldArcKeepsStyleAndSupportsSweepFrameAndRotationEditing() {
        val ink = Ink(arc(90.0), 0x663864DE, 7f, penStyle = PenStyle.NATURAL, lineStyle = ShapeLineStyle.DASHED)
        val result = requireNotNull(completePenShape(ink, page, noSnap, held = true))
        assertEquals(InkTool.SHAPE, result.tool)
        assertEquals(ink.color, result.color); assertEquals(ink.width, result.width, 0f)
        assertEquals(ink.penStyle, result.penStyle); assertEquals(ink.lineStyle, result.lineStyle)
        val spec = result.shape!!
        assertEquals(ShapeKind.OPEN_ARC, spec.kind)
        val handles = spec.handles(ink.width, page)
        assertTrue(handles.any { it.index == ARC_ANGLE_HANDLE })
        val target = page.control(InkPoint(320f, 650f))
        assertEquals(.5f, spec.moveHandle(ARC_ANGLE_HANDLE, target, ink.width, page).detail, .001f)
        val corner = handles.first { it.index == 0 }
        assertNotEquals(spec.controls, spec.moveHandle(0, corner.point.copy(x = corner.point.x - .03f), ink.width, page).controls)
        val rotated = spec.copy(rotation = (PI / 2).toFloat())
        assertEquals(90f, rotated.detail * 360, .1f)
        assertEquals(500f, rotated.outline(ink.width, page).first().x * page.width, 1f)
    }

    @Test fun stationaryEventsAndDenseSamplingDoNotEraseAnArc() {
        val points = arc(90.0, count = 20000)
        val normal = requireNotNull(recognize(points))
        assertEquals(ShapeKind.OPEN_ARC, normal.kind)
        assertEquals(normal, recognize(points + List(2000) { points.last() }))
        assertEquals(90f, normal.detail * 360, 1f)
    }

    @Test fun arcPreviewMeasurementUsesFittedRadiusAndSweepInPhysicalUnits() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            val spec = requireNotNull(recognize(arc(90.0, radius = UNITS_PER_MM * 20.0, noise = 0.0)))
            assertEquals("90° · r 2.0 cm", arcMeasurementLabel(spec, page))
            assertEquals("90°", arcMeasurementLabel(spec.copy(controls = listOf(InkPoint(.1f, .1f), InkPoint(.8f, .3f))), page))
        } finally { Locale.setDefault(previous) }
    }
}
