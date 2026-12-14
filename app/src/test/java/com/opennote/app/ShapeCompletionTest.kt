package com.opennote.app

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Hold-to-shape completes hand-drawn, imperfect strokes. */
class ShapeCompletionTest {
    private val page = PageSize()

    /** A wobbly pen path through [vertices] (page units), optionally stopping short of closing. */
    private fun drawn(vertices: List<Pair<Float, Float>>, closed: Boolean, seed: Int, noise: Float = 5f, shortBy: Float = 0f): List<InkPoint> {
        val random = Random(seed)
        val path = if (closed) vertices + vertices.first() else vertices
        val out = mutableListOf<InkPoint>()
        var wobble = 0f
        path.zipWithNext().forEach { (a, b) ->
            val length = hypot(b.first - a.first, b.second - a.second)
            val n = max(4, (length / 3).toInt())
            for (i in 0 until n) {
                val t = i.toFloat() / n
                wobble = wobble * 0.85f + (random.nextFloat() - 0.5f) * noise
                val nx = -(b.second - a.second) / length
                val ny = (b.first - a.first) / length
                out += InkPoint(a.first + (b.first - a.first) * t + nx * wobble, a.second + (b.second - a.second) * t + ny * wobble)
            }
        }
        out += InkPoint(path.last().first, path.last().second)
        return out.dropLast((out.size * shortBy).toInt()).map { InkPoint(it.x / page.width, it.y / page.height) }
    }

    private fun recognize(points: List<InkPoint>) = recognizeShapeSpec(points, pageSize = page, lenient = true)

    @Test fun unevenStarGestureBecomesStar() {
        // Arms of different lengths and a little hook at the start, as drawn quickly by hand.
        val radii = listOf(150f, 95f, 140f, 120f, 105f)
        val tips = List(5) { i ->
            val a = -PI / 2 + 2 * PI * ((i * 2) % 5) / 5 + (if (i % 2 == 0) 0.12 else -0.1)
            (400f + radii[i] * cos(a).toFloat()) to (500f + radii[i] * sin(a).toFloat())
        }
        val hook = listOf(InkPoint(0.385f, 0.24f), InkPoint(0.39f, 0.243f), InkPoint(0.395f, 0.245f))
        assertEquals(ShapeKind.STAR, recognize(hook + drawn(tips, true, 3))?.kind)
    }

    @Test fun triangleWithShortLastEdgeIsCompleted() {
        val spec = recognize(drawn(listOf(400f to 300f, 560f to 560f, 240f to 560f), true, 5, shortBy = 0.1f))
        assertEquals(ShapeKind.POLYGON, spec?.kind)
        assertEquals(3, spec?.controls?.size)
    }

    @Test fun diamondPentagonHexagonAndHeart() {
        assertEquals(ShapeKind.DIAMOND, recognize(drawn(listOf(400f to 250f, 560f to 420f, 400f to 590f, 240f to 420f), true, 7))?.kind)
        val pentagon = List(5) { i -> val a = -PI / 2 + 2 * PI * i / 5; (400f + 150f * cos(a).toFloat()) to (500f + 150f * sin(a).toFloat()) }
        assertEquals(5, recognize(drawn(pentagon, true, 8))?.controls?.size)
        val hexagon = List(6) { i -> val a = 2 * PI * i / 6; (400f + 150f * cos(a).toFloat()) to (500f + 150f * sin(a).toFloat()) }
        assertEquals(6, recognize(drawn(hexagon, true, 9))?.controls?.size)
        val heart = List(60) { i ->
            val t = 2 * PI * i / 60
            (400f + 150f * sin(t).pow(3).toFloat()) to
                (500f - 150f * (13 * cos(t) - 5 * cos(2 * t) - 2 * cos(3 * t) - cos(4 * t)).toFloat() / 16)
        }
        assertEquals(ShapeKind.HEART, recognize(drawn(heart, true, 10, noise = 3f))?.kind)
    }

    @Test fun shaftWithHeadBecomesArrow() {
        val spec = recognize(drawn(listOf(200f to 500f, 600f to 500f, 550f to 460f, 600f to 500f, 550f to 540f), false, 11, noise = 3f))
        assertEquals(ShapeKind.ARROW, spec?.kind)
    }

    @Test fun openZigzagStaysHandwriting() {
        val zigzag = List(12) { i -> (200f + i * 30f) to (500f + if (i % 2 == 0) -40f else 40f) }
        assertNull(recognize(drawn(zigzag, false, 12, noise = 3f)))
    }
}
