package com.opennote.app

import kotlin.math.cos
import kotlin.math.sin

val ShapeKind.editsPoints: Boolean get() = this == ShapeKind.POLYGON || this == ShapeKind.BEZIER || this == ShapeKind.FREE_CURVE

/** The curve follows the drag, bending to opposite sides at its two interior knots. */
fun smoothCurveKnots(a: InkPoint, b: InkPoint, detail: Float): List<InkPoint> {
    val dx = b.x - a.x; val dy = b.y - a.y
    val length = kotlin.math.hypot(dx, dy)
    val offset = kotlin.math.min(length / 6f, 400f) * detail * 2f
    val nx = if (length > 0f) dy / length else 0f
    val ny = if (length > 0f) -dx / length else 0f
    return listOf(a, InkPoint(a.x + dx / 3f + nx * offset, a.y + dy / 3f + ny * offset),
        InkPoint(a.x + dx * 2f / 3f - nx * offset, a.y + dy * 2f / 3f - ny * offset), b)
}

fun smoothCurveOutline(a: InkPoint, b: InkPoint, detail: Float): List<InkPoint> {
    val knots = smoothCurveKnots(a, b, detail)
    // Cubic Hermite interpolation passes through each knot with a shared tangent.
    return (0..2).flatMap { segment ->
        val p = knots[segment]; val q = knots[segment + 1]
        val before = knots[(segment - 1).coerceAtLeast(0)]
        val after = knots[(segment + 2).coerceAtMost(3)]
        (0..32).filter { segment == 0 || it > 0 }.map { i ->
            val t = i / 32f; val t2 = t * t; val t3 = t2 * t
            fun coordinate(v: (InkPoint) -> Float): Float =
                (2*t3-3*t2+1)*v(p) + (t3-2*t2+t)*(v(q)-v(before))/2 +
                    (-2*t3+3*t2)*v(q) + (t3-t2)*(v(after)-v(p))/2
            InkPoint(coordinate { it.x }, coordinate { it.y })
        }
    }
}

fun bezierControls(a: InkPoint, b: InkPoint): List<InkPoint> = listOf(a,
    InkPoint(a.x + (b.x-a.x)*0.25f,a.y + (b.y-a.y)*0.85f),
    InkPoint(a.x + (b.x-a.x)*0.75f,a.y + (b.y-a.y)*0.15f),b)

fun cubicBezier(controls: List<InkPoint>): List<InkPoint> {
    require(controls.size == 4)
    return List(97) { i ->
        val t=i/96f;val u=1-t
        fun coordinate(value: (InkPoint)->Float) = u*u*u*value(controls[0])+3*u*u*t*value(controls[1])+3*u*t*t*value(controls[2])+t*t*t*value(controls[3])
        InkPoint(coordinate { it.x },coordinate { it.y })
    }
}

/** New point-edited shapes use the existing variable control list; old shape definitions stay intact. */
fun shapeSpecFromFrame(kind: ShapeKind, frame: List<InkPoint>, rotation: Float=0f, detail: Float=if(kind in setOf(ShapeKind.ARC,ShapeKind.OPEN_ARC)) 0.25f else 0.5f,
    corners: Int=5, pageSize: PageSize=PageSize()): ShapeSpec {
    if (!kind.editsPoints) return ShapeSpec(kind,frame,rotation,detail,corners)
    val controls=if(kind==ShapeKind.BEZIER) bezierControls(frame[0],frame[1]) else if(kind==ShapeKind.FREE_CURVE) frame else {
        // A degenerate pointer-down frame must still provide valid editable vertices.
        val a=frame[0];val b=frame[1]
        val points=shapeOutlinePage(ShapeKind.REGULAR_POLYGON,
            InkPoint(a.x*pageSize.width,a.y*pageSize.height),InkPoint(b.x*pageSize.width,b.y*pageSize.height),1f,detail,corners)
        if(points.size < 4) List(corners.coerceIn(3,24)) { a } else points.dropLast(1).map(pageSize::control)
    }
    val cx=(frame[0].x+frame[1].x)*pageSize.width/2;val cy=(frame[0].y+frame[1].y)*pageSize.height/2
    val turned=controls.map { p ->
        val x=p.x*pageSize.width-cx;val y=p.y*pageSize.height-cy
        pageSize.control(InkPoint(cx+x*cos(rotation)-y*sin(rotation),cy+x*sin(rotation)+y*cos(rotation)))
    }
    return ShapeSpec(kind,turned,0f,detail,corners)
}

fun ShapeSpec.withLineHead(start: Boolean, head: LineHead): ShapeSpec =
    if (!kind.hasLineHeads) this else if(start) copy(startHead=head) else copy(endHead=head)

fun headTangentAnchor(points: List<InkPoint>, start: Boolean): InkPoint {
    val ordered=if(start) points else points.asReversed()
    val tip=ordered.first()
    val next=ordered.drop(1).firstOrNull { kotlin.math.hypot(it.x-tip.x,it.y-tip.y)>0.00001f } ?: return tip
    val segment=kotlin.math.hypot(next.x-tip.x,next.y-tip.y)
    val length=points.zipWithNext().sumOf { (a,b)->kotlin.math.hypot(b.x-a.x,b.y-a.y).toDouble() }.toFloat()
    return InkPoint(tip.x+(next.x-tip.x)*length/segment,tip.y+(next.y-tip.y)*length/segment)
}
