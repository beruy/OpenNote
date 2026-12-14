package com.opennote.app

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class DrawingPerformanceTest {
    @Test fun longStrokeRecognitionAndSmoothingPreserveGeometry() {
        val circle = List(20_000) { i ->
            val angle = 2 * PI * .98 * i / 19_999
            InkPoint((500f + 150f * cos(angle).toFloat()) / PAGE_WIDTH,
                (700f + 150f * sin(angle).toFloat()) / PAGE_HEIGHT, i / 20_000f)
        }
        val zigzag = List(20_000) { i ->
            InkPoint((100f + i % 2 * 400f) / PAGE_WIDTH, (100f + i * .06f) / PAGE_HEIGHT)
        }
        val recognitionTimes = mutableListOf<Long>()
        val smoothingTimes = mutableListOf<Long>()
        repeat(25) { iteration ->
            var start = System.nanoTime()
            assertNull(recognizeShapeSpec(zigzag))
            assertEquals(ShapeKind.ELLIPSE, recognizeShapeSpec(circle)!!.kind)
            val recognition = System.nanoTime() - start
            start = System.nanoTime()
            val smooth = stabilizeStroke(circle, MAX_STABILIZATION)
            val smoothing = System.nanoTime() - start
            assertEquals(circle.first(), smooth.first())
            assertEquals(circle.last(), smooth.last())
            assertEquals(circle[100].pressure, smooth[100].pressure, 0f)
            if (iteration >= 5) {
                recognitionTimes += recognition
                smoothingTimes += smoothing
            }
        }
        println("20,000-point recognition pair meanMs=${recognitionTimes.average() / 1e6}")
        println("20,000-point stabilization meanMs=${smoothingTimes.average() / 1e6}")
    }

    @Test fun smoothingMatchesCenteredWindowsAtEveryLevelAndStrokeLength() {
        for (size in listOf(0, 1, 2, 3, 12, 21, 2000)) {
            val points = List(size) { i -> InkPoint((i % 13) / 12f, (i % 7) / 6f, (i % 10) / 10f) }
            for (level in 0..MAX_STABILIZATION) {
                val actual = stabilizeStroke(points, level)
                points.indices.forEach { i ->
                    val radius = minOf(level, i, points.lastIndex - i)
                    val window = points.subList(i - radius, i + radius + 1)
                    assertEquals(window.map { it.x }.average().toFloat(), actual[i].x, 1e-6f)
                    assertEquals(window.map { it.y }.average().toFloat(), actual[i].y, 1e-6f)
                    assertEquals(points[i].pressure, actual[i].pressure, 0f)
                }
            }
        }
    }
}
