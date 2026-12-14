package com.opennote.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin

/** Strokes whose bounding-box diagonal is smaller than this (page units) are never recognized. */
const val MIN_RECOGNIZED_SIZE = 20f
/**
 * Auto shapes looks at every pen stroke, so it ignores anything of handwriting size (letters,
 * digits, minus signs, small loops). Hold to shape is a deliberate gesture and uses [MIN_RECOGNIZED_SIZE].
 */
const val AUTO_SHAPE_MIN_SIZE = 80f
private const val SNAP_ANGLE_STEP = PI / 12          // 15 degrees
private const val SNAP_ANGLE_TOLERANCE = PI / 36     // 5 degrees
private const val SQUARE_TOLERANCE = 0.1f            // sides within 10% become equal
private const val ELLIPSE_MAX_ERROR = 0.09           // mean relative distance from the fitted ellipse
private const val STRAIGHT_RATIO = 0.92f             // endpoint distance / drawn length for a line
private const val LINE_MAX_DEVIATION = 0.06f         // RMS distance from the chord / chord length for a line
private const val CLOSED_RATIO = 0.25f               // endpoint gap / drawn length for a closed shape
private const val CORNER_MIN_TURN = 30.0             // degrees; gentler bends are not corners
private const val AXIS_TOLERANCE = 15.0              // degrees from horizontal/vertical
/** Long strokes are thinned to this many points first, so recognition stays fast on the UI thread. */
const val MAX_RECOGNITION_POINTS = 256
private const val ELLIPSE_AXIS_SNAP = 8.0            // nearly upright ellipses are drawn upright
private const val RIGHT_ANGLE_TOLERANCE = 20.0       // degrees; quadrilaterals with such corners become rectangles

/**
 * Which kinds of snapping apply when shapes are drawn or recognized. [angle] locks lines to
 * 15-degree steps and straightens nearly upright ellipses and rectangles; [aspectRatio] turns
 * nearly equal sides into squares and circles.
 */
data class SnapOptions(val angle: Boolean = true, val aspectRatio: Boolean = true)

/**
 * Snaps the end point of a shape being dragged: lines and arrows lock to multiples of 15 degrees
 * when within 5 degrees, and boxes for rectangles, ellipses, and triangles become square when
 * their sides are within 10%. Points are in page units.
 */
fun snapShapeEnd(kind: ShapeKind, start: InkPoint, end: InkPoint, snap: SnapOptions = SnapOptions()): InkPoint {
    val dx = end.x - start.x
    val dy = end.y - start.y
    return when (kind) {
        ShapeKind.LINE, ShapeKind.ARROW, ShapeKind.VECTOR -> {
            if (!snap.angle) return end
            val length = hypot(dx, dy)
            if (length == 0f) return end
            val angle = atan2(dy, dx).toDouble()
            val snapped = round(angle / SNAP_ANGLE_STEP) * SNAP_ANGLE_STEP
            if (abs(angle - snapped) > SNAP_ANGLE_TOLERANCE) end
            else InkPoint(start.x + length * cos(snapped).toFloat(), start.y + length * sin(snapped).toFloat())
        }
        else -> {
            if (!snap.aspectRatio) return end
            val side = max(abs(dx), abs(dy))
            if (side == 0f || abs(abs(dx) - abs(dy)) > SQUARE_TOLERANCE * side) end
            else InkPoint(start.x + if (dx < 0) -side else side, start.y + if (dy < 0) -side else side)
        }
    }
}

/**
 * Recognizes a hand-drawn stroke (normalized page coordinates) as a straight line, ellipse or
 * circle, triangle, rectangle or square, or another clean quadrilateral, and returns its perfect
 * outline in normalized page coordinates. Large circular arcs are editable; small handwriting
 * and other open curves return null.
 */
fun recognizeShape(points: List<InkPoint>): List<InkPoint>? = recognizeShapeSpec(points)?.outline(0f)

