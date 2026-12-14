package com.opennote.app

import kotlin.math.*

/** Handles live in normalized page coordinates; rotation is calculated in physical page units. */
/** Indices of the four side handles (top, right, bottom, left). */
const val EDGE_HANDLE = 100
data class ShapeHandle(val point: InkPoint, val index: Int)
/** Star: the tip after the top one; turning it around the star changes how many points it has. */
const val STAR_POINTS_HANDLE = -4
/** Block arrow: the outer corner of the head; sliding it along the arrow makes the head longer or shorter. */
const val ARROW_HEAD_HANDLE = -5
/** Block arrow: on the shaft's edge; sliding it sideways makes the shaft thicker or thinner. */
const val ARROW_SHAFT_HANDLE = -6
/** The corner-radius handle (Notewise "All"): just inside the first corner, moving inward as corners round. */
const val ROUNDING_HANDLE = -7
/**
 * The anchor point that reshapes a shape (Notewise "tap and hold the anchor point, then move it"):
 * a triangle's top point, a parallelogram's or trapezoid's top corner, a cylinder's rim.
 */
const val ANCHOR_HANDLE = -8
/** End of the sector sweep, measured clockwise from the right edge. */
const val ARC_ANGLE_HANDLE = -9
internal const val MIN_ARC_SWEEP = 1f / 360f
internal fun shapeDetailAfterKindChange(from: ShapeKind, to: ShapeKind, detail: Float): Float = when {
    from == to -> detail
    from in setOf(ShapeKind.ARC, ShapeKind.OPEN_ARC) && to in setOf(ShapeKind.ARC, ShapeKind.OPEN_ARC) -> detail.coerceIn(MIN_ARC_SWEEP, 1f)
    to in setOf(ShapeKind.ARC, ShapeKind.OPEN_ARC) -> 0.25f
    else -> 0.5f
}
/** Shapes whose [ShapeSpec.detail] is moved with [ANCHOR_HANDLE]. */
val ANCHOR_SHAPES = setOf(ShapeKind.TRIANGLE, ShapeKind.PARALLELOGRAM, ShapeKind.TRAPEZOID, ShapeKind.CYLINDER)
/** New shapes of these kinds start in their usual form, whatever another shape's detail setting is. */
fun startDetail(kind: ShapeKind, detail: Float): Float = when {
    kind in setOf(ShapeKind.ARC, ShapeKind.OPEN_ARC) -> detail.coerceIn(MIN_ARC_SWEEP, 1f)
    kind in ANCHOR_SHAPES -> 0.5f
    else -> detail
}
/** Corner [i]'s own radius handle ("Individual") is CORNER_ROUND_HANDLE - i. */
const val CORNER_ROUND_HANDLE = -1000

internal fun ShapeSpec.turn(p: InkPoint, angle: Float = rotation, pageSize: PageSize = PageSize()): InkPoint {
    val cx = (controls[0].x + controls[1].x) * pageSize.width / 2
    val cy = (controls[0].y + controls[1].y) * pageSize.height / 2
    val dx = p.x * pageSize.width - cx
    val dy = p.y * pageSize.height - cy
    return InkPoint((cx + dx * cos(angle) - dy * sin(angle)) / pageSize.width,
        (cy + dx * sin(angle) + dy * cos(angle)) / pageSize.height)
}

/** Shapes edited by a frame (Notewise style): four corner handles plus the shape's own red handles. */
fun ShapeSpec.usesFrame(): Boolean = !kind.editsPoints && kind != ShapeKind.LINE && kind != ShapeKind.ARROW && kind != ShapeKind.VECTOR

/** The frame's corners, clockwise from the top left, turned with the shape. */
fun ShapeSpec.frameCorners(pageSize: PageSize = PageSize()): List<InkPoint> {
    val a = controls[0]; val b = controls[1]
    val l = min(a.x, b.x); val r = max(a.x, b.x); val t = min(a.y, b.y); val bt = max(a.y, b.y)
    return listOf(InkPoint(l, t), InkPoint(r, t), InkPoint(r, bt), InkPoint(l, bt)).map { turn(it, pageSize = pageSize) }
}

