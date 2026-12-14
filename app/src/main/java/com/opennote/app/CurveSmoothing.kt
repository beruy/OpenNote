package com.opennote.app

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max

/** Default minimum path length in page units for standalone curve cleanup. */
const val SMOOTH_CURVE_MIN_LENGTH = 120f
/** Beyond this many degrees of turning, only an open stroke with alternating bends is smoothed. */
const val SMOOTH_CURVE_MAX_TURN = 450.0
private const val WAVE_MAX_SHIFT = 4f // Page units. Keep the peaks close to the original ink.
private const val WAVE_MIN_BEND_SPACING = 16f // Separate adjacent peaks from tight handwriting turns.

/**
 * Turns a shaky freehand curve into a smooth one (Notewise's "convert drawing" for curves such as
 * a hyperbola branch): the stroke is evened out, simplified to its main bends and redrawn through
 * them as a spline. Long waves are smoothed locally to keep their peaks and troughs.
 * Returns null for short strokes and writing-like strokes.
 * Works in page units, so the result does not depend on the page's proportions.
 */
fun smoothCurve(points: List<InkPoint>, pageSize: PageSize, minimumLength: Float = SMOOTH_CURVE_MIN_LENGTH): List<InkPoint>? {
    if (points.size < 4) return null
    val page = points.map { InkPoint(it.x * pageSize.width, it.y * pageSize.height) }
    val segments = page.zipWithNext { a, b -> hypot(b.x - a.x, b.y - a.y) }
    val length = segments.sum()
    if (length < minimumLength || segments.count { it >= 1f } < 3) return null
    // Even spacing, then a few passes of averaging with both ends held in place.
    val count = (length / 6f).toInt().coerceIn(24, 400)
    val drawn = resample(page, count)
    val bends = simplify(drawn, max(2f, length * 0.01f))
    val wave = hasAlternatingBends(bends)
    if (!wave && totalTurn(bends) > SMOOTH_CURVE_MAX_TURN) return null
    var even = drawn
    val window = if (wave) 2 else max(2, (count * 0.04f).toInt())
    repeat(3) {
        even = List(even.size) { i ->
            if (i == 0 || i == even.lastIndex) even[i] else {
                val r = minOf(window, i, even.lastIndex - i)
                var x = 0f; var y = 0f
                for (j in i - r..i + r) { x += even[j].x; y += even[j].y }
                InkPoint(x / (2 * r + 1), y / (2 * r + 1))
            }
        }
    }
    if (wave) {
        // A wide window or an interpolating spline can flatten or overshoot tight bends.
        val cleaned = even.zip(drawn) { smooth, original ->
            val dx = smooth.x - original.x
            val dy = smooth.y - original.y
            val distance = hypot(dx, dy)
            if (distance <= WAVE_MAX_SHIFT) smooth else {
                val fraction = WAVE_MAX_SHIFT / distance
                InkPoint(original.x + dx * fraction, original.y + dy * fraction)
            }
        }
        return withCurvePressure(cleaned, points, pageSize)
    }
    // Smoothing may only remove a shaky hand, not real detail such as letters or corners.
    val moved = even.indices.maxOf { hypot(even[it].x - drawn[it].x, even[it].y - drawn[it].y) }
    if (moved > max(6f, length * 0.025f)) return null
    val key = simplify(even, max(2f, length * 0.006f))
    if (totalTurn(key) > SMOOTH_CURVE_MAX_TURN) return null
    return withCurvePressure(catmullRom(key, 10), points, pageSize)
}

private fun resample(points: List<InkPoint>, count: Int): List<InkPoint> {
    val lengths = FloatArray(points.size)
    for (i in 1 until points.size) lengths[i] = lengths[i - 1] + hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
    val total = lengths.last()
    var j = 1
    return List(count) { k ->
        val target = total * k / (count - 1)
        while (j < points.lastIndex && lengths[j] < target) j++
        val span = lengths[j] - lengths[j - 1]
        val t = if (span <= 0f) 0f else ((target - lengths[j - 1]) / span).coerceIn(0f, 1f)
        InkPoint(points[j - 1].x + (points[j].x - points[j - 1].x) * t, points[j - 1].y + (points[j].y - points[j - 1].y) * t)
    }
}

/** Ramer–Douglas–Peucker: keeps the points that matter for the outline within [tolerance]. */
internal fun simplifyCurve(points: List<InkPoint>, tolerance: Float): List<InkPoint> = simplify(points, tolerance)