/**
 * Like [recognizeShape], but returns the editable shape definition. Strokes whose bounding-box
 * diagonal is below [minSize] page units are left alone.
 *
 * [lenient] is used for the deliberate hold-to-shape gesture: hand-drawn stars with uneven arms,
 * shapes that are not quite closed, and hooks at the start or end of the stroke are still
 * completed. Auto shapes (every pen stroke) keeps the strict thresholds so handwriting survives.
 */
fun recognizeShapeSpec(
    points: List<InkPoint>,
    minSize: Float = MIN_RECOGNIZED_SIZE,
    snap: SnapOptions = SnapOptions(),
    pageSize: PageSize = PageSize(),
    lenient: Boolean = false,
): ShapeSpec? {
    if (points.size < 5) return null
    // Remove stationary events before thinning, so a long hold cannot erase the gesture.
    val moving = ArrayList<InkPoint>(minOf(points.size, MAX_RECOGNITION_POINTS))
    for (point in points) {
        val x = point.x * pageSize.width
        val y = point.y * pageSize.height
        val last = moving.lastOrNull()
        if (last == null || hypot(x - last.x, y - last.y) >= 1f) {
            moving.add(InkPoint(x, y))
        }
    }
    if (moving.size < 3) return null
    // Sample distance along the path, rather than event indices. Slow portions of a stroke
    // must not crowd out the rest of its geometry when the input is reduced.
    val page = if (moving.size <= MAX_RECOGNITION_POINTS) moving
        else recognitionSamples(moving, MAX_RECOGNITION_POINTS)
    val left = page.minOf { it.x }
    val right = page.maxOf { it.x }
    val top = page.minOf { it.y }
    val bottom = page.maxOf { it.y }
    val diagonal = hypot(right - left, bottom - top)
    if (diagonal < minSize) return null
    val length = page.zipWithNext { a, b -> hypot(b.x - a.x, b.y - a.y) }.sum()
    val first = page.first()
    val last = page.last()
    val gap = hypot(last.x - first.x, last.y - first.y)

    val arc = recognizeCircularArc(page, diagonal, snap, pageSize, lenient)
    if (gap > STRAIGHT_RATIO * length &&
        rmsDistanceToChord(page, first, last) <= (if (arc != null) 0.025f else LINE_MAX_DEVIATION) * gap) {
        // A shallow but clearly circular stroke (including a 30-degree arc) is not a line.
        return ShapeSpec(ShapeKind.LINE, listOf(pageSize.control(first), pageSize.control(snapShapeEnd(ShapeKind.LINE, first, last, snap))))
    }
    recognizeArrow(page, length, snap, pageSize)?.let { return it }

    // An open circle with a substantial missing sector must not be closed by the loop's
    // overshoot tolerance. Near-full circles never qualify as arcs and keep the closed path.
    if (arc == null) recognizeClosedShape(page, length, minSize, snap, pageSize, lenient)?.let { return it }
    return arc
}

