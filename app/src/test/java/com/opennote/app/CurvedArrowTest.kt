package com.opennote.app

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CurvedArrowTest {
    private val size = PageSize(1000f, 1000f)

    /** A gently curved shaft from lower right up to the upper left, then a hand-drawn "V" head. */
    private fun drawnArrow(): List<InkPoint> {
        val shaft = List(80) { i ->
            val t = i / 79f
            InkPoint(0.7f - 0.4f * t + 0.05f * sin(t * Math.PI).toFloat(), 0.7f - 0.4f * t)
        }
        val tip = shaft.last()
        val dx = tip.x - shaft[70].x; val dy = tip.y - shaft[70].y
        val n = hypot(dx, dy); val ux = dx / n; val uy = dy / n
        fun wing(sign: Int, k: Float) = InkPoint(tip.x + 0.06f * k * (-ux * cos(0.5f) + sign * uy * sin(0.5f)),
            tip.y + 0.06f * k * (-uy * cos(0.5f) - sign * ux * sin(0.5f)))
        val out1 = List(10) { wing(1, (it + 1) / 10f) }
        val back = List(10) { wing(1, 1f - (it + 1) / 10f) }
        val out2 = List(10) { wing(-1, (it + 1) / 10f) }
        return shaft + out1 + back + out2
    }

    @Test fun curvedArrowGetsACleanHead() {
        val drawn = drawnArrow()
        val arrow = assertNotNull(curvedArrow(drawn, size)).let { curvedArrow(drawn, size)!! }
        assertEquals(drawn.first().x, arrow.first().x, 2e-3f); assertEquals(drawn.first().y, arrow.first().y, 2e-3f)
        // Ends with wing, tip, wing; both wings the same length.
        val (w1, tip, w2) = arrow.takeLast(3)
        assertEquals(hypot(w1.x - tip.x, w1.y - tip.y), hypot(w2.x - tip.x, w2.y - tip.y), 1e-3f)
        assertTrue(hypot(tip.x - 0.3f, tip.y - 0.3f) < 0.02f)
    }

    @Test fun curvesWithoutAHeadAreNotArrows() {
        val arc = List(100) { i -> val a = Math.PI * i / 99; InkPoint(0.5f + 0.2f * cos(a).toFloat(), 0.5f - 0.2f * sin(a).toFloat()) }
        assertNull(curvedArrow(arc, size))
    }

    @Test fun completedCurvedArrowKeepsAnEditableShaftAndIndependentArrowHead() {
        val drawn = Ink(drawnArrow(), 0x663864DE, 4f)
        val ink = requireNotNull(completePenShape(drawn, size, SnapOptions(), true))
        assertEquals(ShapeKind.FREE_CURVE, ink.shape!!.kind)
        assertEquals(LineHead.ARROW, ink.shape.effectiveEndHead)
        assertEquals(LineHead.NONE, ink.shape.effectiveStartHead)
        assertEquals(2, ink.points.indices.count(ink::startsContour))
        assertEquals(drawn.color, ink.color)
        assertTrue(ink.shape.controls.size in 3..48)
    }
    @Test fun cleanedArrowRetainsPressureVariationAndIgnoresStationaryEvents() {
        val drawn = drawnArrow().mapIndexed {i,p->p.copy(pressure=.15f+.8f*i/109)}
        val clean = requireNotNull(curvedArrow(drawn,size))
        val held = requireNotNull(curvedArrow(drawn+List(500){drawn.last()},size))
        assertEquals(drawn.first().pressure,clean.first().pressure,.001f)
        assertEquals(drawn.last().pressure,clean.last().pressure,.001f)
        assertTrue(clean.maxOf {it.pressure}-clean.minOf {it.pressure}>.7f)
        assertEquals(clean.size,held.size)
        clean.zip(held).forEach {(a,b)->assertEquals(a.pressure,b.pressure,.002f)}
    }
}
