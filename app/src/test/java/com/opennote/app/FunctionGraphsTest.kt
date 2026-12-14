package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class FunctionGraphsTest {
    private val frame = listOf(InkPoint(.1f,.1f), InkPoint(.9f,.9f))
    @Test fun reciprocalHasTwoFiniteBranchesAndNoPhantomEraserHit() {
        val spec = ShapeSpec(ShapeKind.RECIPROCAL, frame)
        val ink = Ink(spec.outline(2f), 0, 2f, InkTool.SHAPE, shape = spec)
        assertEquals(194, ink.points.size)
        assertTrue(ink.startsContour(97))
        assertTrue(ink.points.all { it.x.isFinite() && it.y.isFinite() })
        val center = InkPoint(PAGE_WIDTH / 2, PAGE_HEIGHT / 2)
        assertFalse(ink.hitByEraser(center, center, PAGE_WIDTH, PAGE_HEIGHT, 1f))
        val onCurve = ink.points[40].let { InkPoint(it.x * PAGE_WIDTH,it.y * PAGE_HEIGHT) }
        assertTrue(ink.hitByEraser(onCurve,onCurve,PAGE_WIDTH,PAGE_HEIGHT,1f))
        assertEquals(listOf(ink), ink.eraseSegment(center,center,1f))
        for (point in ink.points) {
            val x = ((point.x-.1f)/.8f)*8f-4f
            val y = 4f-((point.y-.1f)/.8f)*8f
            assertEquals(1f,x*y,.0001f)
        }
    }
    @Test fun logarithmIsIncreasingAndHasCorrectFunctionValues() {
        val points = ShapeSpec(ShapeKind.LOGARITHM,frame).outline(2f)
        assertTrue(points.zipWithNext().all { (a,b) -> b.x > a.x && b.y < a.y })
        points.forEach {
            val x = ((it.x-.1f)/.8f)*kotlin.math.exp(2f)
            val y = 2f-((it.y-.1f)/.8f)*4f
            assertEquals(kotlin.math.ln(x),y,.0001f)
        }
    }
    @Test fun graphsKeepEditableDefinitionsAfterSavingAndHandleResize() {
        for (kind in listOf(ShapeKind.RECIPROCAL,ShapeKind.LOGARITHM)) {
            assertFalse(kind.canFill)
            assertTrue(shapeGroups.single { it.first == "Math" }.second.contains(kind))
            val spec=ShapeSpec(kind,frame,rotation=.3f).moveHandle(EDGE_HANDLE+1,InkPoint(.8f,.5f),2f)
            val ink=Ink(spec.outline(2f),0,2f,InkTool.SHAPE,shape=spec)
            val note=NoteDocument().add(ink)
            val bytes=ByteArrayOutputStream().also { NoteCodec.write(note,it) }.toByteArray()
            assertEquals(note,NoteCodec.read(ByteArrayInputStream(bytes)))
            assertEquals(kind,spec.kind)
        }
    }
}