private fun recognizeClosedShape(page: List<InkPoint>, length: Float, minSize: Float,
    snap: SnapOptions, pageSize: PageSize, lenient: Boolean): ShapeSpec? {
    // Close the loop where the start and end pass nearest to each other. This trims overshoot and
    // small hooks at either end, and completes shapes whose last edge stops a little short.
    val loop = closeLoop(page, length, if (lenient) LENIENT_CLOSED_RATIO else CLOSED_RATIO) ?: return null
    val loopLeft = loop.minOf { it.x }; val loopRight = loop.maxOf { it.x }
    val loopTop = loop.minOf { it.y }; val loopBottom = loop.maxOf { it.y }
    val loopDiagonal = hypot(loopRight - loopLeft, loopBottom - loopTop)
    if (loopDiagonal < minSize) return null

    val corners = polygonCorners(loop + loop.first(), loopDiagonal)
    // A pen star crosses itself five times; no other simple gesture does.
    val crossings = selfCrossings(simplify(loop + loop.first(), 0.03f * loopDiagonal))
    recognizeStar(corners, pageSize, lenient || crossings >= 3)?.let { return it }
    if (crossings >= 3 && lenient) starFromLoop(loop, pageSize)?.let { return it }
    // A crossing star is intentional; other crossed loops are ambiguous scribbles. Do not
    // silently turn them into an ellipse or a filled, self-intersecting polygon.
    if (crossings > 0) return null

    val ellipse = fitEllipse(loop, snap, pageSize, if (lenient) LENIENT_ELLIPSE_MAX_ERROR else ELLIPSE_MAX_ERROR)
    val polygonError = if (corners.size in 3..8) meanDistanceToPolygon(loop, corners) / (loopDiagonal / 2) else Float.MAX_VALUE
    val ellipseError = ellipse?.second ?: Double.MAX_VALUE
    // Sharp-cornered outlines that the polygon follows much more closely than any ellipse stay polygons.
    val preferPolygon = corners.size in 3..6 && polygonError < 0.6 * ellipseError && minCornerTurn(corners) >= 40.0
    if (ellipse != null && !preferPolygon) {
        recognizeHeart(loop, pageSize, lenient)?.let { return it }
        return ellipse.first
    }
    recognizeHeart(loop, pageSize, lenient)?.let { return it }
    return when (corners.size) {
        3 -> ShapeSpec(ShapeKind.POLYGON, corners.map(pageSize::control))
        4 -> recognizeDiamond(corners, pageSize) ?: if (snap.angle && corners.indices.all { isAxisAligned(corners[it], corners[(it + 1) % 4]) }) {
            val start = InkPoint(loopLeft, loopTop)
            ShapeSpec(ShapeKind.RECTANGLE, listOf(pageSize.control(start),
                pageSize.control(snapShapeEnd(ShapeKind.RECTANGLE, start, InkPoint(loopRight, loopBottom), snap))))
        } else tiltedRectangle(loop, corners, snap, pageSize) ?: ShapeSpec(ShapeKind.POLYGON, corners.map(pageSize::control))
        5, 6, 7, 8 -> ShapeSpec(ShapeKind.POLYGON, regularize(corners).map(pageSize::control))
        else -> null
    }
}

private const val LENIENT_CLOSED_RATIO = 0.35f
private const val LENIENT_ELLIPSE_MAX_ERROR = 0.12

/**
 * Finds where the stroke's start (first 20% of its length) passes closest to its end (last 20%)
 * and returns the stroke between those two points. Null when the ends stay too far apart.
 */
private fun closeLoop(page: List<InkPoint>, length: Float, maxGapRatio: Float): List<InkPoint>? {
    val cumulative = FloatArray(page.size)
    for (i in 1 until page.size) cumulative[i] = cumulative[i - 1] + hypot(page[i].x - page[i - 1].x, page[i].y - page[i - 1].y)
    val head = page.indices.filter { cumulative[it] <= 0.2f * length }
    val tail = page.indices.filter { cumulative[it] >= 0.8f * length }
    var best = Float.MAX_VALUE
    var from = 0
    var to = page.lastIndex
    for (i in head) for (j in tail) {
        val d = hypot(page[j].x - page[i].x, page[j].y - page[i].y)
        if (d < best) { best = d; from = i; to = j }
    }
    if (best > maxGapRatio * length || to - from < 4) return null
    val loop = page.subList(from, to + 1)
    // The missing piece must also be short compared with the shape itself, so open zigzags stay open.
    val extent = hypot(loop.maxOf { it.x } - loop.minOf { it.x }, loop.maxOf { it.y } - loop.minOf { it.y })
    if (best > 0.4f * extent) return null
    return loop
}

/** Number of proper crossings between non-adjacent edges of a closed polyline. */
private fun selfCrossings(closed: List<InkPoint>): Int {
    val n = closed.size - 1
    if (n < 4) return 0
    var count = 0
    for (i in 0 until n) for (j in i + 2 until n) {
        if (i == 0 && j == n - 1) continue
        if (segmentsCross(closed[i], closed[i + 1], closed[j], closed[j + 1])) count++
    }
    return count
}

private fun segmentsCross(a: InkPoint, b: InkPoint, c: InkPoint, d: InkPoint): Boolean {
    fun side(p: InkPoint, q: InkPoint, r: InkPoint) = (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)
    val d1 = side(a, b, c); val d2 = side(a, b, d); val d3 = side(c, d, a); val d4 = side(c, d, b)
    return (d1 > 0) != (d2 > 0) && (d3 > 0) != (d4 > 0) && d1 != 0f && d2 != 0f && d3 != 0f && d4 != 0f
}