/** The rotation knob follows the frame's top edge in physical page coordinates. */
fun ShapeSpec.rotationKnob(page: PageSize, distance: Float): Pair<InkPoint, InkPoint> {
    val corners=frameCorners(page)
    val top=InkPoint((corners[0].x+corners[1].x)/2,(corners[0].y+corners[1].y)/2)
    val center=InkPoint((controls[0].x+controls[1].x)/2,(controls[0].y+controls[1].y)/2)
    val dx=(top.x-center.x)*page.width;val dy=(top.y-center.y)*page.height
    val length=hypot(dx,dy).coerceAtLeast(.00001f)
    return top to InkPoint(top.x+dx/length*distance/page.width,top.y+dy/length*distance/page.height)
}

/** Menu anchors follow the editing frame, which does not shrink as corners are rounded. */
fun ShapeSpec.menuBounds(pageSize: PageSize = PageSize()): SelectionBounds {
    val anchors = if (usesFrame()) frameCorners(pageSize) else controls
    return SelectionBounds(anchors.minOf { it.x }, anchors.minOf { it.y }, anchors.maxOf { it.x }, anchors.maxOf { it.y })
}

/** The sharp corners of a shape with straight sides (normalized, turned with the shape). */
fun ShapeSpec.sharpCorners(width: Float, pageSize: PageSize = PageSize()): List<InkPoint> {
    val unrounded = (if (kind == ShapeKind.RECTANGLE) copy(corners = 5) else this).sharp()
    val points = unrounded.outline(width, pageSize).toMutableList()
    fun distance(a: InkPoint, b: InkPoint) = hypot((a.x-b.x)*pageSize.width, (a.y-b.y)*pageSize.height)
    while (points.size > 1 && distance(points.first(), points.last()) < .01f) points.removeAt(points.lastIndex)
    var changed = true
    while (changed && points.size > 3) {
        changed = false
        for (i in points.indices) {
            val a = points[(i+points.size-1)%points.size]; val b = points[i]; val c = points[(i+1)%points.size]
            val ux = (b.x-a.x)*pageSize.width; val uy = (b.y-a.y)*pageSize.height
            val vx = (c.x-b.x)*pageSize.width; val vy = (c.y-b.y)*pageSize.height
            val chord = distance(a,c)
            if (distance(a,b) < .01f || chord > .01f && abs(ux*vy-uy*vx)/chord < .01f && ux*vx+uy*vy >= 0f) {
                points.removeAt(i); changed = true; break
            }
        }
    }
    return points
}

/** Rounding mode belongs to this shape and travels with its saved geometry. */
internal fun ShapeSpec.withIndividualRounding(enabled: Boolean, width: Float, pageSize: PageSize): ShapeSpec {
    val radius = shownRounding
    val base = if (kind == ShapeKind.RECTANGLE) copy(corners = 5) else this
    return base.copy(rounding = radius, cornerRounds = if (enabled)
        List(base.sharpCorners(width, pageSize).size) { cornerRounds.getOrNull(it) ?: radius } else emptyList())
}

/** Where a corner's radius handle sits: from the corner toward the shape's centre, further in as it rounds. */
private fun roundingHandleAt(corner: InkPoint, center: InkPoint, rounding: Float) = InkPoint(
    corner.x + (center.x - corner.x) * (ROUND_HANDLE_START + ROUND_HANDLE_RANGE * rounding),
    corner.y + (center.y - corner.y) * (ROUND_HANDLE_START + ROUND_HANDLE_RANGE * rounding))
private const val ROUND_HANDLE_START = 0.14f
private const val ROUND_HANDLE_RANGE = 0.45f

