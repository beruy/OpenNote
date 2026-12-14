package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class SelectionFormatAlignmentTest {
    private val page = PageSize(1000f, 1000f)
    private fun pen(vararg points: InkPoint) = Ink(points.toList(), 0, 2f)
    private fun image(left: Float, top: Float, right: Float, bottom: Float) =
        Ink(objectPoints(left, top, right, bottom), 0, 1f, InkTool.IMAGE)
    private fun rectangle(left: Float, top: Float, right: Float, bottom: Float): Ink {
        val spec = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(left, top), InkPoint(right, bottom)))
        return Ink(spec.outline(2f, page), 0, 2f, InkTool.SHAPE, spec)
    }
    private fun grid(step: Float) = PaperSnapGeometry(PageTemplate.GRID, page, InkPoint(0f, 0f), step, step,
        (page.width / step).toInt() + 1, (page.height / step).toInt() + 1)

    @Test fun straightHandwrittenLinesAreRecognised() {
        val ground = pen(InkPoint(.1f, .52f), InkPoint(.35f, .521f), InkPoint(.6f, .52f)).straightLineTarget(page)!!
        assertTrue(ground.horizontal); assertFalse(ground.vertical)
        assertEquals(.52f, ground.coordinate, 1e-3f)
        val axis = pen(InkPoint(.2f, .1f), InkPoint(.2f, .6f)).straightLineTarget(page)!!
        assertTrue(axis.vertical)
        val slanted = pen(InkPoint(.1f, .1f), InkPoint(.3f, .3f), InkPoint(.5f, .5f)).straightLineTarget(page)!!
        assertFalse(slanted.horizontal || slanted.vertical)
        assertEquals(2, slanted.ends.size)
        // Too short (about 5 mm) and curved strokes stay handwriting.
        assertNull(pen(InkPoint(.1f, .1f), InkPoint(.125f, .1f)).straightLineTarget(page))
        assertNull(pen(InkPoint(.1f, .5f), InkPoint(.3f, .4f), InkPoint(.5f, .5f)).straightLineTarget(page))
        // Shapes and highlighter strokes are not handwriting lines.
        assertNull(rectangle(.1f, .1f, .5f, .2f).straightLineTarget(page))
    }

    @Test fun aCloserGroundLineBeatsThePaperGrid() {
        val ground = pen(InkPoint(.1f, .52f), InkPoint(.35f, .52f), InkPoint(.6f, .52f))
        val moving = image(.3f, .3f, .4f, .4f)
        // Bottom edge at .515: grid line .5 is .015 away, the ground line .52 only .005.
        val withLine = snapObjectMove(listOf(moving, ground), setOf(0), 0f, .115f, .02f, .02f, page, grid(50f))
        assertEquals(.12f, withLine.dy, 1e-5f)
        val gridOnly = snapObjectMove(listOf(moving), setOf(0), 0f, .115f, .02f, .02f, page, grid(50f))
        assertNotEquals(.12f, gridOnly.dy, 1e-4f)
    }

    @Test fun mixedSelectionsAlignTheirShapesNotTheHandwriting() {
        val shape = rectangle(.3f, .3f, .4f, .4f)
        val hatch = pen(InkPoint(.3f, .45f), InkPoint(.35f, .5f), InkPoint(.4f, .45f))
        val target = image(.6f, .43f, .7f, .6f)
        // The rectangle's bottom (.428 after the move) meets the image's top (.43).
        val snap = snapObjectMove(listOf(shape, hatch, target), setOf(0, 1), 0f, .028f, .005f, .005f, page)
        assertEquals(.03f, snap.dy, 1e-5f)
        // A selection of handwriting only keeps using its own box, so it does not land on the image's top.
        val alone = snapObjectMove(listOf(hatch, target), setOf(0), 0f, .028f, .005f, .005f, page)
        assertNotEquals(.03f, alone.dy, 1e-4f)
    }
}