/** A self-crossing loop whose corners were not cleanly five: use its five farthest tips. */
private fun starFromLoop(loop: List<InkPoint>, pageSize: PageSize): ShapeSpec? {
    val cx = loop.map { it.x.toDouble() }.average().toFloat()
    val cy = loop.map { it.y.toDouble() }.average().toFloat()
    val distance = loop.map { hypot(it.x - cx, it.y - cy) }
    // Local maxima of the distance from the centre, at least a sixth of the loop apart.
    val window = (loop.size / 12).coerceAtLeast(1)
    val peaks = loop.indices.filter { i ->
        (-window..window).all { k -> k == 0 || distance[i] >= distance[((i + k) % loop.size + loop.size) % loop.size] }
    }.sortedByDescending { distance[it] }.fold(mutableListOf<Int>()) { kept, i ->
        if (kept.none { j -> minOf(abs(i - j), loop.size - abs(i - j)) < loop.size / 8 }) kept += i
        kept
    }
    if (peaks.size < 5) return null
    return recognizeStar(peaks.take(5).sorted().map { loop[it] }, pageSize, true)
}

/** Mean distance of the loop's points from the closed polygon through [corners]. */
private fun meanDistanceToPolygon(loop: List<InkPoint>, corners: List<InkPoint>): Float =
    loop.sumOf { p -> kotlin.math.sqrt(corners.indices.minOf {
        squaredDistanceToSegment(p, corners[it], corners[(it + 1) % corners.size])
    }.toDouble()) }.div(loop.size).toFloat()

private fun minCornerTurn(corners: List<InkPoint>): Double = corners.indices.minOf {
    turnDegrees(corners[(it + corners.size - 1) % corners.size], corners[it], corners[(it + 1) % corners.size])
}

/** Four corners each near the middle of a bounding-box side make an upright diamond. */
private fun recognizeDiamond(corners: List<InkPoint>, pageSize: PageSize): ShapeSpec? {
    val l = corners.minOf { it.x }; val r = corners.maxOf { it.x }
    val t = corners.minOf { it.y }; val b = corners.maxOf { it.y }
    val w = r - l; val h = b - t
    if (w <= 0f || h <= 0f) return null
    val mid = listOf(InkPoint((l + r) / 2, t), InkPoint(r, (t + b) / 2), InkPoint((l + r) / 2, b), InkPoint(l, (t + b) / 2))
    val matched = mid.all { m -> corners.any { abs(it.x - m.x) < 0.09f * w && abs(it.y - m.y) < 0.09f * h } }
    if (!matched) return null
    return ShapeSpec(ShapeKind.DIAMOND, listOf(pageSize.control(InkPoint(l, t)), pageSize.control(InkPoint(r, b))))
}

/**
 * Nearly regular polygons (corners about equally far from the centre and equally spaced) become
 * exactly regular; others keep their drawn corners, straightened.
 */
private fun regularize(corners: List<InkPoint>): List<InkPoint> {
    val n = corners.size
    val cx = corners.map { it.x.toDouble() }.average()
    val cy = corners.map { it.y.toDouble() }.average()
    val radii = corners.map { hypot(it.x - cx, it.y - cy) }
    val radius = radii.average()
    if (radii.any { abs(it - radius) > 0.18 * radius }) return corners
    val angles = corners.map { atan2(it.y - cy, it.x - cx) }
    val step = 2 * PI / n
    // The direction of travel decides whether angles increase or decrease around the polygon.
    val turn = angles.zipWithNext { a, b -> ((b - a + 3 * PI) % (2 * PI)) - PI }.sum()
    val sign = if (turn >= 0) 1.0 else -1.0
    val gapsOk = angles.indices.all { i ->
        val gap = ((angles[(i + 1) % n] - angles[i]) * sign + 4 * PI) % (2 * PI)
        abs(gap - step) < 0.3 * step
    }
    if (!gapsOk) return corners
    // Mean phase of the corners relative to a regular layout.
    var sx = 0.0; var sy = 0.0
    angles.forEachIndexed { i, a -> val phase = a - sign * i * step; sx += cos(phase); sy += sin(phase) }
    val phase = atan2(sy, sx)
    return List(n) { i ->
        val a = phase + sign * i * step
        InkPoint((cx + radius * cos(a)).toFloat(), (cy + radius * sin(a)).toFloat())
    }
}

