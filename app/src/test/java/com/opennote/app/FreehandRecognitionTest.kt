package com.opennote.app

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class FreehandRecognitionTest {
    private val page = PageSize()
    private fun point(x: Double, y: Double) = InkPoint((x / page.width).toFloat(), (y / page.height).toFloat())

    private fun ellipse(slowSamples: Int, tilt: Double): List<InkPoint> {
        // The pen moves slowly over one quarter, then quickly over the other three.
        val angles = List(slowSamples) { PI / 2 * it / slowSamples } +
            List(81) { PI / 2 + 3 * PI / 2 * it / 80 }
        return angles.map { a ->
            val x = 210 * cos(a); val y = 85 * sin(a)
            point(500 + x * cos(tilt) - y * sin(tilt), 650 + x * sin(tilt) + y * cos(tilt))
        }
    }

    @Test fun ellipseFitDoesNotDependOnPenSpeed() {
        for (samples in listOf(160, 1200, 12000)) for (tilt in listOf(0.0, PI / 6, -PI / 5)) {
            val spec = recognizeShapeSpec(ellipse(samples, tilt), pageSize = page)
            assertEquals("samples=$samples tilt=$tilt", ShapeKind.ELLIPSE, spec?.kind)
            val controls = spec!!.controls.map { InkPoint(it.x * page.width, it.y * page.height) }
            assertEquals(500f, (controls[0].x + controls[1].x) / 2, 4f)
            assertEquals(650f, (controls[0].y + controls[1].y) / 2, 4f)
            val angleError = kotlin.math.abs(spec.rotation.toDouble() - tilt)
            assertTrue("rotation=$spec", angleError < 0.04)
        }
    }

    @Test fun crossedLoopIsNotReplacedWithAPolygon() {
        val corners = listOf(200.0 to 300.0, 600.0 to 650.0, 200.0 to 650.0, 600.0 to 300.0, 200.0 to 300.0)
        val stroke = corners.zipWithNext { a, b -> List(30) { i ->
            val t = i / 30.0
            point(a.first + (b.first - a.first) * t, a.second + (b.second - a.second) * t)
        } }.flatten() + point(200.0, 300.0)
        assertNull(recognizeShapeSpec(stroke))
        assertNull(recognizeShapeSpec(stroke, lenient = true))
    }

    @Test fun openWaveStaysOpenAndCanBeSmoothed() {
        val wave = List(160) { i -> point(150.0 + i * 4, 650 + 95 * sin(i * PI / 53) + 2 * sin(i * 1.7)) }
        assertNull(recognizeShapeSpec(wave, lenient = true))
        val smoothed = smoothCurve(wave, page)
        assertNotNull(smoothed)
        assertEquals(wave.first().x, smoothed!!.first().x, 0.0001f)
        assertEquals(wave.last().y, smoothed.last().y, 0.0001f)
    }

    @Test fun repeatedWaveRetainsItsPeaksWhenHeld() {
        val wave = List(541) { i ->
            point(100.0 + i * 1.5, 650 + 150 * sin(i * PI / 90) + 1.8 * sin(i * 1.4))
                .copy(pressure = 0.2f + 0.6f * i / 540)
        }
        assertNull(recognizeShapeSpec(wave, lenient = true))
        assertNull(curvedArrow(wave, page))
        val cleaned = requireNotNull(smoothCurve(wave, page))
        for ((source, result) in listOf(wave.first() to cleaned.first(), wave.last() to cleaned.last())) {
            assertEquals(source.x, result.x, 0.0001f)
            assertEquals(source.y, result.y, 0.0001f)
            assertEquals(source.pressure, result.pressure, 0f)
        }
        for (i in 45..495 step 90) {
            val peak = wave[i]
            val nearPeak = cleaned.filter { kotlin.math.abs(it.x - peak.x) * page.width < 12f }
            val extreme = if (i % 180 == 45) nearPeak.maxOf { it.y } else nearPeak.minOf { it.y }
            assertEquals(peak.y, extreme, 6f / page.height)
        }
        assertTrue(cleaned.zipWithNext().all { (a, b) -> a.x <= b.x })
    }

    @Test fun repeatedBacktrackingStaysFreehand() {
        val scratch = List(241) { i ->
            point(500 + 200 * sin(i * PI / 30), 600.0 + 0.12 * i)
        }
        assertNull(smoothCurve(scratch, page))
    }
    @Test fun curveCleanupPreservesLightAndHeavyPressureAlongTheStroke() {
        val wave = List(160) { i ->
            point(150.0 + i * 4, 650 + 95 * sin(i * PI / 53)).copy(pressure = if(i<80) .15f else .9f)
        }
        val clean = requireNotNull(smoothCurve(wave, page))
        assertEquals(.15f, clean.first().pressure, .001f)
        assertEquals(.9f, clean.last().pressure, .001f)
        assertTrue(clean.filter {it.x<.35f}.all {it.pressure<.2f})
        assertTrue(clean.filter {it.x>.6f}.all {it.pressure>.85f})
    }
    @Test fun stationaryHoldSamplesDoNotChangeCleanedCurvePressure() {
        val wave = List(160) { i -> point(150.0 + i * 4, 650 + 95 * sin(i * PI / 53))
            .copy(pressure = .2f + .7f * i / 159) }
        val clean = requireNotNull(smoothCurve(wave, page))
        val held = requireNotNull(smoothCurve(wave + List(1000) {wave.last()}, page))
        assertEquals(clean.size, held.size)
        clean.zip(held).forEach {(a,b)->assertEquals(a.pressure,b.pressure,.002f)}
    }
    @Test fun curvePressureUsesPhysicalDistanceOnLandscapePaper() {
        val landscape = PageSize(1400f, 1000f)
        val wave = List(160) { i -> point(150.0 + i * 4, 650 + 95 * sin(i * PI / 53))
            .copy(pressure = .2f + .7f * i / 159) }
        val portraitClean = requireNotNull(smoothCurve(wave, page))
        val landscapeClean = requireNotNull(smoothCurve(wave.map {
            it.copy(x=it.x*page.width/landscape.width,y=it.y*page.height/landscape.height)
        }, landscape))
        assertEquals(portraitClean.size,landscapeClean.size)
        portraitClean.zip(landscapeClean).forEach {(a,b)->
            assertEquals(a.pressure,b.pressure,.002f)
            assertEquals(a.x*page.width,b.x*landscape.width,.01f)
            assertEquals(a.y*page.height,b.y*landscape.height,.01f)
        }
    }
}
