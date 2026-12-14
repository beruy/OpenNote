package com.opennote.app

import org.junit.Assert.assertTrue
import org.junit.Test

/** Pen styles differ visibly: fountain and brush strokes vary in width, the brush most. */
class PenProfileTest {
    private val stroke = List(60) { i -> InkPoint(i * 4f, 100f, 0.2f + 0.8f * kotlin.math.sin(Math.PI * i / 59).toFloat()) }

    @Test fun widthsStayWithinTheInkWidthSoTheEraserReachesThem() {
        for (style in listOf(PenStyle.NATURAL, PenStyle.BRUSH)) {
            assertTrue(penWidthProfile(style, stroke, 10f).all { it in 0f..10f })
        }
    }

    @Test fun brushTapersFarMoreThanTheFountainPen() {
        val fountain = penWidthProfile(PenStyle.NATURAL, stroke, 10f)
        val brush = penWidthProfile(PenStyle.BRUSH, stroke, 10f)
        val fountainRange = fountain.max() / fountain.min()
        val brushRange = brush.max() / brush.min()
        assertTrue("fountain range $fountainRange", fountainRange > 2f)
        assertTrue("brush range $brushRange", brushRange > fountainRange * 2)
    }
}