/** Heart outline in a unit box: lobes at the top, point at the bottom. */
internal fun heartTemplate(samples: Int = 64): List<InkPoint> = List(samples) { i ->
    val t = 2 * PI * i / samples
    val x = 16 * sin(t).pow(3)
    val y = -(13 * cos(t) - 5 * cos(2 * t) - 2 * cos(3 * t) - cos(4 * t))
    // x spans -16..16 and y spans about -12..17 before scaling into 0..1.
    InkPoint(((x + 16) / 32).toFloat(), ((y + 12) / 29).toFloat())
}

/** Compares the loop, scaled into a unit box, with an upright heart in both directions. */
private fun recognizeHeart(loop: List<InkPoint>, pageSize: PageSize, lenient: Boolean): ShapeSpec? {
    val l = loop.minOf { it.x }; val r = loop.maxOf { it.x }
    val t = loop.minOf { it.y }; val b = loop.maxOf { it.y }
    val w = r - l; val h = b - t
    if (w <= 0f || h <= 0f || w / h !in 0.6f..1.7f) return null
    val unit = loop.map { InkPoint((it.x - l) / w, (it.y - t) / h) }
    val heart = heartTemplate()
    val circle = List(64) { i -> val a = 2 * PI * i / 64; InkPoint((0.5 + 0.5 * cos(a)).toFloat(), (0.5 + 0.5 * sin(a)).toFloat()) }
    val toHeart = chamfer(unit, heart)
    if (toHeart > (if (lenient) 0.06f else 0.045f) || toHeart > 0.6f * chamfer(unit, circle)) return null
    return ShapeSpec(ShapeKind.HEART, listOf(pageSize.control(InkPoint(l, t)), pageSize.control(InkPoint(r, b))))
}

/** Symmetric mean nearest distance between two closed polylines. */
private fun chamfer(a: List<InkPoint>, b: List<InkPoint>): Float {
    fun oneWay(from: List<InkPoint>, to: List<InkPoint>) = from.sumOf { p ->
        kotlin.math.sqrt(to.indices.minOf {
            squaredDistanceToSegment(p, to[it], to[(it + 1) % to.size])
        }.toDouble())
    }.div(from.size).toFloat()
    return (oneWay(a, b) + oneWay(b, a)) / 2
}

/**
 * An open stroke made of a long shaft followed by a short head ("->" drawn in one go, with one or
 * two wings) becomes an arrow from the start to the tip.
 */
private fun recognizeArrow(page: List<InkPoint>, length: Float, snap: SnapOptions, pageSize: PageSize): ShapeSpec? {
    val vertices = simplify(page, 0.04f * length)
    if (vertices.size !in 3..6) return null
    val start = vertices[0]
    val tip = vertices[1]
    val shaft = hypot(tip.x - start.x, tip.y - start.y)
    if (shaft < 0.55f * length) return null
    // The shaft itself must be straight.
    val shaftPoints = page.subList(0, page.indexOf(tip) + 1)
    if (rmsDistanceToChord(shaftPoints, start, tip) > LINE_MAX_DEVIATION * shaft) return null
    val head = vertices.drop(2)
    if (head.any { hypot(it.x - tip.x, it.y - tip.y) > 0.4f * shaft }) return null
    // Every wing must point back along the shaft, not onward.
    val ux = (tip.x - start.x) / shaft; val uy = (tip.y - start.y) / shaft
    val wings = head.filter { hypot(it.x - tip.x, it.y - tip.y) > 0.08f * shaft }
    if (wings.isEmpty() || wings.any { (it.x - tip.x) * ux + (it.y - tip.y) * uy > -0.03f * shaft }) return null
    return ShapeSpec(ShapeKind.ARROW, listOf(pageSize.control(start), pageSize.control(snapShapeEnd(ShapeKind.ARROW, start, tip, snap))))
}