/** The radius a handle dragged to [p] gives: how far along the line from [corner] to [center] it is. */
private fun roundingFromHandle(p: InkPoint, corner: InkPoint, center: InkPoint, pageSize: PageSize): Float {
    val dx = (center.x - corner.x) * pageSize.width; val dy = (center.y - corner.y) * pageSize.height
    val length2 = dx * dx + dy * dy
    if (length2 < 1e-6f) return 0f
    val t = ((p.x - corner.x) * pageSize.width * dx + (p.y - corner.y) * pageSize.height * dy) / length2
    return ((t - ROUND_HANDLE_START) / ROUND_HANDLE_RANGE).coerceIn(0f, 1f)
}

/**
 * The shape's handles. With [individual] (Notewise "Individual" corner radius) every corner has
 * its own radius handle instead of the one shared handle.
 */
fun ShapeSpec.handles(width: Float, pageSize: PageSize = PageSize(), individual: Boolean = cornerRounds.isNotEmpty()): List<ShapeHandle> {
    // As in Notewise: a shape has its frame's four corners (drag to resize, the opposite corner
    // stays put) and its own red handles. Lines and arrows have their two ends; a free polygon
    // (from shape recognition) its vertices.
    val anchors = when {
        kind.editsPoints -> controls
        usesFrame() -> frameCorners(pageSize)
        else -> controls.map { turn(it,pageSize = pageSize) }
    }
    // Keep original control indices when hiding redundant legacy polygon vertices.
    val result = if (kind == ShapeKind.POLYGON) sharpCorners(width, pageSize).map { point ->
        val index = controls.indices.minBy { i ->
            val dx = (controls[i].x-point.x)*pageSize.width; val dy = (controls[i].y-point.y)*pageSize.height
            dx*dx+dy*dy
        }
        ShapeHandle(point,index)
    }.toMutableList() else anchors.mapIndexed { i, p -> ShapeHandle(p, i) }.toMutableList()
    if (kind in setOf(ShapeKind.ARC, ShapeKind.OPEN_ARC)) {
        val a = controls[0]; val b = controls[1]
        val angle = detail.coerceIn(MIN_ARC_SWEEP, 1f) * 2 * PI
        val at = InkPoint((a.x + b.x) / 2 + abs(b.x - a.x) / 2 * cos(angle).toFloat(),
            (a.y + b.y) / 2 + abs(b.y - a.y) / 2 * sin(angle).toFloat())
        result += ShapeHandle(turn(at, pageSize = pageSize), ARC_ANGLE_HANDLE)
    }
    if (kind == ShapeKind.STAR) {
        // As in Notewise: the inner corner sets how deep the points are, the next tip how many there are.
        val outline = sharp().outline(width,pageSize)
        result += ShapeHandle(outline[1], -1)
        result += ShapeHandle(outline[2], STAR_POINTS_HANDLE)
    }
    if (kind == ShapeKind.BLOCK_ARROW) {
        val a = controls[0]; val b = controls[1]
        val l = min(a.x, b.x); val r = max(a.x, b.x); val t = min(a.y, b.y); val bt = max(a.y, b.y)
        fun box(u: Float, v: Float) = turn(InkPoint(l + (r - l) * u, t + (bt - t) * v), pageSize = pageSize)
        val neck = blockArrowNeck(detail); val half = blockArrowShaft(corners)
        result += ShapeHandle(box(neck, 0f), ARROW_HEAD_HANDLE)
        result += ShapeHandle(box(neck / 2, 0.5f - half), ARROW_SHAFT_HANDLE)
    }
    if (kind in ANCHOR_SHAPES) {
        val a = controls[0]; val b = controls[1]
        val l = min(a.x, b.x); val r = max(a.x, b.x); val t = min(a.y, b.y); val bt = max(a.y, b.y)
        val at = when (kind) {
            ShapeKind.TRIANGLE -> InkPoint(l + (r - l) * detail, t)
            ShapeKind.CYLINDER -> InkPoint((l + r) / 2, t + (bt - t) * cylinderCap(detail) * 2)
            else -> InkPoint(l + (r - l) * detail * 0.5f, t)
        }
        result += ShapeHandle(turn(at, pageSize = pageSize), ANCHOR_HANDLE)
    }
    if (kind.roundable) {
        // Corner radius (Notewise): one handle just inside the first corner (the top point of a star or
        // triangle), or one inside every corner when they are rounded one by one.
        val corners = sharpCorners(width, pageSize)
        if (corners.size >= 3) {
            val center = InkPoint(corners.map { it.x }.average().toFloat(), corners.map { it.y }.average().toFloat())
            if (individual) corners.forEachIndexed { i, c -> result += ShapeHandle(roundingHandleAt(c, center, roundingAt(i)), CORNER_ROUND_HANDLE - i) }
            else result += ShapeHandle(roundingHandleAt(corners[0], center, shownRounding), ROUNDING_HANDLE)
        }
    }
    if (kind == ShapeKind.ELLIPSE) {
        // A circle or ellipse also has a handle in the middle of each side, to stretch it one way.
        val f = frameCorners(pageSize)
        for (i in 0..3) {
            val a = f[i]; val b = f[(i + 1) % 4]
            result += ShapeHandle(InkPoint((a.x + b.x) / 2, (a.y + b.y) / 2), EDGE_HANDLE + i)
        }
    }
    if (kind == ShapeKind.CURVE) {
        val knots = smoothCurveKnots(controls[0].let { InkPoint(it.x * pageSize.width, it.y * pageSize.height) },
            controls[1].let { InkPoint(it.x * pageSize.width, it.y * pageSize.height) }, detail)
        result += ShapeHandle(turn(controlPoint(knots[1], pageSize), pageSize = pageSize), -1)
    }
    if (kind in setOf(ShapeKind.SINE, ShapeKind.COSINE)) {
        val a = controls[0]; val b = controls[1]
        val waves = waveCount(corners)
        val x = if (kind == ShapeKind.SINE) 0.25f / waves else 0f
        result += ShapeHandle(turn(InkPoint(min(a.x, b.x) + abs(b.x - a.x) * x,
            min(a.y, b.y) + abs(b.y - a.y) * (0.5f - detail)),pageSize = pageSize), -1)
        // Wave handle at the end of the first wave: drag it sideways for more or fewer waves.
        result += ShapeHandle(turn(InkPoint(min(a.x, b.x) + abs(b.x - a.x) / waves,
            (a.y + b.y) / 2),pageSize = pageSize), -2)
    }
    return result
}

