package com.opennote.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** New kinds are appended so stored ordinals stay valid. [drawable] kinds appear in the Shape menu. */
enum class ShapeKind(val label: String, val drawable: Boolean = true) {
    LINE("Line"), ARROW("Arrow"), RECTANGLE("Rectangle"), ELLIPSE("Ellipse"), TRIANGLE("Triangle"),
    /** Editable vertices, also produced by shape recognition. */
    POLYGON("Editable polygon"),
    DIAMOND("Diamond"), PARALLELOGRAM("Parallelogram"), TRAPEZOID("Trapezoid"),
    BLOCK_ARROW("Block arrow"), STAR("Star"), HEXAGON("Hexagon"), CYLINDER("Cylinder"),
    AXES("2D Cartesian axes"), CURVE("Curve"), SINE("Sine"), COSINE("Cosine"), PARABOLA("x²"), CUBIC("x³"), AXES_3D("3D axes"),
    /** Right angle at the bottom-left corner of the dragged box. */
    RIGHT_TRIANGLE("Right triangle"),
    HEART("Heart"), PENTAGON("Pentagon"), OCTAGON("Octagon"), SPEECH_BUBBLE("Speech bubble"),
    CROSS("Cross"), MOON("Moon"), CLOUD("Cloud"), CUBE("Cube"), CONE("Cone"), PYRAMID("Pyramid"), SPHERE("Sphere"),
    RECIPROCAL("1/x"), LOGARITHM("ln(x)"), ARC("Sector"), OPEN_ARC("Arc"), PRISM("Prism"), HEMISPHERE("Hemisphere"),
    BRACE("Brace"), OVAL_CALLOUT("Oval callout"), CLOUD_CALLOUT("Cloud callout"),
    REGULAR_POLYGON("Regular polygon"), VECTOR("Vector arrow"), BEZIER("Editable curve"),
    SPIRAL("Spiral"),
    SPRING("Spring (3D helix)"),
    /** Recognized curves keep their own editable knots. */
    FREE_CURVE("Freehand curve", drawable = false)
}

val ShapeKind.canFill: Boolean get() = isThreeDimensional || this !in setOf(ShapeKind.LINE, ShapeKind.ARROW,
    ShapeKind.AXES, ShapeKind.AXES_3D, ShapeKind.CURVE, ShapeKind.SINE, ShapeKind.COSINE, ShapeKind.PARABOLA, ShapeKind.CUBIC, ShapeKind.CYLINDER,
    ShapeKind.CUBE, ShapeKind.CONE, ShapeKind.PYRAMID, ShapeKind.SPHERE, ShapeKind.RECIPROCAL, ShapeKind.LOGARITHM, ShapeKind.OPEN_ARC, ShapeKind.BRACE, ShapeKind.PRISM, ShapeKind.HEMISPHERE, ShapeKind.VECTOR, ShapeKind.BEZIER, ShapeKind.SPIRAL, ShapeKind.SPRING, ShapeKind.FREE_CURVE)

/**
 * Number of full waves in a sine or cosine shape, stored in [ShapeSpec.corners]: the default 5
 * (and anything lower) is one wave, so shapes saved before waves could change look the same.
 */
/**
 * Corner rounding of a rectangle (0 = sharp, 1 = fully round ends), also kept in
 * [ShapeSpec.corners]: the default 5 is sharp, so existing rectangles are unchanged.
 */
/** Half the height of a cylinder's rim ellipse, as a share of the shape's height. */
fun cylinderCap(detail: Float): Float = 0.24f * detail.coerceIn(0.05f, 1f)

fun cornerRounding(corners: Int): Float = ((corners - 5) / 7f).coerceIn(0f, 1f)
fun cornersForRounding(rounding: Float): Int = 5 + kotlin.math.round(rounding.coerceIn(0f, 1f) * 7).toInt()

/** Block arrow: where the head starts, as a share of its length. */
fun blockArrowNeck(detail: Float): Float = detail.coerceIn(0f, 0.95f)
/** Block arrow: half the shaft's thickness, as a share of the arrow's width (corners 3..12). */
fun blockArrowShaft(corners: Int): Float = (0.08f + (corners.coerceIn(3, 12) - 3) * 0.06f).coerceAtMost(0.5f)
fun cornersForShaft(half: Float): Int = (kotlin.math.round((half - 0.08f) / 0.06f).toInt() + 3).coerceIn(3, 9)
fun waveCount(corners: Int): Int = (corners - 4).coerceIn(1, 8)
fun cornersForWaves(waves: Int): Int = waves.coerceIn(1, 8) + 4

