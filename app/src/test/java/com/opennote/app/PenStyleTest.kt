package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class PenStyleTest {
    @Test fun pressureSensitivityScalesTowardsFullPressure() {
        assertEquals(0.2f, adjustPressure(0.2f, 1f), 1e-6f)
        assertEquals(1f, adjustPressure(0.2f, 0f), 1e-6f)
        assertEquals(0.6f, adjustPressure(0.2f, 0.5f), 1e-6f)
        assertEquals(1f, adjustPressure(1f, 0.3f), 1e-6f)
        // Out-of-range input from the sensor or old preferences is clamped.
        assertEquals(0f, adjustPressure(-1f, 2f), 1e-6f)
    }


    @Test fun stabilizationSmoothsJitterButKeepsEnds() {
        val jagged = List(21) { i -> InkPoint(0.1f + i * 0.02f, 0.5f + if (i % 2 == 0) 0.01f else -0.01f, 0.5f) }
        assertSame(jagged, stabilizeStroke(jagged, 0))
        val smooth = stabilizeStroke(jagged, 3)
        assertEquals(jagged.size, smooth.size)
        assertEquals(jagged.first(), smooth.first())
        assertEquals(jagged.last(), smooth.last())
        fun wobble(points: List<InkPoint>) = points.drop(3).dropLast(3).maxOf { kotlin.math.abs(it.y - 0.5f) }
        assertTrue(wobble(smooth) < wobble(jagged) / 3)
        assertTrue(smooth.all { it.pressure == 0.5f })
        // A straight line stays straight and keeps its spacing.
        val line = List(10) { i -> InkPoint(0.1f + i * 0.05f, 0.3f) }
        stabilizeStroke(line, MAX_STABILIZATION).zip(line).forEach { (a, b) ->
            assertEquals(b.x, a.x, 1e-5f); assertEquals(b.y, a.y, 1e-5f)
        }
    }

    @Test fun penStyleRoundTripsThroughTheNoteFormat() {
        val ink = Ink(listOf(InkPoint(0.1f, 0.2f, 0.4f), InkPoint(0.3f, 0.4f, 0.9f)), 0xFF18243B.toInt(), 6f)
        val note = NoteDocument().add(ink.copy(penStyle = PenStyle.CALLIGRAPHY)).add(ink.copy(penStyle = PenStyle.BALL)).add(ink)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(note, it) }.toByteArray()
        val restored = NoteCodec.read(ByteArrayInputStream(bytes))
        assertEquals(note, restored)
        assertEquals(listOf(PenStyle.CALLIGRAPHY, PenStyle.BALL, PenStyle.NATURAL), restored.strokes.map { it.penStyle })
    }
}
