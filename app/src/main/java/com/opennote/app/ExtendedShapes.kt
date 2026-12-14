package com.opennote.app

import kotlin.math.*

/** Stored by ordinal; append new appearances only. DEFAULT preserves legacy arrow geometry. */
enum class LineHead(val label: String) { DEFAULT("Default"), NONE("None"), ARROW("Arrow"), TRIANGLE("Triangle"), CIRCLE("Circle"), SQUARE("Square") }

val ShapeKind.hasLineHeads: Boolean get() = this in setOf(ShapeKind.LINE, ShapeKind.ARROW, ShapeKind.VECTOR, ShapeKind.CURVE, ShapeKind.BEZIER, ShapeKind.FREE_CURVE)
val ShapeKind.isThreeDimensional: Boolean get() = this in setOf(ShapeKind.CYLINDER, ShapeKind.CUBE, ShapeKind.CONE,
    ShapeKind.PYRAMID, ShapeKind.SPHERE, ShapeKind.PRISM, ShapeKind.HEMISPHERE)
val ShapeSpec.customHeads: Boolean get() = kind.hasLineHeads && (startHead != LineHead.DEFAULT || endHead != LineHead.DEFAULT)
val ShapeSpec.effectiveStartHead: LineHead get() = if (startHead == LineHead.DEFAULT) LineHead.NONE else startHead
val ShapeSpec.effectiveEndHead: LineHead get() = if (endHead == LineHead.DEFAULT) {
    if (kind == ShapeKind.ARROW || kind == ShapeKind.VECTOR) LineHead.ARROW else LineHead.NONE
} else endHead

fun lineHeadPointCount(head: LineHead): Int = when (head) {
    LineHead.DEFAULT, LineHead.NONE -> 0
    LineHead.ARROW -> 3
    LineHead.TRIANGLE -> 4
    LineHead.CIRCLE -> 25
    LineHead.SQUARE -> 5
}

/** Each head is a separate contour: no invisible connector is drawn or hit by the eraser. */
fun lineHeadOutline(head: LineHead, tip: InkPoint, toward: InkPoint, width: Float): List<InkPoint> {
    val length = hypot(toward.x - tip.x, toward.y - tip.y)
    val ux = if (length > 0.00001f) (toward.x - tip.x) / length else 1f
    val uy = if (length > 0.00001f) (toward.y - tip.y) / length else 0f
    val size = min(length * 0.4f, width * 4 + length * 0.06f).coerceAtLeast(0.01f)
    fun p(x: Float, y: Float) = InkPoint(tip.x + size * (ux * x - uy * y), tip.y + size * (uy * x + ux * y))
    return when (head) {
        LineHead.DEFAULT, LineHead.NONE -> emptyList()
        LineHead.ARROW -> listOf(p(1f, 0.5f), tip, p(1f, -0.5f))
        LineHead.TRIANGLE -> listOf(tip, p(1f, 0.55f), p(1f, -0.55f), tip)
        LineHead.SQUARE -> listOf(p(0f, -0.5f), p(1f, -0.5f), p(1f, 0.5f), p(0f, 0.5f), p(0f, -0.5f))
        LineHead.CIRCLE -> List(25) { i -> val a = 2 * PI * i / 24; p(0.5f + 0.5f * cos(a).toFloat(), 0.5f * sin(a).toFloat()) }
    }
}

