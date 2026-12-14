package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class FreehandCompletionTest {
    private val page = PageSize()
    private fun wave(size: PageSize = page) = Ink(List(161) { i ->
        val t = i / 160f
        InkPoint((150f + 650f*t)/size.width, (650f + 150f*sin(t*2*PI).toFloat())/size.height, .15f + .75f*t)
    }, 0x663864DE, 7f, penStyle = PenStyle.NATURAL, lineStyle = ShapeLineStyle.DASHED)
    private fun completed(held: Boolean = true, size: PageSize = page) =
        requireNotNull(completePenShape(wave(size), size, SnapOptions(), held))

    @Test fun heldAndAutomaticOpenCurvesBecomeEditableAndKeepTheirInkProperties() {
        for (held in listOf(true, false)) {
            val ink = completed(held)
            assertEquals(InkTool.SHAPE, ink.tool)
            assertEquals(ShapeKind.FREE_CURVE, ink.shape!!.kind)
            assertTrue(ink.shape.controls.size in 3..48)
            assertEquals(ink.shape.controls.size, ink.shape.handles(ink.width, page).size)
            assertEquals(wave().color, ink.color); assertEquals(wave().width, ink.width, 0f)
            assertEquals(wave().lineStyle, ink.lineStyle); assertEquals(wave().penStyle, ink.penStyle)
            assertEquals(.15f, ink.points.first().pressure, .001f)
            assertEquals(.9f, ink.points.last().pressure, .001f)
            assertTrue(ink.points.filter { it.x < .3f }.all { it.pressure < .4f })
            assertTrue(ink.points.filter { it.x > .65f }.all { it.pressure > .65f })
        }
    }

    @Test fun curveKnotsCanMoveAndStyleChangesPreserveThePressureProfile() {
        val ink = completed()
        val spec = ink.shape!!
        val index = spec.controls.size/2
        val next = spec.moveHandle(index, spec.controls[index].copy(y = spec.controls[index].y + .04f), ink.width, page)
        assertNotEquals(spec.controls[index], next.controls[index])
        val moved = ink.copy(shape = next, points = next.outline(ink.width, page)).withCurvePressureFrom(ink, page)
        val styled = ShapeStyle.from(moved).copy(border = 0xAA1A2B3C.toInt(), width = 12f).apply(moved, page)
        assertEquals(.15f, styled.points.first().pressure, .001f)
        assertEquals(.9f, styled.points.last().pressure, .001f)
        assertEquals(0xAA1A2B3C.toInt(), styled.color)
        assertEquals(next, styled.shape)
    }

    @Test fun smallHandwritingAndAngularZigzagsStayFreehand() {
        val tiny = wave().copy(points = wave().points.map { it.copy(x = .2f + (it.x-.15f)*.05f, y = .2f + (it.y-.46f)*.05f) })
        assertNull(completePenShape(tiny, page, SnapOptions(), false))
        assertNull(completePenShape(tiny, page, SnapOptions(), true))
        val zigzag = Ink(List(181) { i ->
            val segment = i / 15
            val t = (i % 15)/15f
            val y = if (segment % 2 == 0) 450f+80f*t else 530f-80f*t
            InkPoint((150f+i*3f)/page.width, y/page.height)
        }, 0, 3f)
        assertNull(completePenShape(zigzag, page, SnapOptions(), false))
    }

    @Test fun smallArcWithFourSamplesCompletesOnHoldAndLargerArcCompletesOnLift() {
        fun arc(width: Float) = Ink(List(4) { index ->
            val t = index / 3f
            page.control(InkPoint(300f + t * width, 500f + 1.2f * width * t * (1f - t)))
        }, 0x663864DE, 5f)
        val small = arc(60f)
        assertEquals(ShapeKind.FREE_CURVE, completePenShape(small, page, SnapOptions(), held = true)?.shape?.kind)
        assertNull(completePenShape(small, page, SnapOptions(), held = false))
        val medium = arc(96f)
        assertEquals(ShapeKind.FREE_CURVE, completePenShape(medium, page, SnapOptions(), held = false)?.shape?.kind)
    }

    @Test fun geometricRecognitionStillProducesALineAndDoesNotSmoothLockedInk() {
        val line = wave().copy(points = List(40) { InkPoint(.2f + .01f*it, .5f) })
        assertEquals(ShapeKind.LINE, completePenShape(line, page, SnapOptions(), false)!!.shape!!.kind)
        assertNull(completePenShape(wave().copy(locked = true), page, SnapOptions(), true))
        assertNull(completePenShape(wave().copy(tool = InkTool.HIGHLIGHTER), page, SnapOptions(), true))
    }

    @Test fun editableCurveAndPressureSurviveSaveUndoAndRedo() {
        val ink = completed()
        val document = NoteDocument().add(ink)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(document, it) }.toByteArray()
        DataInputStream(ByteArrayInputStream(bytes)).use { input -> input.readInt(); assertEquals(21, input.readInt()) }
        val restored = NoteCodec.read(ByteArrayInputStream(bytes))
        assertEquals(ink, restored.strokes.single())
        assertTrue(restored.undoLast().strokes.isEmpty())
        assertEquals(ink, restored.undoLast().redoLast().strokes.single())
    }

    @Test fun ordinaryNotesKeepTheirPreviousFileVersion() {
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(NoteDocument(strokes = listOf(wave())), it) }.toByteArray()
        DataInputStream(ByteArrayInputStream(bytes)).use { input -> input.readInt(); assertEquals(19, input.readInt()) }
    }

    @Test fun recognitionAndPressureFollowPhysicalGeometryOnLandscapePaper() {
        val landscape = PageSize(1400f, 1000f)
        val a = completed(); val b = completed(size = landscape)
        assertEquals(a.shape!!.controls.size, b.shape!!.controls.size)
        a.points.zip(b.points).forEach { (first, second) ->
            assertEquals(first.x*page.width, second.x*landscape.width, .01f)
            assertEquals(first.y*page.height, second.y*landscape.height, .01f)
            assertEquals(first.pressure, second.pressure, .001f)
        }
    }

    @Test fun turningPagesKeepsEveryEditableCurveControlAndItsPressure() {
        val free = completed()
        val bezier = ShapeSpec(ShapeKind.BEZIER, listOf(InkPoint(.2f,.2f),InkPoint(.25f,.6f),InkPoint(.5f,.1f),InkPoint(.7f,.6f)))
        val document = NoteDocument(strokes = listOf(free, Ink(bezier.outline(3f,page), 0, 3f, InkTool.SHAPE, bezier)))
        val turned = document.rotatedQuarter(true)
        for (i in document.strokes.indices) {
            val before = document.strokes[i]
            val after = turned.strokes[i]
            assertEquals(before.shape!!.controls.size, after.shape!!.controls.size)
            before.shape.controls.zip(after.shape.controls).forEach { (a,b) ->
                assertEquals(1f-a.y,b.x,.00001f); assertEquals(a.x,b.y,.00001f)
            }
            assertEquals(before.points.map { it.pressure },after.points.map { it.pressure })
        }
        val back = turned.rotatedQuarter(false)
        document.strokes.zip(back.strokes).forEach { (a,b) -> a.points.zip(b.points).forEach { (p,q) ->
            assertEquals(p.x,q.x,.00001f); assertEquals(p.y,q.y,.00001f)
        } }
    }
}
