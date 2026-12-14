package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class ShapeRecognizerTest {
    private fun norm(x: Float, y: Float) = InkPoint(x / PAGE_WIDTH, y / PAGE_HEIGHT)
    private fun page(p: InkPoint) = InkPoint(p.x * PAGE_WIDTH, p.y * PAGE_HEIGHT)
    /** Points along straight edges between [corners], with a small deterministic wobble. */
    private fun edges(vararg corners: InkPoint): List<InkPoint> = corners.toList().zipWithNext { a, b ->
        List(20) { i ->
            val t = i / 20f
            val wobble = 3f * sin(i * 1.7f)
            norm(a.x + (b.x - a.x) * t + wobble, a.y + (b.y - a.y) * t - wobble)
        }
    }.flatten() + norm(corners.last().x, corners.last().y)

    @Test fun wobblyCircleBecomesPerfectCircle() {
        val stroke = List(60) { i ->
            val angle = 2 * PI * 0.98 * i / 59
            val r = 150f * (1f + 0.03f * sin(5 * angle).toFloat())
            norm(500f + r * cos(angle).toFloat(), 700f + r * sin(angle).toFloat())
        }
        val shape = recognizeShape(stroke)!!.map(::page)
        assertTrue(shape.size > 40)
        assertEquals(shape.first().x, shape.last().x, 0.01f)
        val width = shape.maxOf { it.x } - shape.minOf { it.x }
        val height = shape.maxOf { it.y } - shape.minOf { it.y }
        assertEquals(width, height, 0.5f)
    }

    @Test fun tiltedEllipseKeepsItsAngle() {
        val tilt = PI / 6
        val stroke = List(60) { i ->
            val t = 2 * PI * 0.98 * i / 59
            val ex = 200.0 * cos(t) * (1 + 0.02 * sin(4 * t))
            val ey = 90.0 * sin(t)
            norm((500 + ex * cos(tilt) - ey * sin(tilt)).toFloat(), (700 + ex * sin(tilt) + ey * cos(tilt)).toFloat())
        }
        val shape = recognizeShape(stroke)!!.map(::page)
        assertTrue(shape.size > 40)
        // Every point satisfies the 30-degree ellipse equation.
        shape.forEach {
            val dx = it.x - 500.0
            val dy = it.y - 700.0
            val u = (dx * cos(tilt) + dy * sin(tilt)) / 200.0
            val v = (-dx * sin(tilt) + dy * cos(tilt)) / 90.0
            assertEquals(1.0, u * u + v * v, 0.08)
        }
    }

    @Test fun nearlyUprightEllipseIsDrawnUpright() {
        val stroke = List(60) { i ->
            val t = 2 * PI * 0.98 * i / 59
            val ex = 200.0 * cos(t)
            val ey = 100.0 * sin(t)
            val tilt = PI / 60
            norm((500 + ex * cos(tilt) - ey * sin(tilt)).toFloat(), (700 + ex * sin(tilt) + ey * cos(tilt)).toFloat())
        }
        val shape = recognizeShape(stroke)!!.map(::page)
        val top = shape.minBy { it.y }
        assertEquals(500f, top.x, 3f)
    }

    @Test fun roughSquareBecomesPerfectSquare() {
        val shape = recognizeShape(edges(InkPoint(300f, 300f), InkPoint(600f, 305f), InkPoint(597f, 600f),
            InkPoint(302f, 596f), InkPoint(300f, 300f)))!!.map(::page)
        assertEquals(5, shape.size)
        assertEquals(shape.first(), shape.last())
        val xs = shape.map { it.x }.toSet()
        val ys = shape.map { it.y }.toSet()
        assertEquals(2, xs.size)
        assertEquals(2, ys.size)
        assertEquals(xs.max() - xs.min(), ys.max() - ys.min(), 0.5f)
    }

    @Test fun veryLongStrokesAreRecognizedQuicklyWithoutOverflow() {
        val zigzag = List(20_000) { i -> norm(100f + (i % 2) * 400f, 100f + i * 0.06f) }
        val start = System.nanoTime()
        assertNull(recognizeShape(zigzag))
        val circle = List(20_000) { i ->
            val angle = 2 * PI * 0.98 * i / 19_999
            norm(500f + 150f * cos(angle).toFloat(), 700f + 150f * sin(angle).toFloat())
        }
        assertEquals(ShapeKind.ELLIPSE, recognizeShapeSpec(circle)!!.kind)
        assertTrue("took ${(System.nanoTime() - start) / 1_000_000} ms", System.nanoTime() - start < 500_000_000L)
    }

    @Test fun recognizedShapesCarryEditableDefinitions() {
        val square = recognizeShapeSpec(edges(InkPoint(300f, 300f), InkPoint(600f, 305f), InkPoint(597f, 600f),
            InkPoint(302f, 596f), InkPoint(300f, 300f)))!!
        assertEquals(ShapeKind.RECTANGLE, square.kind)
        val triangle = recognizeShapeSpec(edges(InkPoint(500f, 200f), InkPoint(700f, 550f), InkPoint(300f, 550f),
            InkPoint(500f, 200f)))!!
        assertEquals(ShapeKind.POLYGON, triangle.kind)
        assertEquals(3, triangle.controls.size)
        val line = recognizeShapeSpec(List(30) { i -> norm(100f + i * 17f, 500f) })!!
        assertEquals(ShapeKind.LINE, line.kind)
        val circle = recognizeShapeSpec(List(60) { i ->
            val angle = 2 * PI * 0.98 * i / 59
            norm(500f + 150f * cos(angle).toFloat(), 700f + 150f * sin(angle).toFloat())
        })!!
        assertEquals(ShapeKind.ELLIPSE, circle.kind)
    }

    @Test fun roughTriangleBecomesStraightTriangle() {
        val shape = recognizeShape(edges(InkPoint(500f, 200f), InkPoint(700f, 550f), InkPoint(300f, 550f),
            InkPoint(500f, 200f)))!!
        assertEquals(4, shape.size)
        assertEquals(shape.first(), shape.last())
    }

    @Test fun nearlyHorizontalLineSnapsToHorizontal() {
        val stroke = List(30) { i -> norm(100f + i * 17f, 500f + i * 0.7f + 2f * sin(i.toFloat())) }
        val shape = recognizeShape(stroke)!!.map(::page)
        assertEquals(2, shape.size)
        assertEquals(shape[0].y, shape[1].y, 0.01f)
    }

    @Test fun largeOpenCircleBecomesArcAndTinyStrokesAreLeftAlone() {
        val u = List(30) { i -> val a = PI * i / 29; norm(500f + 150f * cos(a).toFloat(), 500f + 150f * sin(a).toFloat()) }
        assertEquals(ShapeKind.OPEN_ARC, recognizeShapeSpec(u)?.kind)
        assertNull(recognizeShape(List(10) { norm(500f + it, 500f + it % 2) }))
        assertNull(recognizeShape(listOf(norm(1f, 1f), norm(400f, 400f))))
    }

    @Test fun shapeToolSnapsAnglesAndSquares() {
        val start = InkPoint(100f, 100f)
        val snapped = snapShapeEnd(ShapeKind.LINE, start, InkPoint(400f, 110f))
        assertEquals(100f, snapped.y, 0.01f)
        assertEquals(hypot(300f, 10f), snapped.x - start.x, 0.01f)
        val free = InkPoint(400f, 210f)
        assertEquals(free, snapShapeEnd(ShapeKind.ARROW, start, free))
        assertEquals(InkPoint(400f, 400f), snapShapeEnd(ShapeKind.RECTANGLE, start, InkPoint(400f, 380f)))
        assertEquals(InkPoint(-200f, 400f), snapShapeEnd(ShapeKind.ELLIPSE, start, InkPoint(-190f, 400f)))
        val wide = InkPoint(400f, 250f)
        assertEquals(wide, snapShapeEnd(ShapeKind.RECTANGLE, start, wide))
    }

    @Test fun snappingCanBeTurnedOff() {
        val start = InkPoint(100f, 100f)
        val noAngle = SnapOptions(angle = false)
        val noRatio = SnapOptions(aspectRatio = false)
        val nearlyFlat = InkPoint(400f, 110f)
        assertEquals(nearlyFlat, snapShapeEnd(ShapeKind.LINE, start, nearlyFlat, noAngle))
        assertEquals(100f, snapShapeEnd(ShapeKind.LINE, start, nearlyFlat, noRatio).y, 0.01f)
        val nearlySquare = InkPoint(400f, 380f)
        assertEquals(nearlySquare, snapShapeEnd(ShapeKind.RECTANGLE, start, nearlySquare, noRatio))
        assertEquals(InkPoint(400f, 400f), snapShapeEnd(ShapeKind.RECTANGLE, start, nearlySquare, noAngle))
    }

    @Test fun recognitionHonoursSnapOptions() {
        val line = List(30) { i -> norm(100f + i * 17f, 500f + i * 0.5f) }
        val free = recognizeShapeSpec(line, snap = SnapOptions(angle = false))!!.controls.map(::page)
        assertNotEquals(free[0].y, free[1].y, 1f)
        val snapped = recognizeShapeSpec(line)!!.controls.map(::page)
        assertEquals(snapped[0].y, snapped[1].y, 0.01f)

        // Slightly oval: a circle with snapping, an ellipse without it.
        val oval = List(60) { i ->
            val a = 2 * PI * 0.98 * i / 59
            norm(500f + 150f * cos(a).toFloat(), 700f + 140f * sin(a).toFloat())
        }
        fun size(spec: ShapeSpec) = spec.controls.map(::page).let { (a, b) -> InkPoint(b.x - a.x, b.y - a.y) }
        val circle = size(recognizeShapeSpec(oval)!!)
        assertEquals(circle.x, circle.y, 0.5f)
        val ellipse = size(recognizeShapeSpec(oval, snap = SnapOptions(aspectRatio = false))!!)
        assertTrue(ellipse.x - ellipse.y > 10f)
    }

    private fun arc(cx: Double, cy: Double, r: Double, from: Double, to: Double, count: Int = 40) =
        List(count) { i -> val t = from + (to - from) * i / (count - 1); norm((cx + r * cos(t)).toFloat(), (cy + r * sin(t)).toFloat()) }

    private fun turned(points: List<InkPoint>, angle: Double, cx: Float, cy: Float) = points.map {
        val p = page(it)
        val dx = p.x - cx
        val dy = p.y - cy
        norm((cx + dx * cos(angle) - dy * sin(angle)).toFloat(), (cy + dx * sin(angle) + dy * cos(angle)).toFloat())
    }

    @Test fun gentleArcsStayCurvedAndLargeOnesBecomeEditableArcs() {
        // Small parentheses stay ink; diagram-sized 60-degree arcs become circular geometry.
        assertNull(recognizeShapeSpec(arc(500.0, 500.0, 40.0, PI - PI / 6, PI + PI / 6)))
        assertEquals(ShapeKind.OPEN_ARC, recognizeShapeSpec(arc(500.0, 700.0, 300.0, -PI / 6, PI / 6))?.kind)
        // A slightly bowed stroke (20 degrees of arc) is still meant as a line.
        assertEquals(ShapeKind.LINE, recognizeShapeSpec(arc(500.0, 700.0, 600.0, -PI / 18, PI / 18))!!.kind)
    }

    @Test fun autoShapesLeaveHandwritingSizedStrokesAlone() {
        val letterO = arc(500.0, 500.0, 12.0, -PI / 2, -PI / 2 + 2 * PI * 0.97)
        val digitOne = List(12) { norm(500f + it * 0.4f, 500f + it * 2.6f) }
        val minus = List(10) { norm(500f + it * 2.4f, 500f) }
        val delta = edges(InkPoint(500f, 480f), InkPoint(520f, 515f), InkPoint(480f, 515f), InkPoint(500f, 480f))
        listOf(letterO, digitOne, minus, delta).forEach { assertNull(recognizeShapeSpec(it, AUTO_SHAPE_MIN_SIZE)) }
        // Hold to shape is deliberate, so the same small circle is still recognized there.
        assertEquals(ShapeKind.ELLIPSE, recognizeShapeSpec(letterO)!!.kind)
        // Diagram-sized shapes are still recognized by Auto shapes.
        assertEquals(ShapeKind.ELLIPSE, recognizeShapeSpec(arc(500.0, 700.0, 150.0, 0.0, 2 * PI * 0.98, 60), AUTO_SHAPE_MIN_SIZE)!!.kind)
    }

    @Test fun snappedCirclesAreStoredUpright() {
        val overdrawn = List(80) { i ->
            val t = 2 * PI * 1.3 * i / 79
            norm((500 + 150 * cos(t)).toFloat(), (700 + 145 * sin(t)).toFloat())
        }
        val circle = recognizeShapeSpec(overdrawn)!!
        assertEquals(ShapeKind.ELLIPSE, circle.kind)
        assertEquals(0f, circle.rotation, 0f)
        val (a, b) = circle.controls.map(::page)
        assertEquals(b.x - a.x, b.y - a.y, 0.5f)
    }

    @Test fun tiltedSquaresAndRectanglesKeepRightAngles() {
        val square = edges(InkPoint(300f, 300f), InkPoint(600f, 305f), InkPoint(597f, 600f), InkPoint(302f, 596f), InkPoint(300f, 300f))
        val tilted = recognizeShapeSpec(turned(square, PI / 6, 450f, 450f))!!
        assertEquals(ShapeKind.RECTANGLE, tilted.kind)
        assertEquals(30.0, Math.toDegrees(tilted.rotation.toDouble()), 2.0)
        val (a, b) = tilted.controls.map(::page)
        assertEquals(b.x - a.x, b.y - a.y, 0.5f)
        // Every corner of the clean outline is a right angle.
        val outline = tilted.outline(0f).map(::page)
        val corners = outline.dropLast(1)
        corners.indices.forEach {
            val p = corners[(it + 3) % 4]
            val q = corners[it]
            val r = corners[(it + 1) % 4]
            assertEquals(0f, (p.x - q.x) * (r.x - q.x) + (p.y - q.y) * (r.y - q.y), 1f)
        }
        val wide = edges(InkPoint(200f, 300f), InkPoint(600f, 300f), InkPoint(600f, 500f), InkPoint(200f, 500f), InkPoint(200f, 300f))
        val wideTilted = recognizeShapeSpec(turned(wide, -PI / 5, 400f, 400f))!!
        assertEquals(ShapeKind.RECTANGLE, wideTilted.kind)
        assertEquals(-36.0, Math.toDegrees(wideTilted.rotation.toDouble()), 2.0)
        val (c, d) = wideTilted.controls.map(::page)
        assertEquals(400f, d.x - c.x, 12f)
        assertEquals(200f, d.y - c.y, 12f)
        // A tilted trapezoid has no right angles and stays a free quadrilateral.
        val trapezoid = edges(InkPoint(300f, 300f), InkPoint(500f, 300f), InkPoint(650f, 550f), InkPoint(150f, 550f), InkPoint(300f, 300f))
        assertEquals(ShapeKind.POLYGON, recognizeShapeSpec(turned(trapezoid, PI / 6, 400f, 400f))!!.kind)
    }

    @Test fun filledShapesSurviveSaveAndReload() {
        val ink = Ink(shapeOutline(ShapeKind.ELLIPSE, InkPoint(100f, 100f), InkPoint(300f, 200f), 4f), 0, 4f, InkTool.FILLED_SHAPE)
        val note = NoteDocument().add(ink)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(note, it) }.toByteArray()
        assertEquals(note, NoteCodec.read(ByteArrayInputStream(bytes)))
    }
}
