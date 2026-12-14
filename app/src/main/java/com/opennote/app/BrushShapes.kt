package com.opennote.app

import kotlin.math.ceil
import kotlin.math.hypot

internal val Ink.isBrushShape: Boolean get() = tool == InkTool.PEN && penStyle.isBrush && shape != null
internal val Ink.hasSharpShapeOutline: Boolean get() = shape?.kind?.let {
    it != ShapeKind.FREE_CURVE && it != ShapeKind.BEZIER
} == true

/** One regeneration path for recognition, handle previews, formatting and transformations. */
internal fun Ink.withShapeOutline(spec: ShapeSpec, page: PageSize): Ink {
    val outlined = copy(shape = spec, points = spec.outline(width, page))
    return if (outlined.isBrushShape) outlined.copy(points = brushShapePoints(outlined, page))
        else outlined.withCurvePressureFrom(this, page)
}

/** Preserve every vertex, including sharp corners; inserted samples use full brush pressure. */
private fun brushShapePoints(ink: Ink, page: PageSize): List<InkPoint> {
    val points = ink.points
    // These two branches have an index-based contour boundary. Their existing samples and the
    // arc-length stamp sampler keep them separate without adding metadata to saved notes.
    if (points.size < 2 || ink.shape?.kind == ShapeKind.RECIPROCAL) return points.map { it.copy(pressure = 1f) }
    val spec = requireNotNull(ink.shape)
    // Heads retain their fixed point counts for startsContour. Decorative brushes sample each
    // head by physical arc length at render time; the densely sampled shaft keeps its corners.
    val heads = if (spec.customHeads) lineHeadPointCount(spec.effectiveStartHead) + lineHeadPointCount(spec.effectiveEndHead) else 0
    val body = points.take(points.size - heads)
    val lengths = body.zipWithNext { a, b -> hypot((b.x - a.x) * page.width, (b.y - a.y) * page.height) }
    // Bound pathological frames while leaving ordinary shapes at <= half a brush width.
    val budget = (20000 - points.size).coerceAtLeast(1)
    val step = maxOf(ink.width * .5f, .05f, lengths.sum() / budget)
    val result = ArrayList<InkPoint>()
    body.firstOrNull()?.let { result += it.copy(pressure = 1f) }
    for (i in lengths.indices) {
        val a = body[i]; val b = body[i + 1]
        val count = ceil(lengths[i] / step).toInt().coerceAtLeast(1)
        for (j in 1..count) {
            val t = j.toFloat() / count
            result += if (j == count) b.copy(pressure = 1f)
                else InkPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
        }
    }
    result += points.takeLast(heads).map { it.copy(pressure = 1f) }
    return result
}

/** Separate pen fragments before stamping or drawing ribbons, so no contour gets bridged. */
internal fun Ink.penShapeContours(): List<List<InkPoint>> {
    val result = mutableListOf<MutableList<InkPoint>>()
    points.forEachIndexed { index, point ->
        if (startsContour(index)) result += mutableListOf<InkPoint>()
        result.last() += point
    }
    return result
}
