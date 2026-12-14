package com.opennote.app

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TravellingScribbleTest {
    private val page = PageSize()

    /** Tight zigzags across a band [width] page units wide, moving on [length] units along [degrees]. */
    private fun travelling(length: Float, width: Float, swings: Int, degrees: Double = -25.0): List<InkPoint> {
        val a = degrees * PI / 180
        val ux = cos(a).toFloat(); val uy = sin(a).toFloat()
        return (0..swings * 6).map { i ->
            val t = i / (swings * 6f)
            val side = if ((i / 6) % 2 == 0) (i % 6) / 6f else 1f - (i % 6) / 6f
            val along = t * length; val across = (side - 0.5f) * width
            InkPoint((300f + along * ux - across * uy) / page.width, (500f + along * uy + across * ux) / page.height)
        }
    }

    @Test fun aScribbleAlongAWordIsRecognized() {
        // About as in the photo: a band 300 units long and 80 wide, crossed some forty times, tilted.
        assertTrue(isScribble(travelling(300f, 80f, 40), page))
        assertTrue(isScribble(travelling(200f, 50f, 30, degrees = 0.0), page))
    }

    @Test fun joinedUpWritingIsNotAScribble() {
        // "mmmmm": humps as tall as the writing, moving on steadily.
        val humps = (0..200).map { i ->
            val t = i / 200f
            InkPoint((300f + t * 250f) / page.width, (500f - 40f * kotlin.math.abs(sin(t * 10 * PI)).toFloat()) / page.height)
        }
        assertFalse(isScribble(humps, page))
        // A few wide zigzags far apart are a drawing, not a scribble.
        assertFalse(isScribble(travelling(600f, 60f, 6), page))
    }
}
