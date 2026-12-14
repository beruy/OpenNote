package com.opennote.app

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class SpringShapeTest {
    private val page = PageSize(1000f, 1000f)
    private fun spring(turns: Int = 8, depth: Float = .5f) = ShapeSpec(ShapeKind.SPRING,
        listOf(InkPoint(.2f, .1f), InkPoint(.8f, .9f)), detail = depth, corners = turns)

    @Test fun coilHasConstantWidthOpenEndsAndRequestedTurns() {
        val points = spring().outline(4f, page)
        assertEquals(8 * 96 + 1, points.size)
        assertEquals(.5f, points.first().x, .00001f)
        assertEquals(.5f, points.last().x, .00001f)
        assertNotEquals(points.first(), points.last())
        for (turn in 0 until 8) {
            assertEquals(.8f, points[turn * 96 + 24].x, .00001f)
            assertEquals(.2f, points[turn * 96 + 72].x, .00001f)
        }
        assertFalse(ShapeKind.SPRING.canFill)
        assertFalse(ShapeKind.SPRING.roundable)
        assertTrue(shapeGalleryPages.flatten().contains(ShapeKind.SPRING))
    }

    @Test fun allDepthsAndTurnCountsFitReversedAndThinFrames() {
        for (turns in 3..12) for (depth in listOf(0f, .5f, 1f)) {
            val spec = spring(turns, depth)
            val points = spec.outline(4f, page)
            assertTrue(points.all { it.x.isFinite() && it.y.isFinite() && it.x in .19999f.. .80001f && it.y in .09999f.. .90001f })
            assertEquals(.1f, points.minOf { it.y }, .00001f)
            assertEquals(.9f, points.maxOf { it.y }, .00001f)
            assertEquals(points, spec.copy(controls = spec.controls.reversed()).outline(4f, page))
            val thin = spec.copy(controls = listOf(InkPoint(.5f, .1f), InkPoint(.5f, .9f))).outline(4f, page)
            assertTrue(thin.all { it.x == .5f && it.y.isFinite() })
        }
    }

    @Test fun depthChangesPerspectiveAndTurnsKeepTheirSpacing() {
        assertNotEquals(spring(depth = 0f).outline(4f, page), spring(depth = 1f).outline(4f, page))
        val points = spring().outline(4f, page)
        val pitch = points[96].y - points[0].y
        for (i in 1 until 8) assertEquals(pitch, points[(i + 1) * 96].y - points[i * 96].y, .00001f)
    }

    @Test fun rotatedSpringSurvivesTransformSaveAndUndo() {
        val spec = spring().copy(rotation = .2f)
        val ink = Ink(spec.outline(4f, page), 0xff345678.toInt(), 4f, InkTool.SHAPE, spec)
        val original = NoteDocument(strokes = listOf(ink), pageSize = page)
        val changed = original.transform(setOf(0), .02f, .01f, .8f)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(changed, it) }.toByteArray()
        val restored = NoteCodec.read(bytes.inputStream())
        assertEquals(changed, restored)
        assertEquals(ShapeKind.SPRING, restored.strokes.single().shape!!.kind)
        assertEquals(8, springTurns(restored.strokes.single().shape!!.corners))
        assertEquals(original.strokes, restored.undoLast().strokes)
    }
}
