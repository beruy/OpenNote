package com.opennote.app

import kotlin.math.hypot

/** Physical stroke intervals, matching Notewise's gqg.b / z4b line styles. */
fun shapeLineIntervals(style: ShapeLineStyle, width: Float): FloatArray? {
    val w = if (width.isFinite()) width.coerceAtLeast(.1f) else .1f
    return when (style) {
        ShapeLineStyle.SOLID -> null
        ShapeLineStyle.DOTTED -> floatArrayOf(.1f, 2f * w - .1f)
        ShapeLineStyle.DASHED -> floatArrayOf(4f * w, 2f * w)
        ShapeLineStyle.SHORT_DASH -> floatArrayOf(2f * w, 4f * w)
        ShapeLineStyle.DASH_DOT -> floatArrayOf(.1f, 2f * w, 4f * w - .1f, 2f * w)
        ShapeLineStyle.MIXED_DASH -> floatArrayOf(2f * w, 2f * w, 6f * w, 2f * w)
    }
}

data class ShapeDashRun(val points: List<InkPoint>, val dot: Boolean)

/**
 * Cut the centreline before stroking it. Wide, densely sampled shape outlines must not
 * depend on a GPU dash-path effect. Phase carries across vertices, restarting at contours.
 */
fun shapeDashRuns(ink: Ink, page: PageSize): List<ShapeDashRun> {
    val intervals = shapeLineIntervals(ink.lineStyle, ink.width) ?: return listOf(ShapeDashRun(ink.points, false))
    val result = mutableListOf<ShapeDashRun>()
    var run = mutableListOf<InkPoint>()
    var phase = 0; var remaining = intervals[0]
    fun flush() {
        if (run.isNotEmpty()) result += ShapeDashRun(run.toList(),
            ink.lineStyle == ShapeLineStyle.DOTTED || (ink.lineStyle == ShapeLineStyle.DASH_DOT && phase == 0))
        run = mutableListOf()
    }
    ink.points.forEachIndexed { index, b ->
        if (ink.startsContour(index)) {
            flush(); phase = 0; remaining = intervals[0]
            return@forEachIndexed
        }
        val a = ink.points[index - 1]
        val length = hypot((b.x - a.x) * page.width, (b.y - a.y) * page.height)
        if (!length.isFinite() || length < .00001f) return@forEachIndexed
        fun at(distance: Float): InkPoint {
            val t = (distance / length).coerceIn(0f, 1f)
            return InkPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
        }
        var traversed = 0f
        while (traversed < length - .00001f) {
            val step = minOf(remaining, length - traversed)
            if (phase % 2 == 0) {
                if (run.isEmpty()) run += at(traversed)
                run += at(traversed + step)
            }
            traversed += step; remaining -= step
            if (remaining < .00001f) {
                if (phase % 2 == 0) flush()
                phase = (phase + 1) % intervals.size; remaining = intervals[phase]
            }
        }
    }
    flush()
    return result
}
