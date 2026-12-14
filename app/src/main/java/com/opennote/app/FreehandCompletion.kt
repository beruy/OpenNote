package com.opennote.app

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** One completion path for a deliberate hold and optional recognition on pen lift. */
internal fun completePenShape(ink: Ink, pageSize: PageSize, snap: SnapOptions, held: Boolean): Ink? {
    if (ink.tool != InkTool.PEN || ink.shape != null || ink.locked) return null
    val minimum = if (held) MIN_RECOGNIZED_SIZE else AUTO_SHAPE_MIN_SIZE
    recognizeShapeSpec(ink.points, minimum, snap, pageSize, lenient = held)?.let { spec ->
        return ink.copy(tool = if (ink.penStyle.isBrush) InkTool.PEN else InkTool.SHAPE).withShapeOutline(spec, pageSize)
    }
    val arrow = curvedArrow(ink.points, pageSize)
    val cleaned = arrow?.dropLast(3) ?: smoothCurve(ink.points, pageSize, minimum) ?: return null
    if (cleaned.size < 3) return null
    val page = cleaned.map { InkPoint(it.x * pageSize.width, it.y * pageSize.height) }
    val diagonal = hypot(page.maxOf { it.x } - page.minOf { it.x }, page.maxOf { it.y } - page.minOf { it.y })
    val length = page.zipWithNext().sumOf { (a, b) -> hypot((b.x-a.x).toDouble(), (b.y-a.y).toDouble()) }.toFloat()
    val gap = hypot(page.last().x-page.first().x, page.last().y-page.first().y)
    // Failed closed loops stay ink rather than being silently replaced by a curve.
    if (diagonal < minimum || gap < length * .12f) return null
    if (!held && arrow == null) {
        val bends = simplifyCurve(page, 3f)
        if (bends.windowed(3).any { (a,b,c) ->
            abs(Math.toDegrees(atan2(((b.x-a.x)*(c.y-b.y)-(b.y-a.y)*(c.x-b.x)).toDouble(),
                ((b.x-a.x)*(c.x-b.x)+(b.y-a.y)*(c.y-b.y)).toDouble()))) > 75.0
        }) return null
    }
    var tolerance = 1.5f
    var knots = simplifyCurve(page, tolerance)
    while (knots.size > 48) { tolerance *= 1.25f; knots = simplifyCurve(page, tolerance) }
    if (knots.size < 3) return null
    val spec = ShapeSpec(ShapeKind.FREE_CURVE, knots.map(pageSize::control),
        endHead = if (arrow != null) LineHead.ARROW else LineHead.DEFAULT)
    return ink.copy(tool = if (ink.penStyle.isBrush) InkTool.PEN else InkTool.SHAPE).withShapeOutline(spec, pageSize)
        .withCurvePressureFrom(ink, pageSize)
}

/** A held highlighter stroke keeps the highlighter renderer and its selected opacity. */
internal fun completeHighlighterShape(ink: Ink, pageSize: PageSize, snap: SnapOptions): Ink? {
    val shape = recognizeShapeSpec(ink.points, snap = snap, pageSize = pageSize, lenient = true)
    if (shape != null && shape.kind != ShapeKind.LINE) {
        return ink.copy(points = shape.outline(ink.width, pageSize), shape = shape)
    }
    val start = ink.points.first()
    val end = ink.points.last()
    val length = hypot((end.x - start.x) * pageSize.width, (end.y - start.y) * pageSize.height)
    return if (length >= MIN_RECOGNIZED_SIZE) ink.copy(points = listOf(start, end)) else null
}

/** Editable geometry retains the stylus pressure profile. */
internal fun Ink.withCurvePressureFrom(source: Ink, pageSize: PageSize): Ink {
    if (isBrushShape || shape?.kind != ShapeKind.FREE_CURVE || points.isEmpty() || source.points.size < 2) return this
    return copy(points = withCurvePressure(points.map { InkPoint(it.x * pageSize.width, it.y * pageSize.height) }, source.points, pageSize))
}