/**
 * How far inside the corner the rounding handle sits: a little way in for sharp corners (so it is
 * not on top of the corner handle), then out to the middle for fully rounded ones. Its inverse is
 * used when the handle moves, so touching it changes nothing.
 */
private fun roundingHandleInset(rounding: Float, half: Float): Float {
    val base = min(half * 0.5f, 14f)
    return base + rounding.coerceIn(0f, 1f) * (half - base)
}

/** Corner [i]'s radius as shown, counting an older rectangle's rounding. */
private fun ShapeSpec.shownRoundingAt(i: Int): Float = cornerRounds.getOrNull(i) ?: shownRounding

/** Moving a vertex makes a polygon; frame handles retain a shape's mathematical definition. */
fun ShapeSpec.moveHandle(index: Int, target: InkPoint, width: Float, pageSize: PageSize = PageSize(),
    keepAspect: Boolean = false): ShapeSpec {
    val p = target.copy(x = target.x.coerceIn(0f, 1f), y = target.y.coerceIn(0f, 1f))
    if (index == ARC_ANGLE_HANDLE && kind in setOf(ShapeKind.ARC, ShapeKind.OPEN_ARC)) {
        val local = turn(p, -rotation, pageSize)
        val a = controls[0]; val b = controls[1]
        val rx = abs(b.x - a.x) / 2; val ry = abs(b.y - a.y) / 2
        if (rx < 1e-5f || ry < 1e-5f) return this
        val x = (local.x - (a.x + b.x) / 2) / rx
        val y = (local.y - (a.y + b.y) / 2) / ry
        if (hypot(x, y) < 1e-5f) return this
        val angle = atan2(y, x) / (2 * PI).toFloat()
        val sweep = if (angle < 0f) angle + 1f else angle
        return copy(detail = if (sweep < 0.001f && detail > 0.5f) 1f else sweep.coerceAtLeast(MIN_ARC_SWEEP))
    }
    if (index == ANCHOR_HANDLE && kind in ANCHOR_SHAPES) {
        val local = turn(p, -rotation, pageSize)
        val a = controls[0]; val b = controls[1]
        val w = abs(b.x - a.x); val h = abs(b.y - a.y)
        if (w < 1e-5f || h < 1e-5f) return this
        val fx = (local.x - min(a.x, b.x)) / w; val fy = (local.y - min(a.y, b.y)) / h
        return copy(detail = when (kind) {
            ShapeKind.TRIANGLE -> fx.coerceIn(0f, 1f)
            ShapeKind.CYLINDER -> (fy / 2 / 0.24f).coerceIn(0.05f, 1f)
            ShapeKind.TRAPEZOID -> (fx * 2).coerceIn(0f, 0.98f)
            else -> (fx * 2).coerceIn(0f, 1f)
        })
    }
    if ((index == ROUNDING_HANDLE || index <= CORNER_ROUND_HANDLE) && kind.roundable) {
        val corners = sharpCorners(width, pageSize)
        if (corners.size < 3) return this
        val center = InkPoint(corners.map { it.x }.average().toFloat(), corners.map { it.y }.average().toFloat())
        // A rectangle's older rounding setting gives way to the corner radius.
        val base = if (kind == ShapeKind.RECTANGLE) copy(corners = 5) else this
        if (index == ROUNDING_HANDLE) return base.copy(rounding = roundingFromHandle(p, corners[0], center, pageSize), cornerRounds = emptyList())
        val i = CORNER_ROUND_HANDLE - index
        if (i !in corners.indices) return this
        val list = MutableList(corners.size) { shownRoundingAt(it) }
        list[i] = roundingFromHandle(p, corners[i], center, pageSize)
        return base.copy(rounding = if (cornerRounds.isEmpty()) shownRounding else rounding, cornerRounds = list)
    }
    if (index in EDGE_HANDLE until EDGE_HANDLE + 4 && !kind.editsPoints) {
        val local = turn(p, -rotation, pageSize)
        val a = controls[0]; val b = controls[1]
        var l = min(a.x, b.x); var r = max(a.x, b.x); var t = min(a.y, b.y); var bt = max(a.y, b.y)
        val minimum = 0.01f
        when (index - EDGE_HANDLE) {
            0 -> t = local.y.coerceAtMost(bt - minimum)
            1 -> r = local.x.coerceAtLeast(l + minimum)
            2 -> bt = local.y.coerceAtLeast(t + minimum)
            else -> l = local.x.coerceAtMost(r - minimum)
        }
        return copy(controls = listOf(InkPoint(l, t), InkPoint(r, bt)).map {
            InkPoint(it.x.coerceIn(CONTROL_MIN, CONTROL_MAX), it.y.coerceIn(CONTROL_MIN, CONTROL_MAX)) })
    }
    if (index == -3 && kind == ShapeKind.RECTANGLE) {
        val local = turn(p, -rotation,pageSize)
        val a = controls[0]; val b = controls[1]
        val half = min(abs(b.x - a.x) * pageSize.width, abs(b.y - a.y) * pageSize.height) / 2
        if (half < 1e-3f) return this
        val inset = ((local.x - min(a.x, b.x)) * pageSize.width + (local.y - min(a.y, b.y)) * pageSize.height) / 2
        val base = roundingHandleInset(0f, half)
        return copy(corners = cornersForRounding(((inset - base) / (half - base)).coerceIn(0f, 1f)))
    }
    if (index == -2 && (kind == ShapeKind.SINE || kind == ShapeKind.COSINE)) {
        val local = turn(p, -rotation,pageSize)
        val a = controls[0]; val b = controls[1]
        val w = abs(b.x - a.x)
        val along = local.x - min(a.x, b.x)
        if (w < 1e-5f || along <= 1e-5f) return copy(corners = cornersForWaves(8))
        return copy(corners = cornersForWaves(kotlin.math.round(w / along).toInt()))
    }
    if ((index == ARROW_HEAD_HANDLE || index == ARROW_SHAFT_HANDLE) && kind == ShapeKind.BLOCK_ARROW) {
        val local = turn(p, -rotation,pageSize)
        val a = controls[0]; val b = controls[1]
        val w = abs(b.x - a.x); val h = abs(b.y - a.y)
        if (w < 1e-5f || h < 1e-5f) return this
        return if (index == ARROW_HEAD_HANDLE) copy(detail = ((local.x - min(a.x, b.x)) / w).coerceIn(0f, 0.95f))
        else copy(corners = cornersForShaft((0.5f - (local.y - min(a.y, b.y)) / h).coerceIn(0.03f, 0.5f)))
    }
    if (index == STAR_POINTS_HANDLE && kind == ShapeKind.STAR) {
        // The tip after the top one sits 360/n degrees round from the top.
        val local = turn(p, -rotation,pageSize)
        val a = controls[0]; val b = controls[1]
        val w = abs(b.x - a.x); val h = abs(b.y - a.y)
        if (w < 1e-5f || h < 1e-5f) return this
        val x = (local.x - (a.x + b.x) / 2) * 2 / w
        val y = (local.y - (a.y + b.y) / 2) * 2 / h
        val fromTop = abs(Math.toDegrees(atan2(x.toDouble(), (-y).toDouble())))
        return copy(corners = if (fromTop < 1.0) MAX_STAR_POINTS else (360.0 / fromTop).roundToInt().coerceIn(3, MAX_STAR_POINTS))
    }
    if (index == -1) {
        val local = turn(p, -rotation,pageSize)
        val a = controls[0]; val b = controls[1]
        if (kind == ShapeKind.CURVE) {
            val dx = (b.x-a.x)*pageSize.width; val dy = (b.y-a.y)*pageSize.height
            val length = kotlin.math.hypot(dx,dy)
            if (length < MIN_SHAPE_SIZE) return this
            val x = (local.x-a.x)*pageSize.width-dx/3f
            val y = (local.y-a.y)*pageSize.height-dy/3f
            return copy(detail = ((x*dy-y*dx)/length/(2f*min(length/6f,400f))).coerceIn(0f,1f))
        }
        val w = abs(b.x - a.x); val h = abs(b.y - a.y)
        if (w < 1e-5f || h < 1e-5f) return this
        if (kind == ShapeKind.STAR) {
            // The handle is the inner corner after the top point (as in Notewise): its distance
            // from the centre sets how deep the points are, its angle from the top how many there are.
            val x = (local.x - (a.x + b.x) / 2) * 2 / w
            val y = (local.y - (a.y + b.y) / 2) * 2 / h
            // Only the depth: the number of points has its own handle at the next tip.
            return copy(detail = ((sqrt(x * x + y * y) - 0.15f) / 0.7f).coerceIn(0f, 1f))
        }
        val next = 0.5f - (local.y - min(a.y, b.y)) / h
        return copy(detail = next.coerceIn(0f, 1f))
    }
    if (kind == ShapeKind.BEZIER || kind == ShapeKind.FREE_CURVE) {
        if (index !in controls.indices) return this
        return copy(controls = controls.mapIndexed { i, old -> if (i == index) p else old })
    }
    if (kind == ShapeKind.POLYGON) {
        val vertices = sharpCorners(width, pageSize).toMutableList()
        if (index !in vertices.indices) return this
        vertices[index] = p
        return copy(controls = vertices)
    }
    // A frame corner (or a line's end) moves; the opposite corner (or end) stays where it is.
    val fixed = if (usesFrame()) frameCorners(pageSize).getOrNull((index + 2) % 4)?.takeIf { index in 0..3 } ?: return this
        else if (index in 0..1) turn(controls[1 - index],pageSize = pageSize) else return this
    val cx = (fixed.x + p.x) * pageSize.width / 2
    val cy = (fixed.y + p.y) * pageSize.height / 2
    fun local(world: InkPoint): InkPoint {
        val x = world.x * pageSize.width - cx; val y = world.y * pageSize.height - cy
        return controlPoint(InkPoint(cx + x * cos(rotation) + y * sin(rotation),
            cy - x * sin(rotation) + y * cos(rotation)),pageSize)
    }
    if (usesFrame()) {
        var m = local(p); val f = local(fixed)
        if (keepAspect) {
            // "Keep aspect ratio": the corner follows the finger along the frame's own proportions.
            val a = controls[0]; val b = controls[1]
            val w = abs(b.x - a.x) * pageSize.width; val h = abs(b.y - a.y) * pageSize.height
            if (w > 1e-3f && h > 1e-3f) {
                val sx = abs(m.x - f.x) * pageSize.width / w; val sy = abs(m.y - f.y) * pageSize.height / h
                val scale = max(sx, sy)
                m = InkPoint(f.x + (if (m.x >= f.x) 1 else -1) * w * scale / pageSize.width,
                    f.y + (if (m.y >= f.y) 1 else -1) * h * scale / pageSize.height)
                    .let { InkPoint(it.x.coerceIn(CONTROL_MIN, CONTROL_MAX), it.y.coerceIn(CONTROL_MIN, CONTROL_MAX)) }
            }
        }
        return copy(controls = listOf(InkPoint(min(m.x, f.x), min(m.y, f.y)), InkPoint(max(m.x, f.x), max(m.y, f.y))))
    }
    val next = controls.toMutableList()
    next[index] = local(p); next[1 - index] = local(fixed)
    return copy(controls = next)
}