/** Root mean square distance of the points from the straight segment between [a] and [b]. */
private fun rmsDistanceToChord(page: List<InkPoint>, a: InkPoint, b: InkPoint): Float {
    val sum = page.sumOf { squaredDistanceToSegment(it, a, b).toDouble() }
    return kotlin.math.sqrt(sum / page.size).toFloat()
}

/**
 * A quadrilateral whose corners are all close to right angles becomes a rotated rectangle (or a
 * square, when its sides are within 10%) instead of a free polygon. The rotation is the mean
 * edge direction, folded to a quarter turn; the frame is the stroke's extent in that direction.
 */
private fun tiltedRectangle(page: List<InkPoint>, corners: List<InkPoint>, snap: SnapOptions, pageSize: PageSize): ShapeSpec? {
    val rightAngles = corners.indices.all {
        val turn = turnDegrees(corners[(it + 3) % 4], corners[it], corners[(it + 1) % 4])
        abs(turn - 90.0) <= RIGHT_ANGLE_TOLERANCE
    }
    if (!rightAngles) return null
    // Edge directions taken four times over make parallel and perpendicular edges agree.
    var sx = 0.0
    var sy = 0.0
    corners.indices.forEach {
        val a = corners[it]
        val b = corners[(it + 1) % 4]
        val phi = atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())
        val weight = hypot(b.x - a.x, b.y - a.y).toDouble()
        sx += weight * cos(4 * phi)
        sy += weight * sin(4 * phi)
    }
    val theta = atan2(sy, sx) / 4
    val c = cos(theta)
    val s = sin(theta)
    val mx = corners.map { it.x.toDouble() }.average()
    val my = corners.map { it.y.toDouble() }.average()
    val local = page.map {
        val dx = it.x - mx
        val dy = it.y - my
        InkPoint((dx * c + dy * s).toFloat(), (-dx * s + dy * c).toFloat())
    }
    val minX = local.minOf { it.x }
    val maxX = local.maxOf { it.x }
    val minY = local.minOf { it.y }
    val maxY = local.maxOf { it.y }
    val lcx = (minX + maxX) / 2
    val lcy = (minY + maxY) / 2
    val corner = snapShapeEnd(ShapeKind.RECTANGLE, InkPoint(0f, 0f), InkPoint(maxX - minX, maxY - minY), snap)
    val cx = (mx + lcx * c - lcy * s).toFloat()
    val cy = (my + lcx * s + lcy * c).toFloat()
    return ShapeSpec(ShapeKind.RECTANGLE, listOf(pageSize.control(InkPoint(cx - corner.x / 2, cy - corner.y / 2)),
        pageSize.control(InkPoint(cx + corner.x / 2, cy + corner.y / 2))), theta.toFloat())
}

/**
 * Fits an ellipse of any orientation: the principal axis of the points gives the rotation, and
 * the stroke is measured in that rotated frame. Returns the ellipse definition, or null if the
 * stroke is not close enough to an ellipse.
 */
