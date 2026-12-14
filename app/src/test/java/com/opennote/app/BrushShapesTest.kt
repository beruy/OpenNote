package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class BrushShapesTest {
    private val page = PageSize()
    private val snap = SnapOptions(angle = false, aspectRatio = false)
    private val brushes = PenStyle.entries.filter { it.isBrush }
    private fun point(x: Float, y: Float) = page.control(InkPoint(x, y, .35f))
    private fun edges(vararg corners: InkPoint) = corners.toList().zipWithNext { a, b ->
        List(31) { i -> InkPoint(a.x + (b.x-a.x)*i/30, a.y + (b.y-a.y)*i/30, .35f) }
    }.flatten()
    private fun gesture(kind: ShapeKind): List<InkPoint> = when (kind) {
        ShapeKind.RECTANGLE -> edges(point(200f, 400f), point(500f, 400f), point(500f, 700f), point(200f, 700f), point(200f, 400f))
        ShapeKind.POLYGON -> edges(point(350f, 350f), point(550f, 700f), point(150f, 700f), point(350f, 350f))
        ShapeKind.LINE -> edges(point(150f, 450f), point(650f, 450f))
        else -> List(121) { i ->
            val angle = (if (kind == ShapeKind.OPEN_ARC) PI / 2 else 2 * PI) * i / 120
            point(500f + 160f * cos(angle).toFloat(), 650f + 160f * sin(angle).toFloat())
        }
    }
    private fun completed(style: PenStyle, kind: ShapeKind, held: Boolean = true): Ink = requireNotNull(
        completePenShape(Ink(gesture(kind), 0x663864DE, 8f, penStyle = style, lineStyle = ShapeLineStyle.DASHED), page, snap, held))
    private fun assertDense(ink: Ink, size: PageSize = page) {
        assertTrue(ink.points.all { it.pressure == 1f })
        ink.points.zipWithNext().forEach { (a, b) ->
            assertTrue("Sparse edge for ${ink.penStyle}: ${distanceOnPage(a,b,size)}", distanceOnPage(a,b,size) <= ink.width * .5f + .002f)
        }
    }

    @Test fun everyBrushRecognizesAllBasicShapesOnHoldAndLiftWithoutLosingItsStyle() {
        for (style in brushes) for (held in listOf(false, true)) {
            for (kind in listOf(ShapeKind.RECTANGLE, ShapeKind.POLYGON, ShapeKind.ELLIPSE, ShapeKind.LINE, ShapeKind.OPEN_ARC)) {
                val ink = completed(style, kind, held)
                assertEquals("$style $kind held=$held", kind, ink.shape?.kind)
                assertEquals(InkTool.PEN, ink.tool); assertEquals(style, ink.penStyle)
                assertEquals(0x663864DE, ink.color); assertEquals(8f, ink.width, 0f)
                assertEquals(ShapeLineStyle.DASHED, ink.lineStyle)
                assertDense(ink)
                ink.shape!!.outline(ink.width, page).forEach { vertex ->
                    assertTrue("Lost outline vertex", ink.points.any { it.x == vertex.x && it.y == vertex.y })
                }
            }
        }
    }

    @Test fun resizeAndStyleRegenerateDenseBrushGeometryWhileKeepingSharpCorners() {
        for (style in brushes) {
            val ink = completed(style, ShapeKind.RECTANGLE)
            val spec = ink.shape!!.moveHandle(2, point(700f, 900f), ink.width, page)
            val resized = ink.withShapeOutline(spec, page)
            val styled = ShapeStyle.from(resized).copy(border = 0xFF8E24AA.toInt(), width = 3f, line = ShapeLineStyle.DASH_DOT).apply(resized, page)
            assertEquals(InkTool.PEN, styled.tool); assertEquals(style, styled.penStyle)
            assertEquals(spec, styled.shape); assertEquals(0xFF8E24AA.toInt(), styled.color)
            assertEquals(ShapeLineStyle.DASH_DOT, styled.lineStyle); assertDense(styled)
            val (a, b) = spec.controls
            assertTrue(styled.points.all { abs(it.x-a.x) < .0001 || abs(it.x-b.x) < .0001 || abs(it.y-a.y) < .0001 || abs(it.y-b.y) < .0001 })
            assertTrue(styled.hasSharpShapeOutline)
        }
    }

    @Test fun brushCurvesStayEditableAndPlainPenCompletionIsUnchanged() {
        val wave = List(161) { i -> point(150f + 4f*i, 650f + 150f*sin(i * 2*PI/160).toFloat()) }
        for (style in brushes) {
            val source = Ink(wave, 0, 8f, penStyle = style)
            val curve = requireNotNull(completePenShape(source, page, snap, true))
            assertEquals(ShapeKind.FREE_CURVE, curve.shape!!.kind)
            assertEquals(InkTool.PEN, curve.tool); assertFalse(curve.hasSharpShapeOutline); assertDense(curve)
        }
        for (style in listOf(PenStyle.NATURAL, PenStyle.BALL, PenStyle.CALLIGRAPHY)) {
            assertEquals(InkTool.SHAPE, completed(style, ShapeKind.RECTANGLE).tool)
        }
    }

    @Test fun brushShapesRoundTripUndoRedoAndLegacyBrushStrokesStayUntouched() {
        val legacy = Ink(gesture(ShapeKind.RECTANGLE), 0, 8f, penStyle = PenStyle.WATERCOLOR)
        val ink = completed(PenStyle.WATERCOLOR, ShapeKind.RECTANGLE)
        val document = NoteDocument().add(legacy).add(ink)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(document, it) }.toByteArray()
        val restored = NoteCodec.read(ByteArrayInputStream(bytes))
        assertEquals(document, restored)
        assertEquals(listOf(legacy), restored.undoLast().strokes)
        assertEquals(document.strokes, restored.undoLast().redoLast().strokes)
        assertNull(restored.strokes.first().shape)
    }

    @Test fun brushShapeTransformsKeepPhysicalSpacingAndDecorativeEraserReach() {
        val glow = completed(PenStyle.GLOW, ShapeKind.RECTANGLE)
        assertEquals(glow.width * 4, glow.visualStrokeWidth, .001f)
        val source = NoteDocument(strokes = listOf(glow))
        val flipped = source.flipObjects(setOf(0), true).strokes.single()
        assertEquals(PenStyle.GLOW, flipped.penStyle); assertDense(flipped)
        val turned = source.rotatedQuarter(true)
        assertDense(turned.strokes.single(), turned.pageSize)
        val back = turned.rotatedQuarter(false).strokes.single()
        assertEquals(glow.shape!!.kind, back.shape!!.kind)
        glow.shape.controls.zip(back.shape.controls).forEach { (a,b) ->
            assertEquals(a.x,b.x,.00001f); assertEquals(a.y,b.y,.00001f)
        }
        assertDense(back)
    }

    @Test fun customHeadsAndSeparateBranchesRetainContourBoundaries() {
        val line = completed(PenStyle.DOTS, ShapeKind.LINE)
        val styled = ShapeStyle.from(line).copy(startHead = LineHead.CIRCLE, endHead = LineHead.ARROW).apply(line, page)
        val contours = styled.penShapeContours()
        assertEquals(3, contours.size)
        assertEquals(25, contours[1].size); assertEquals(3, contours[2].size)
        val reciprocal = ShapeSpec(ShapeKind.RECIPROCAL, listOf(point(200f,400f), point(700f,900f)))
        val branches = line.withShapeOutline(reciprocal, page).penShapeContours()
        assertEquals(2, branches.size); assertEquals(branches[0].size, branches[1].size)
        val collapsed = ShapeSpec(ShapeKind.FREE_CURVE, listOf(point(400f,600f),point(400f,600f)), endHead = LineHead.ARROW)
        assertEquals(1, line.withShapeOutline(collapsed, page).points.size)
    }

    @Test fun brushFillFormattingKeepsTheBrushAndDashFragmentsStayOnTheOutline() {
        val ink = completed(PenStyle.COMICS, ShapeKind.RECTANGLE)
        val filled = ShapeStyle.from(ink).copy(fill = 0x6688CC22).apply(ink, page)
        assertEquals(InkTool.PEN, filled.tool); assertEquals(PenStyle.COMICS, filled.penStyle)
        assertEquals(0x6688CC22, ShapeStyle.from(filled).fill)
        assertTrue(patternedPenStrokes(filled, page).size > 4)
        val tiny = ink.copy(points = gesture(ShapeKind.OPEN_ARC).map { it.copy(x = .2f + it.x * .02f, y = .2f + it.y * .02f) }, shape = null)
        assertNull(completePenShape(tiny, page, snap, false))
        assertNull(completePenShape(ink.copy(shape = null, locked = true), page, snap, true))
    }
}