data class ShapeStyle(val border: Int = 0xFF2456D9.toInt(), val width: Float = 4f,
    val line: ShapeLineStyle = ShapeLineStyle.SOLID, val fill: Int? = null,
    val startHead: LineHead = LineHead.DEFAULT, val endHead: LineHead = LineHead.DEFAULT,
    val squareCaps: Boolean = false, val show3dLines: Boolean = true) {
    fun apply(ink: Ink, pageSize: PageSize = PageSize()): Ink {
        val filled = fill != null && (ink.shape?.kind?.canFill ?: (ink.tool == InkTool.FILLED_SHAPE))
        val spec = ink.shape?.copy(startHead = startHead, endHead = endHead, squareCaps = squareCaps, show3dLines = show3dLines)
        return ink.copy(shape = spec, color = border, width = width, lineStyle = line, fillColor = if (filled) fill else null,
            tool = if (ink.isBrushShape) InkTool.PEN else if (filled) InkTool.FILLED_SHAPE else InkTool.SHAPE)
            .let { if (spec != null) it.withShapeOutline(spec, pageSize) else it }
    }
    companion object {
        fun from(ink: Ink) = ShapeStyle(ink.color, ink.width, ink.lineStyle,
            if (ink.isBrushShape) ink.fillColor else if (ink.tool == InkTool.FILLED_SHAPE) ink.fillColor ?: ((ink.color and 0xFFFFFF) or (56 shl 24)) else null,
            ink.shape?.startHead ?: LineHead.DEFAULT, ink.shape?.endHead ?: LineHead.DEFAULT,
            ink.shape?.squareCaps ?: false, ink.shape?.show3dLines ?: true)
    }
}