private fun fitEllipse(page: List<InkPoint>, snap: SnapOptions, pageSize: PageSize,
    maxError: Double = ELLIPSE_MAX_ERROR): Pair<ShapeSpec, Double>? {
    // PCA measures the outline, not how long the pen spent over each part of it. Use a
    // closed, evenly spaced loop and omit the duplicate endpoint from the statistics.
    val samples = recognitionSamples(page + page.first(), MAX_RECOGNITION_POINTS + 1).dropLast(1)
    val mx = samples.map { it.x.toDouble() }.average()
    val my = samples.map { it.y.toDouble() }.average()
    var sxx = 0.0
    var syy = 0.0
    var sxy = 0.0
    samples.forEach {
        val dx = it.x - mx
        val dy = it.y - my
        sxx += dx * dx
        syy += dy * dy
        sxy += dx * dy
    }
    var theta = 0.5 * atan2(2 * sxy, sxx - syy)
    val degrees = Math.toDegrees(theta)
    val upright = round(degrees / 90.0) * 90.0
    if (snap.angle && abs(degrees - upright) < ELLIPSE_AXIS_SNAP) theta = Math.toRadians(upright)
    val c = cos(theta)
    val s = sin(theta)
    // Rotate into the ellipse's own frame, where its axes are horizontal and vertical.
    val local = samples.map {
        val dx = it.x - mx
        val dy = it.y - my
        InkPoint((dx * c + dy * s).toFloat(), (-dx * s + dy * c).toFloat())
    }
    val minX = local.minOf { it.x }
    val maxX = local.maxOf { it.x }
    val minY = local.minOf { it.y }
    val maxY = local.maxOf { it.y }
    var rx = (maxX - minX) / 2
    var ry = (maxY - minY) / 2
    if (rx <= 0f || ry <= 0f) return null
    val lcx = (minX + maxX) / 2
    val lcy = (minY + maxY) / 2
    val error = local.map { abs(hypot((it.x - lcx) / rx, (it.y - lcy) / ry) - 1f).toDouble() }.average()
    if (error >= maxError) return null
    val circle = snap.aspectRatio && abs(rx - ry) <= SQUARE_TOLERANCE * max(rx, ry)
    if (circle) {
        rx = (rx + ry) / 2
        ry = rx
    }
    val cx = (mx + lcx * c - lcy * s).toFloat()
    val cy = (my + lcx * s + lcy * c).toFloat()
    // A circle has no direction: keep its frame upright so its handles are not tilted at random.
    if (circle) theta = 0.0
    // A shape snapped to 90 degrees is stored upright, with its width and height swapped.
    if (abs(abs(theta) - PI / 2) < 1e-9) {
        val swap = rx
        rx = ry
        ry = swap
        theta = 0.0
    }
    return ShapeSpec(ShapeKind.ELLIPSE, listOf(pageSize.control(InkPoint(cx - rx, cy - ry)),
        pageSize.control(InkPoint(cx + rx, cy + ry))), theta.toFloat()) to error
}

/** Even arc-length samples in a single forward pass, including both original endpoints. */
private fun recognitionSamples(points: List<InkPoint>, count: Int): List<InkPoint> {
    val lengths = FloatArray(points.size)
    for (i in 1 until points.size) {
        lengths[i] = lengths[i - 1] + hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
    }
    var segment = 1
    return List(count) { i ->
        val target = lengths.last() * (i.toFloat() / (count - 1))
        while (segment < points.lastIndex && lengths[segment] < target) segment++
        val span = lengths[segment] - lengths[segment - 1]
        val t = if (span > 0f) ((target - lengths[segment - 1]) / span).coerceIn(0f, 1f) else 0f
        val a = points[segment - 1]; val b = points[segment]
        InkPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
    }
}

/** Corner points of a closed stroke, after removing near-straight bends and very short edges. */
private fun polygonCorners(page: List<InkPoint>, diagonal: Float): List<InkPoint> {
    val vertices = simplify(page, 0.06f * diagonal).dropLast(1).toMutableList()
    var changed = true
    while (changed && vertices.size > 3) {
        changed = false
        for (i in vertices.indices) {
            val previous = vertices[(i - 1 + vertices.size) % vertices.size]
            val current = vertices[i]
            val next = vertices[(i + 1) % vertices.size]
            val shortEdge = hypot(next.x - current.x, next.y - current.y) < 0.08f * diagonal
            if (shortEdge || turnDegrees(previous, current, next) < CORNER_MIN_TURN) {
                vertices.removeAt(i)
                changed = true
                break
            }
        }
    }
    return vertices
}