fun extendedShapeOutline(kind: ShapeKind, start: InkPoint, end: InkPoint, width: Float, detail: Float, corners: Int): List<InkPoint> {
    val l = min(start.x, end.x); val r = max(start.x, end.x)
    val t = min(start.y, end.y); val b = max(start.y, end.y)
    fun p(x: Float, y: Float) = InkPoint(l + (r - l) * x, t + (b - t) * y)
    fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float, from: Double, sweep: Double, n: Int) = List(n + 1) { i ->
        val a = from + sweep * i / n; p(cx + rx * cos(a).toFloat(), cy + ry * sin(a).toFloat())
    }
    return when (kind) {
        ShapeKind.OPEN_ARC -> {
            val sweep = detail.coerceIn(MIN_ARC_SWEEP, 1f)
            ellipse(0.5f, 0.5f, 0.5f, 0.5f, 0.0, sweep * 2 * PI, ceil(sweep * 72).toInt())
        }
        ShapeKind.REGULAR_POLYGON -> {
            val n = corners.coerceIn(3, 72)
            List(n) { i -> val a = -PI / 2 + 2 * PI * i / n; p(0.5f + 0.5f * cos(a).toFloat(), 0.5f + 0.5f * sin(a).toFloat()) }.let { it + it.first() }
        }
        ShapeKind.PRISM -> listOf(p(0f, 0.35f), p(0.55f, 0.35f), p(0.275f, 1f), p(0f, 0.35f),
            p(0.45f, 0f), p(1f, 0f), p(0.55f, 0.35f), p(1f, 0f), p(0.725f, 0.65f), p(0.45f, 0f), p(0.725f, 0.65f), p(0.275f, 1f))
        ShapeKind.HEMISPHERE -> ellipse(0.5f, 0.8f, 0.5f, 0.8f, PI, PI, 48) +
            ellipse(0.5f, 0.8f, 0.5f, 0.2f, 0.0, 2 * PI, 48).drop(1)
        ShapeKind.BRACE -> {
            // Four cubic sections form a vertical brace with a pinched waist.
            fun curve(a: InkPoint, c: InkPoint, d: InkPoint, z: InkPoint) = List(17) { i ->
                val u = i / 16f; val v = 1 - u
                InkPoint(v*v*v*a.x + 3*v*v*u*c.x + 3*v*u*u*d.x + u*u*u*z.x,
                    v*v*v*a.y + 3*v*v*u*c.y + 3*v*u*u*d.y + u*u*u*z.y)
            }
            curve(p(1f,0f),p(0.25f,0f),p(0.55f,0.12f),p(0.45f,0.27f)) +
                curve(p(0.45f,0.27f),p(0.45f,0.43f),p(0.35f,0.46f),p(0f,0.5f)).drop(1) +
                curve(p(0f,0.5f),p(0.35f,0.54f),p(0.45f,0.57f),p(0.45f,0.73f)).drop(1) +
                curve(p(0.45f,0.73f),p(0.55f,0.88f),p(0.25f,1f),p(1f,1f)).drop(1)
        }
        ShapeKind.OVAL_CALLOUT, ShapeKind.CLOUD_CALLOUT -> {
            // Replace a short lower-left arc with a tail; the border remains one closed contour.
            val from = 0.72 * PI; val sweep = 1.84 * PI
            val body = List(97) { i ->
                val a = from + sweep * i / 96
                val bump = if (kind == ShapeKind.CLOUD_CALLOUT) 0.88f + 0.12f * abs(sin(a * 5)).toFloat() else 1f
                p(0.5f + 0.5f * bump * cos(a).toFloat(), 0.4f + 0.4f * bump * sin(a).toFloat())
            }
            body + p(0.08f, 1f) + body.first()
        }
        ShapeKind.VECTOR -> shapeOutlinePage(ShapeKind.ARROW, start, end, width)
        else -> error("Not an extended shape: $kind")
    }
}

/** Silhouettes exclude internal/back edges while retaining each object's outside boundary. */
fun shapeSilhouette(kind: ShapeKind, start: InkPoint, end: InkPoint, detail: Float = 0.5f): List<InkPoint> {
    val l = min(start.x, end.x); val r = max(start.x, end.x); val t = min(start.y, end.y); val b = max(start.y, end.y)
    fun p(x: Float, y: Float) = InkPoint(l + (r-l)*x, t + (b-t)*y)
    fun closed(vararg points: InkPoint) = points.toList() + points.first()
    return when (kind) {
        ShapeKind.CUBE -> closed(p(0f,0.25f),p(0.25f,0f),p(1f,0f),p(1f,0.75f),p(0.75f,1f),p(0f,1f))
        ShapeKind.PRISM -> closed(p(0f,0.35f),p(0.45f,0f),p(1f,0f),p(0.725f,0.65f),p(0.275f,1f))
        ShapeKind.PYRAMID -> closed(p(0.5f,0f),p(1f,0.75f),p(0.6f,1f),p(0f,0.8f))
        ShapeKind.SPHERE -> shapeOutlinePage(ShapeKind.ELLIPSE,start,end,1f)
        ShapeKind.CYLINDER -> {
            val cap = cylinderCap(detail)
            fun arc(cy: Float, from: Double) = List(25) { i -> val a=from+PI*i/24; p(0.5f+0.5f*cos(a).toFloat(),cy+cap*sin(a).toFloat()) }
            val top=arc(cap,PI); val bottom=arc(1f-cap,0.0)
            top+bottom+top.first()
        }
        ShapeKind.CONE -> {
            val base=List(25) { i -> val a=PI*i/24; p(0.5f+0.5f*cos(a).toFloat(),0.88f+0.12f*sin(a).toFloat()) }
            listOf(p(0.5f,0f))+base+p(0.5f,0f)
        }
        ShapeKind.HEMISPHERE -> {
            val top=List(49) { i -> val a=PI+PI*i/48; p(0.5f+0.5f*cos(a).toFloat(),0.8f+0.8f*sin(a).toFloat()) }
            val bottom=List(25) { i -> val a=PI*i/24; p(0.5f+0.5f*cos(a).toFloat(),0.8f+0.2f*sin(a).toFloat()) }
            top+bottom.drop(1)
        }
        else -> shapeOutlinePage(kind,start,end,1f)
    }
}