/** Reuse the persisted integer shape parameter; the default 5 gives three turns. */
fun spiralTurns(corners: Int): Int = corners.coerceIn(3, 12) - 2
fun cornersForSpiralTurns(turns: Int): Int = turns.coerceIn(1, 10) + 2

/** A spring has constant-radius turns; its persisted integer parameter sets the coil count. */
fun springTurns(corners: Int): Int = corners.coerceIn(3, 12)

/** Drags shorter than this (in page units) are treated as taps and produce no shape. */
const val MIN_SHAPE_SIZE = 3f
private const val ELLIPSE_SEGMENTS = 72
private const val ARROW_HEAD_ANGLE = 28.0 * PI / 180.0

/**
 * Builds the outline of a shape dragged from [start] to [end] (page units) as a polyline in
 * normalized page coordinates. Shapes are stored as ordinary ink with [InkTool.SHAPE], so the
 * eraser, lasso, undo, saving, and thumbnails all work on them unchanged.
 */
fun shapeOutline(kind: ShapeKind, start: InkPoint, end: InkPoint, strokeWidth: Float, pageSize: PageSize = PageSize()): List<InkPoint> =
    shapeOutlinePage(kind, start, end, strokeWidth).map(pageSize::normalized)

/** The same outline in page units, not clamped to the page, so it can still be rotated. */
fun shapeOutlinePage(kind: ShapeKind, start: InkPoint, end: InkPoint, strokeWidth: Float,
    detail: Float = if (kind in setOf(ShapeKind.ARC, ShapeKind.OPEN_ARC)) 0.25f else 0.5f, corners: Int = 5): List<InkPoint> {
    val dx = end.x - start.x
    val dy = end.y - start.y
    val length = hypot(dx, dy)
    if (length < MIN_SHAPE_SIZE) return listOf(start)
    val left = min(start.x, end.x)
    val right = max(start.x, end.x)
    val top = min(start.y, end.y)
    val bottom = max(start.y, end.y)
    fun p(x: Float, y: Float) = InkPoint(left + (right - left) * x, top + (bottom - top) * y)
    fun closed(vararg points: InkPoint) = points.toList() + points.first()
    val outline = when (kind) {
        ShapeKind.SPRING -> {
            val turns = springTurns(corners)
            val samples = turns * 96
            val depth = 0.04f + 0.16f * detail.coerceIn(0f, 1f)
            // A helix projected onto the page: elliptical turns descend along a vertical axis.
            // Keep both ends open, at the back of the first and last turn.
            val coil = List(samples + 1) { i ->
                val u = i / samples.toFloat()
                val angle = -PI / 2 + 2 * PI * turns * u
                InkPoint(0.5f + 0.5f * cos(angle).toFloat(),
                    (1 - 2 * depth) * u + depth * (1 + sin(angle).toFloat()))
            }
            val low = coil.minOf { it.y }; val high = coil.maxOf { it.y }
            coil.map { p(it.x, (it.y - low) / (high - low)) }
        }
        ShapeKind.SPIRAL -> {
            val turns = spiralTurns(corners)
            val samples = turns * 96
            // Archimedean spiral: constant spacing between turns, open from centre outward.
            List(samples + 1) { i ->
                val t = i / samples.toFloat()
                val angle = 2 * PI * turns * t
                p(0.5f + 0.5f * t * cos(angle).toFloat(), 0.5f + 0.5f * t * sin(angle).toFloat())
            }
        }
        ShapeKind.BEZIER -> cubicBezier(bezierControls(start, end))
        ShapeKind.FREE_CURVE -> listOf(start, end)
        ShapeKind.CURVE -> smoothCurveOutline(start, end, detail)
        ShapeKind.OPEN_ARC, ShapeKind.PRISM, ShapeKind.HEMISPHERE, ShapeKind.BRACE,
        ShapeKind.OVAL_CALLOUT, ShapeKind.CLOUD_CALLOUT, ShapeKind.REGULAR_POLYGON, ShapeKind.VECTOR ->
            extendedShapeOutline(kind, start, end, strokeWidth, detail, corners)
        ShapeKind.ARC -> {
            val sweep = detail.coerceIn(MIN_ARC_SWEEP, 1f) * 2 * PI
            val steps = kotlin.math.ceil(detail.coerceIn(0f, 1f) * ELLIPSE_SEGMENTS).toInt().coerceAtLeast(1)
            listOf(p(0.5f, 0.5f)) + List(steps + 1) { i ->
                val angle = sweep * i / steps
                p(0.5f + 0.5f * cos(angle).toFloat(), 0.5f + 0.5f * sin(angle).toFloat())
            } + p(0.5f, 0.5f)
        }
        ShapeKind.DIAMOND -> closed(p(0.5f, 0f), p(1f, 0.5f), p(0.5f, 1f), p(0f, 0.5f))
        ShapeKind.RIGHT_TRIANGLE -> closed(p(0f, 0f), p(0f, 1f), p(1f, 1f))
        // [detail] sets how far the top side is pushed over (parallelogram) or drawn in (trapezoid); 0.5 is the old look.
        ShapeKind.PARALLELOGRAM -> { val off = detail * 0.5f; closed(p(off, 0f), p(1f, 0f), p(1f - off, 1f), p(0f, 1f)) }
        ShapeKind.TRAPEZOID -> { val inset = detail * 0.5f; closed(p(inset, 0f), p(1f - inset, 0f), p(1f, 1f), p(0f, 1f)) }
        ShapeKind.BLOCK_ARROW -> {
            // [detail] is where the head starts along the arrow (0: all head, a triangle);
            // [corners] sets how thick the shaft is.
            val neck = blockArrowNeck(detail)
            val half = blockArrowShaft(corners)
            closed(p(0f, 0.5f - half), p(neck, 0.5f - half), p(neck, 0f), p(1f, 0.5f),
                p(neck, 1f), p(neck, 0.5f + half), p(0f, 0.5f + half))
        }
        ShapeKind.HEART -> heartTemplate(96).map { p(it.x, it.y) }.let { it + it.first() }
        ShapeKind.CROSS -> closed(p(0.35f, 0f), p(0.65f, 0f), p(0.65f, 0.35f), p(1f, 0.35f), p(1f, 0.65f),
            p(0.65f, 0.65f), p(0.65f, 1f), p(0.35f, 1f), p(0.35f, 0.65f), p(0f, 0.65f), p(0f, 0.35f), p(0.35f, 0.35f))
        ShapeKind.SPEECH_BUBBLE -> {
            // A rounded box with a tail at the lower left, as one closed outline.
            val r = 0.12f
            fun arc(cx: Float, cy: Float, from: Double) = List(7) { i ->
                val a = from + PI / 2 * i / 6
                p(cx + r * cos(a).toFloat(), cy + r * sin(a).toFloat())
            }
            val bottom = 0.78f
            arc(1f - r, r, -PI / 2) + arc(1f - r, bottom - r, 0.0) +
                listOf(p(0.35f, bottom), p(0.18f, 1f), p(0.22f, bottom)) +
                arc(r, bottom - r, PI / 2) + arc(r, r, PI) + p(1f - r, 0f)
        }
        ShapeKind.MOON -> {
            // Crescent: the outer arc bulges fully left, the inner arc only part way.
            val outer = List(49) { i -> val a = PI / 2 + PI * i / 48; p(0.5f + 0.5f * cos(a).toFloat(), 0.5f - 0.5f * sin(a).toFloat()) }
            val inner = List(49) { i -> val a = 3 * PI / 2 - PI * i / 48; p(0.5f + 0.22f * cos(a).toFloat(), 0.5f - 0.5f * sin(a).toFloat()) }
            outer + inner.drop(1)
        }
        ShapeKind.CLOUD -> {
            // Bumps around an ellipse.
            val bumps = 9
            List(bumps * 12 + 1) { i ->
                val a = 2 * PI * i / (bumps * 12)
                val bump = abs(sin(bumps * a / 2)).toFloat()
                val rr = 0.82f + 0.18f * bump
                p(0.5f + 0.5f * rr * cos(a).toFloat(), 0.5f + 0.5f * rr * sin(a).toFloat())
            }
        }
        ShapeKind.CUBE -> {
            val d = 0.25f
            // Front square, then the top and right faces, retracing edges so it stays one polyline.
            listOf(p(0f, d), p(1f - d, d), p(1f - d, 1f), p(0f, 1f), p(0f, d), p(d, 0f), p(1f, 0f),
                p(1f - d, d), p(1f, 0f), p(1f, 1f - d), p(1f - d, 1f))
        }
        ShapeKind.CONE -> {
            val base = List(49) { i -> val a = 2 * PI * i / 48; p(0.5f + 0.5f * cos(a).toFloat(), 0.88f + 0.12f * sin(a).toFloat()) }
            base + p(0.5f, 0f) + p(0f, 0.88f)
        }
        ShapeKind.PYRAMID -> listOf(p(0.5f, 0f), p(0f, 0.8f), p(0.6f, 1f), p(0.5f, 0f), p(1f, 0.75f), p(0.6f, 1f))
        ShapeKind.SPHERE -> {
            val outline = List(73) { i -> val a = 2 * PI * i / 72; p(0.5f + 0.5f * cos(a).toFloat(), 0.5f + 0.5f * sin(a).toFloat()) }
            val equator = List(37) { i -> val a = PI * i / 36; p(0.5f + 0.5f * cos(a).toFloat(), 0.5f + 0.125f * sin(a).toFloat()) }
            outline + equator
        }
        ShapeKind.STAR, ShapeKind.HEXAGON, ShapeKind.PENTAGON, ShapeKind.OCTAGON -> {
            val count = when (kind) { ShapeKind.STAR -> corners * 2; ShapeKind.PENTAGON -> 5; ShapeKind.OCTAGON -> 8; else -> 6 }
            val vertices = List(count) { i ->
                val angle = -PI / 2 + 2 * PI * i / count
                val radius = if (kind == ShapeKind.STAR && i % 2 == 1) 0.15f + detail * 0.7f else 1f
                p(0.5f + 0.5f * radius * cos(angle).toFloat(), 0.5f + 0.5f * radius * sin(angle).toFloat())
            }
            vertices + vertices.first()
        }
        ShapeKind.CYLINDER -> {
            // Whole top rim, then the sides and only the front half of the bottom rim, like a drawn can.
            // [detail] sets how deep the rims are (how much the can is seen from above); 0.5 is the old look.
            val cap = cylinderCap(detail)
            val top = List(49) { i -> val a = 2 * PI * i / 48; p(0.5f + 0.5f * cos(a).toFloat(), cap + cap * sin(a).toFloat()) }
            val bottomFront = List(25) { i -> val a = PI * i / 24; p(0.5f + 0.5f * cos(a).toFloat(), 1f - cap + cap * sin(a).toFloat()) }
            top + bottomFront + p(0f, cap)
        }
        ShapeKind.AXES -> {
            // Existing axes use detail=.5/corners=5: centered origin, four quadrants.
            val ox=detail.coerceIn(.05f,.95f);val oy=1f-ox
            listOf(p(if(corners==3) ox else 0f,oy),p(1f,oy),p(.94f,oy-.04f),p(1f,oy),
                p(.94f,oy+.04f),p(1f,oy),p(ox,oy),p(ox,if(corners==3) oy else 1f),p(ox,0f),
                p(ox-.04f,.06f),p(ox,0f),p(ox+.04f,.06f))
        }
        ShapeKind.AXES_3D -> {
            val center = p(0.5f, 0.5f)
            listOf(p(0.5f, 0f), p(0.46f, 0.06f), p(0.5f, 0f), p(0.54f, 0.06f), p(0.5f, 0f),
                center, p(1f, 0.5f), p(0.94f, 0.46f), p(1f, 0.5f), p(0.94f, 0.54f), p(1f, 0.5f),
                center, p(0f, 1f), p(0.02f, 0.91f), p(0f, 1f), p(0.09f, 0.98f))
        }
        ShapeKind.SINE, ShapeKind.COSINE, ShapeKind.PARABOLA, ShapeKind.CUBIC -> {
          val waves = if (kind == ShapeKind.SINE || kind == ShapeKind.COSINE) waveCount(corners) else 1
          val samples = 96 * waves
          List(samples + 1) { i ->
            val x = i / samples.toFloat()
            val t = 2f * x - 1f
            val amplitude = detail
            val y = when (kind) {
                ShapeKind.SINE -> 0.5f - amplitude * sin(2 * PI * waves * x).toFloat()
                ShapeKind.COSINE -> 0.5f - amplitude * cos(2 * PI * waves * x).toFloat()
                ShapeKind.PARABOLA -> if (dy >= 0f) 1f - t * t else t * t
                else -> 0.5f + t * t * t * 0.5f
            }
            if (kind == ShapeKind.CUBIC) InkPoint(start.x + dx * x, start.y + dy * y) else p(x, y)
          }
        }
        // Plot x,y in [-4,4]. Omit the asymptote; each branch has 97 samples.
        ShapeKind.RECIPROCAL -> listOf(-1f, 1f).flatMap { sign ->
            List(97) { i ->
                val x = if (sign < 0) -4f + 3.75f * i / 96f else 0.25f + 3.75f * i / 96f
                p((x + 4f) / 8f, (4f - 1f / x) / 8f)
            }
        }
        // Positive domain [exp(-2),exp(2)], y in [-2,2].
        ShapeKind.LOGARITHM -> List(97) { i ->
            val y = -2f + 4f * i / 96f
            val x = kotlin.math.exp(y)
            p(x / kotlin.math.exp(2f), (2f - y) / 4f)
        }
        ShapeKind.POLYGON -> extendedShapeOutline(ShapeKind.REGULAR_POLYGON,start,end,strokeWidth,detail,corners)
        ShapeKind.LINE -> listOf(start, end)
        ShapeKind.ARROW -> {
            // Proportional to length and width only, so a resized arrow matches its regenerated outline.
            val head = min(length * 0.4f, strokeWidth * 4f + length * 0.06f)
            val backX = -dx / length
            val backY = -dy / length
            fun wing(angle: Double) = InkPoint(
                end.x + head * (backX * cos(angle) - backY * sin(angle)).toFloat(),
                end.y + head * (backX * sin(angle) + backY * cos(angle)).toFloat())
            // One polyline: shaft to the tip, then out and back along each side of the head.
            listOf(start, end, wing(ARROW_HEAD_ANGLE), end, wing(-ARROW_HEAD_ANGLE))
        }
        ShapeKind.RECTANGLE -> {
            val r = cornerRounding(corners) * min(right - left, bottom - top) / 2
            if (r <= 0f) listOf(InkPoint(left, top), InkPoint(right, top), InkPoint(right, bottom),
                InkPoint(left, bottom), InkPoint(left, top))
            else {
                // Rounded corners: a quarter circle at each corner, clockwise from the top edge.
                fun arc(cx: Float, cy: Float, from: Double) = List(9) { i ->
                    val a = from + PI / 2 * i / 8
                    InkPoint(cx + r * cos(a).toFloat(), cy + r * sin(a).toFloat())
                }
                val outline = arc(right - r, top + r, -PI / 2) + arc(right - r, bottom - r, 0.0) +
                    arc(left + r, bottom - r, PI / 2) + arc(left + r, top + r, PI)
                outline + outline.first()
            }
        }
        ShapeKind.ELLIPSE -> {
            val cx = (left + right) / 2
            val cy = (top + bottom) / 2
            val rx = (right - left) / 2
            val ry = (bottom - top) / 2
            List(ELLIPSE_SEGMENTS + 1) { i ->
                val angle = 2 * PI * i / ELLIPSE_SEGMENTS
                InkPoint(cx + rx * cos(angle).toFloat(), cy + ry * sin(angle).toFloat())
            }
        }
        ShapeKind.TRIANGLE -> {
            // [detail] is where the top point sits along the top of the frame (0.5: in the middle).
            val apex = InkPoint(left + (right - left) * detail, top)
            listOf(apex, InkPoint(right, bottom), InkPoint(left, bottom), apex)
        }
    }
    return outline
}

/** Reciprocal branches are separate paths, including for hit testing. */
fun Ink.startsContour(index: Int): Boolean = index == 0 ||
    (shape?.kind == ShapeKind.RECIPROCAL && index == points.size / 2) ||
    (shape?.let { spec ->
        if (!spec.customHeads) false else {
            val first = lineHeadPointCount(spec.effectiveStartHead)
            val last = lineHeadPointCount(spec.effectiveEndHead)
            (first > 0 && index == points.size - first - last) || (last > 0 && index == points.size - last)
        }
    } ?: false)