private fun simplify(points: List<InkPoint>, tolerance: Float): List<InkPoint> {
    if (points.size < 3) return points
    val a = points.first(); val b = points.last()
    val dx = b.x - a.x; val dy = b.y - a.y
    val norm = hypot(dx, dy)
    var worst = 0f; var index = 0
    for (i in 1 until points.lastIndex) {
        val p = points[i]
        val d = if (norm < 1e-4f) hypot(p.x - a.x, p.y - a.y) else abs(dy * p.x - dx * p.y + b.x * a.y - b.y * a.x) / norm
        if (d > worst) { worst = d; index = i }
    }
    if (worst <= tolerance) return listOf(a, b)
    return simplify(points.subList(0, index + 1), tolerance).dropLast(1) + simplify(points.subList(index, points.size), tolerance)
}

private fun signedTurn(a: InkPoint, b: InkPoint, c: InkPoint): Double {
    val dx = (b.x - a.x).toDouble()
    val dy = (b.y - a.y).toDouble()
    val nextX = (c.x - b.x).toDouble()
    val nextY = (c.y - b.y).toDouble()
    return Math.toDegrees(atan2(dx * nextY - dy * nextX, dx * nextX + dy * nextY))
}

private fun totalTurn(points: List<InkPoint>): Double =
    points.windowed(3).sumOf { (a, b, c) -> abs(signedTurn(a, b, c)) }

/** A wave keeps moving along its overall axis as it bends from one side to the other. */
private fun hasAlternatingBends(points: List<InkPoint>): Boolean {
    val start = points.first()
    val end = points.last()
    val axisX = end.x - start.x
    val axisY = end.y - start.y
    val span = hypot(axisX, axisY)
    if (span < MIN_RECOGNIZED_SIZE) return false

    fun across(point: InkPoint) = ((point.y - start.y) * axisX - (point.x - start.x) * axisY) / span
    var previousTurn = 0f
    var previousBend = Float.NEGATIVE_INFINITY
    var bends = 0
    for ((before, point, after) in points.windowed(3)) {
        val offset = across(point)
        val turn = offset - across(before)
        val departure = offset - across(after)
        if (turn * departure <= 0f || minOf(abs(turn), abs(departure)) < 2 * WAVE_MAX_SHIFT) continue
        val along = ((point.x - start.x) * axisX + (point.y - start.y) * axisY) / span
        if (along !in 0f..span || along - previousBend < WAVE_MIN_BEND_SPACING || turn * previousTurn > 0f) return false
        previousBend = along
        previousTurn = turn
        bends++
    }
    return bends >= 3
}

/** A Catmull–Rom spline through [points], [steps] samples per segment, ending exactly at the last point. */
internal fun catmullRom(points: List<InkPoint>, steps: Int): List<InkPoint> {
    if (points.size < 3) return points
    val result = mutableListOf<InkPoint>()
    for (i in 0 until points.lastIndex) {
        val p0 = points[maxOf(i - 1, 0)]; val p1 = points[i]; val p2 = points[i + 1]; val p3 = points[minOf(i + 2, points.lastIndex)]
        for (s in 0 until steps) {
            val t = s.toFloat() / steps; val t2 = t * t; val t3 = t2 * t
            fun axis(a: Float, b: Float, c: Float, d: Float) = 0.5f * (2 * b + (-a + c) * t + (2 * a - 5 * b + 4 * c - d) * t2 + (-a + 3 * b - 3 * c + d) * t3)
            result += InkPoint(axis(p0.x, p1.x, p2.x, p3.x), axis(p0.y, p1.y, p2.y, p3.y))
        }
    }
    result += points.last()
    return result
}

/**
 * A hand-drawn arrow with a curved shaft, drawn in one stroke (shaft, then the head). Held still,
 * it becomes a smooth curve with a clean, even head that follows the curve's direction at the
 * tip. Straight arrows are left to shape recognition. Returns null for anything else.
 */
