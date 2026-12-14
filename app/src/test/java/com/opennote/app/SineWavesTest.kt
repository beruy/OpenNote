package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Sine and cosine shapes can show several waves, set by a handle or the shape panel. */
class SineWavesTest {
    private val frame = listOf(InkPoint(0.1f, 0.2f), InkPoint(0.9f, 0.4f))

    @Test fun oldShapesKeepOneWave() {
        assertEquals(1, waveCount(ShapeSpec(ShapeKind.SINE, frame).corners))
        assertEquals(97, ShapeSpec(ShapeKind.SINE, frame).outline(4f).size)
    }

    @Test fun draggingTheWaveHandleChangesTheNumberOfWaves() {
        val sine = ShapeSpec(ShapeKind.SINE, frame)
        val handle = sine.handles(4f).single { it.index == -2 }
        assertEquals(0.9f, handle.point.x, 1e-4f)
        // A quarter of the width from the left edge means four waves.
        val four = sine.moveHandle(-2, InkPoint(0.1f + 0.8f / 4, 0.3f), 4f)
        assertEquals(4, waveCount(four.corners))
        assertEquals(96 * 4 + 1, four.outline(4f).size)
        assertEquals(0.3f, four.handles(4f).single { it.index == -2 }.point.x, 1e-4f)
        assertEquals(8, waveCount(sine.moveHandle(-2, InkPoint(0.101f, 0.3f), 4f).corners))
    }
}
