package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.math.hypot

class SpiralShapeTest {
    private val page = PageSize(1000f, 1000f)
    private fun spiral(turns: Int = 3) = ShapeSpec(ShapeKind.SPIRAL,
        listOf(InkPoint(.2f, .2f), InkPoint(.8f, .8f)), corners = cornersForSpiralTurns(turns))

    @Test fun spiralIsOpenStartsAtCentreAndExpandsWithConstantTurnSpacing() {
        val points = spiral().outline(4f, page)
        assertEquals(InkPoint(.5f, .5f), points.first())
        assertEquals(.8f, points.last().x, .00001f)
        assertEquals(.5f, points.last().y, .00001f)
        assertNotEquals(points.first(), points.last())
        assertFalse(ShapeKind.SPIRAL.canFill)
        assertFalse(ShapeKind.SPIRAL.roundable)
        val radii = points.map { hypot(it.x - .5f, it.y - .5f) }
        radii.zipWithNext().forEach { (a, b) -> assertTrue(b >= a - .00001f) }
        assertEquals(.1f, radii[96], .00001f)
        assertEquals(.2f, radii[192], .00001f)
    }

    @Test fun allTurnCountsStayFiniteAndInsideReversedAndThinFrames() {
        for (turns in 1..10) {
            val spec = spiral(turns)
            assertEquals(turns, spiralTurns(spec.corners))
            assertEquals(96 * turns + 1, spec.outline(4f, page).size)
            assertEquals(spec.outline(4f, page), spec.copy(controls = spec.controls.reversed()).outline(4f, page))
            val thin = spec.copy(controls = listOf(InkPoint(.5f, .2f), InkPoint(.5f, .8f))).outline(4f, page)
            assertTrue(thin.all { it.x == .5f && it.y.isFinite() && it.y in .2f.. .8f })
        }
        assertEquals(3, spiralTurns(5))
        assertEquals(1, spiralTurns(Int.MIN_VALUE))
        assertEquals(10, spiralTurns(Int.MAX_VALUE))
    }

    @Test fun rotatedResizedAndSavedSpiralKeepsEditableTurnsAndUndo() {
        val spec = spiral(7).copy(rotation = .3f)
        val ink = Ink(spec.outline(4f, page), 0xff345678.toInt(), 4f, InkTool.SHAPE, spec)
        val original = NoteDocument(strokes = listOf(ink), pageSize = page)
        val changed = original.transform(setOf(0), .02f, .01f, .8f)
        val output = ByteArrayOutputStream().also { NoteCodec.write(changed, it) }
        val restored = NoteCodec.read(output.toByteArray().inputStream())
        assertEquals(changed, restored)
        assertEquals(7, spiralTurns(restored.strokes.single().shape!!.corners))
        val shape = restored.strokes.single()
        shape.points.zip(shape.shape!!.outline(shape.width, page)).forEach { (a, b) ->
            assertEquals(a.x, b.x, .00001f); assertEquals(a.y, b.y, .00001f)
        }
        assertEquals(original.strokes, restored.undoLast().strokes)
    }
}