fun curvedArrow(points: List<InkPoint>, pageSize: PageSize): List<InkPoint>? {
    if (points.size < 10) return null
    val page = points.map { InkPoint(it.x * pageSize.width, it.y * pageSize.height) }
    val length = page.zipWithNext().sumOf { (a, b) -> hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()) }.toFloat()
    if (length < SMOOTH_CURVE_MIN_LENGTH) return null
    val count = (length / 4f).toInt().coerceIn(40, 600)
    val even = resample(page, count)
    // The tip: the first sharp turn back after most of the length has been drawn.
    val reach = max(2, count / 40)
    fun direction(from: Int, to: Int) = atan2((even[to].y - even[from].y).toDouble(), (even[to].x - even[from].x).toDouble())
    val tip = (count / 2 until count - reach).firstOrNull { k ->
        var turn = Math.toDegrees(direction(k, k + reach) - direction(k - reach, k))
        while (turn > 180) turn -= 360
        while (turn < -180) turn += 360
        abs(turn) > 120.0
    } ?: return null
    val shaft = even.subList(0, tip + 1)
    val head = even.subList(tip, count)
    val shaftLength = shaft.zipWithNext().sumOf { (a, b) -> hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()) }.toFloat()
    val tipPoint = even[tip]
    val farthest = head.maxOf { hypot(it.x - tipPoint.x, it.y - tipPoint.y) }
    if (farthest < 0.06f * shaftLength || farthest > 0.45f * shaftLength) return null
    // Direction of travel at the tip, taken over the last tenth of the shaft.
    val back = shaft[max(0, shaft.lastIndex - max(2, shaft.size / 10))]
    val dx = tipPoint.x - back.x; val dy = tipPoint.y - back.y
    val norm = hypot(dx, dy).takeIf { it > 1e-3f } ?: return null
    val ux = dx / norm; val uy = dy / norm
    // The head must point back along the shaft, not onward or off to one side only.
    val behind = head.filter { hypot(it.x - tipPoint.x, it.y - tipPoint.y) > 0.5f * farthest }
    if (behind.isEmpty() || behind.any { (it.x - tipPoint.x) * ux + (it.y - tipPoint.y) * uy > 0.1f * farthest }) return null
    val sides = behind.map { (it.x - tipPoint.x) * -uy + (it.y - tipPoint.y) * ux }
    if (sides.none { it > 0.15f * farthest } || sides.none { it < -0.15f * farthest }) return null
    // A smooth shaft (ends held in place), then the two wings at an even angle.
    var smooth = shaft.toList()
    val window = max(2, (smooth.size * 0.05f).toInt())
    repeat(3) {
        smooth = List(smooth.size) { i ->
            if (i == 0 || i == smooth.lastIndex) smooth[i] else {
                val r = minOf(window, i, smooth.lastIndex - i)
                var x = 0f; var y = 0f
                for (j in i - r..i + r) { x += smooth[j].x; y += smooth[j].y }
                InkPoint(x / (2 * r + 1), y / (2 * r + 1))
            }
        }
    }
    val wing = farthest.coerceIn(0.08f * shaftLength, 0.3f * shaftLength)
    val angle = Math.toRadians(28.0)
    fun wingPoint(sign: Int) = InkPoint(
        tipPoint.x + wing * (-ux * kotlin.math.cos(angle) - sign * -uy * kotlin.math.sin(angle)).toFloat(),
        tipPoint.y + wing * (-uy * kotlin.math.cos(angle) - sign * ux * kotlin.math.sin(angle)).toFloat())
    return withCurvePressure(simplify(smooth, max(1f, length * 0.002f)) + wingPoint(1) + tipPoint + wingPoint(-1),
        points, pageSize)
}

/** Transfer the pressure profile by travelled distance, not by the number of stylus events.
 * Stationary hold events have zero distance and cannot flatten the whole brush stroke.
 * Both paths are measured in physical page units, including on landscape/custom paper.
 */
internal fun withCurvePressure(outline: List<InkPoint>, source: List<InkPoint>, pageSize: PageSize): List<InkPoint> {
    fun distances(points: List<InkPoint>, sx: Float, sy: Float): FloatArray {
        val along = FloatArray(points.size)
        for (i in 1 until points.size) along[i] = along[i-1] +
            hypot((points[i].x-points[i-1].x)*sx, (points[i].y-points[i-1].y)*sy)
        return along
    }
    val original = distances(source, pageSize.width, pageSize.height)
    val cleaned = distances(outline, 1f, 1f)
    var segment = 1
    return outline.mapIndexed { i, point ->
        val target = if(cleaned.last()>0f) cleaned[i]/cleaned.last()*original.last() else 0f
        while(segment<source.lastIndex && original[segment]<target) segment++
        val span = original[segment]-original[segment-1]
        val t = if(span>0f) ((target-original[segment-1])/span).coerceIn(0f,1f) else 0f
        val pressure = when(i) {
            0 -> source.first().pressure
            outline.lastIndex -> source.last().pressure
            else -> source[segment-1].pressure + (source[segment].pressure-source[segment-1].pressure)*t
        }
        InkPoint((point.x/pageSize.width).coerceIn(0f,1f), (point.y/pageSize.height).coerceIn(0f,1f), pressure)
    }
}