/** Ramer-Douglas-Peucker simplification, iterative so that no stroke can overflow the stack. */
private fun simplify(points: List<InkPoint>, epsilon: Float): List<InkPoint> {
    if (points.size < 3) return points
    val keep = BooleanArray(points.size)
    keep[0] = true
    keep[points.lastIndex] = true
    val ranges = ArrayDeque<Pair<Int, Int>>()
    val epsilonSquared = epsilon * epsilon
    ranges.addLast(0 to points.lastIndex)
    while (ranges.isNotEmpty()) {
        val (start, end) = ranges.removeLast()
        var index = -1
        var farthest = 0f
        for (i in start + 1 until end) {
            val distance = squaredDistanceToSegment(points[i], points[start], points[end])
            if (distance > farthest) {
                farthest = distance
                index = i
            }
        }
        if (index != -1 && farthest > epsilonSquared) {
            keep[index] = true
            ranges.addLast(start to index)
            ranges.addLast(index to end)
        }
    }
    return points.filterIndexed { i, _ -> keep[i] }
}

private fun squaredDistanceToSegment(p: InkPoint, a: InkPoint, b: InkPoint): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val lengthSquared = dx * dx + dy * dy
    val t = if (lengthSquared == 0f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy) / lengthSquared).coerceIn(0f, 1f)
    val x = p.x - a.x - t * dx
    val y = p.y - a.y - t * dy
    return x * x + y * y
}

/** How sharply the path turns at [b], in degrees: 0 means straight on. */
private fun turnDegrees(a: InkPoint, b: InkPoint, c: InkPoint): Double {
    val ux = b.x - a.x
    val uy = b.y - a.y
    val vx = c.x - b.x
    val vy = c.y - b.y
    val lu = hypot(ux, uy)
    val lv = hypot(vx, vy)
    if (lu == 0f || lv == 0f) return 0.0
    val cosine = ((ux * vx + uy * vy) / (lu * lv)).coerceIn(-1f, 1f)
    return Math.toDegrees(acos(cosine.toDouble()))
}

private fun isAxisAligned(a: InkPoint, b: InkPoint): Boolean {
    val angle = Math.toDegrees(atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble()))
    val offset = ((angle % 90.0) + 90.0) % 90.0
    return minOf(offset, 90.0 - offset) <= AXIS_TOLERANCE
}

/** Fits both the ten-corner outline and the five-tip, crossing pen gesture. */
private fun recognizeStar(vertices: List<InkPoint>, pageSize: PageSize, lenient: Boolean = false): ShapeSpec? {
    if (vertices.size != 10 && vertices.size != 5) return null
    val cx = vertices.map { it.x.toDouble() }.average().toFloat()
    val cy = vertices.map { it.y.toDouble() }.average().toFloat()
    val radii = vertices.map { hypot(it.x-cx, it.y-cy) }
    val tips = if (vertices.size == 10) {
        val parity = if (radii.filterIndexed { i, _ -> i%2==0 }.average() > radii.filterIndexed { i, _ -> i%2==1 }.average()) 0 else 1
        val outer = radii.filterIndexed { i, _ -> i%2==parity }.average()
        val inner = radii.filterIndexed { i, _ -> i%2!=parity }.average()
        if (inner / outer !in 0.25..0.72) return null
        vertices.filterIndexed { i, _ -> i%2==parity }
    } else {
        // A pentagon is not a star: crossing strokes turn about 144 degrees.
        if (!vertices.indices.all { turnDegrees(vertices[(it+4)%5], vertices[it], vertices[(it+1)%5]) > (if (lenient) 95 else 115) }) return null
        vertices
    }
    val radius = tips.map { hypot(it.x-cx,it.y-cy) }.average().toFloat()
    if (tips.any { abs(hypot(it.x-cx,it.y-cy)-radius) > radius*(if (lenient) 0.45f else 0.25f) }) return null
    val angles = tips.map { atan2((it.y-cy).toDouble(), (it.x-cx).toDouble()) }.sorted()
    if (angles.indices.any { i ->
        val gap = if (i==4) angles[0]+2*PI-angles[i] else angles[i+1]-angles[i]
        abs(gap-2*PI/5) > (if (lenient) 0.6 else 0.35)
    }) return null
    val rotation = (angles[0]+PI/2).toFloat()
    return ShapeSpec(ShapeKind.STAR, listOf(pageSize.control(InkPoint(cx-radius,cy-radius)),
        pageSize.control(InkPoint(cx+radius,cy+radius))), rotation)
}
