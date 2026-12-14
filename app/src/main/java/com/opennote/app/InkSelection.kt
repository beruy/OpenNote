package com.opennote.app

import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Axis-aligned bounds of selected ink in normalized page coordinates (0..1). */
data class SelectionBounds(val minX: Float, val minY: Float, val maxX: Float, val maxY: Float) {
    /** A selection with no extent (a single dot) can be moved but not resized. */
    val canScale: Boolean get() = maxX - minX > EPSILON || maxY - minY > EPSILON

    fun scaled(scale: Float) = copy(maxX = minX + (maxX - minX) * scale, maxY = minY + (maxY - minY) * scale)
    fun translated(dx: Float, dy: Float) = SelectionBounds(minX + dx, minY + dy, maxX + dx, maxY + dy)

    /** Limits a move so the selection stays on the page. */
    fun clampTranslation(dx: Float, dy: Float): Pair<Float, Float> =
        dx.coerceIn(-minX, 1f - maxX) to dy.coerceIn(-minY, 1f - maxY)

    /** Limits a resize anchored at the top-left corner so the selection stays on the page. */
    fun clampScale(scale: Float): Float {
        if (!canScale || !scale.isFinite()) return 1f
        var max = MAX_SCALE
        if (maxX - minX > EPSILON) max = min(max, (1f - minX) / (maxX - minX))
        if (maxY - minY > EPSILON) max = min(max, (1f - minY) / (maxY - minY))
        return scale.coerceIn(min(MIN_SCALE, max), max)
    }

    companion object {
        const val MIN_SCALE = 0.1f
        const val MAX_SCALE = 10f
        private const val EPSILON = 1e-4f
    }
}

/** An in-progress move or resize of the current selection, shown as a preview until release. */
data class SelectionDrag(val resize: Boolean, val dx: Float = 0f, val dy: Float = 0f, val scale: Float = 1f,
    val guideX: Float? = null, val guideY: Float? = null,
    val rotate: Boolean = false, val degrees: Float = 0f,
    /** Corner being dragged (0 top left, 1 top right, 2 bottom right, 3 bottom left) and the bounds it gives. */
    val corner: Int = -1, val target: SelectionBounds? = null,
    /** Side being dragged (0 top, 1 right, 2 bottom, 3 left): stretches sticky notes and tables only. */
    val edge: Int = -1,
    val alignmentX: AlignmentGuide? = null, val alignmentY: AlignmentGuide? = null,
    val equalGuides: EqualGuides = EqualGuides(),
    /** Neighbouring page the moved selection will be dropped on, or -1 to stay on this page. */
    val transferPage: Int = -1,
    /** Top-left corner of the selection on [transferPage], in that page's normalized coordinates. */
    val transferLeft: Float = 0f, val transferTop: Float = 0f,
    /** [corner] belongs to a turned frame: the drag scales evenly about the opposite corner. */
    val turned: Boolean = false)

/**
 * The selection frame turned by [degrees], in page units: [halfWidth] and [halfHeight] run along the turned axes from
 * the centre. It turns with the selection, so its handles stay on the object (Notewise).
 */
data class SelectionFrame(val centerX: Float, val centerY: Float, val halfWidth: Float, val halfHeight: Float, val degrees: Float) {
    private val radians get() = Math.toRadians(degrees.toDouble())
    private val c get() = cos(radians).toFloat()
    private val s get() = sin(radians).toFloat()
    /** The page point at ([x], [y]) along the frame's own axes from its centre. */
    fun point(x: Float, y: Float) = InkPoint(centerX + x * c - y * s, centerY + x * s + y * c)
    /** [p] in the frame's own axes, measured from its centre. */
    fun local(p: InkPoint): InkPoint {
        val dx = p.x - centerX; val dy = p.y - centerY
        return InkPoint(dx * c + dy * s, -dx * s + dy * c)
    }
    /** Corners clockwise from the turned top left, [pad] page units outside the frame. */
    fun corners(pad: Float = 0f): List<InkPoint> = listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)
        .map { (x, y) -> point(x * (halfWidth + pad), y * (halfHeight + pad)) }
    /** Unit vector from the centre towards the turned top side (page and screen y grow downwards). */
    val upX: Float get() = s
    val upY: Float get() = -c
}

/**
 * The smallest frame turned by [degrees] around the selected ink. Study tape counts with its whole width, so the frame
 * covers the tape and not only its centre line.
 */
fun selectionFrame(strokes: List<Ink>, indices: Set<Int>, page: PageSize, degrees: Float = 0f): SelectionFrame? {
    val radians = Math.toRadians(degrees.toDouble())
    val c = cos(radians).toFloat(); val s = sin(radians).toFloat()
    var minU = Float.POSITIVE_INFINITY; var maxU = Float.NEGATIVE_INFINITY
    var minV = Float.POSITIVE_INFINITY; var maxV = Float.NEGATIVE_INFINITY
    fun add(x: Float, y: Float, radius: Float = 0f) {
        val u = x * c + y * s; val v = -x * s + y * c
        minU = minOf(minU, u - radius); maxU = maxOf(maxU, u + radius)
        minV = minOf(minV, v - radius); maxV = maxOf(maxV, v + radius)
    }
    for (index in indices) {
        val ink = strokes.getOrNull(index) ?: continue
        val points = ink.points.map { InkPoint(it.x * page.width, it.y * page.height) }
        if (points.isEmpty()) continue
        if (!ink.isStudyTape || ink.isAreaTape) { points.forEach { add(it.x, it.y) }; continue }
        // Line tape: square ends across the tape, round joins in between.
        val half = ink.width / 2
        val distinct = points.zipWithNext().filter { (a, b) -> a != b }
        if (distinct.isEmpty()) { add(points[0].x, points[0].y, half); continue }
        fun end(at: InkPoint, from: InkPoint, to: InkPoint) {
            val dx = to.x - from.x; val dy = to.y - from.y
            val length = kotlin.math.hypot(dx, dy)
            val nx = -dy / length * half; val ny = dx / length * half
            add(at.x + nx, at.y + ny); add(at.x - nx, at.y - ny)
        }
        end(distinct.first().first, distinct.first().first, distinct.first().second)
        end(distinct.last().second, distinct.last().first, distinct.last().second)
        points.drop(1).dropLast(1).forEach { add(it.x, it.y, half) }
    }
    if (minU > maxU) return null
    val u = (minU + maxU) / 2; val v = (minV + maxV) / 2
    return SelectionFrame(u * c - v * s, u * s + v * c, (maxU - minU) / 2, (maxV - minV) / 2, degrees)
}

private const val RESIZE_EPSILON = 1e-4f

/**
 * Bounds after dragging [corner] of [box] to [to] (normalized) while the opposite corner stays put.
 * With [keepAspect] both sides scale by the same factor. The result stays on the page, never
 * turns inside out, and keeps each side between 0.1 and 10 times its size.
 */
fun resizedBounds(box: SelectionBounds, corner: Int, to: InkPoint, keepAspect: Boolean): SelectionBounds {
    val w = box.maxX - box.minX; val h = box.maxY - box.minY
    val right = corner == 1 || corner == 2
    val bottom = corner >= 2
    val ax = if (right) box.minX else box.maxX
    val ay = if (bottom) box.minY else box.maxY
    // Largest factor that keeps each side on the page, measured from the fixed corner.
    fun limit(extent: Float, room: Float) = if (extent <= RESIZE_EPSILON) SelectionBounds.MAX_SCALE
        else min(SelectionBounds.MAX_SCALE, room / extent).coerceAtLeast(SelectionBounds.MIN_SCALE)
    val limitX = limit(w, if (right) 1f - ax else ax)
    val limitY = limit(h, if (bottom) 1f - ay else ay)
    val rawX = if (w <= RESIZE_EPSILON) 1f else (to.x - ax) * (if (right) 1f else -1f) / w
    val rawY = if (h <= RESIZE_EPSILON) 1f else (to.y - ay) * (if (bottom) 1f else -1f) / h
    var sx = rawX.coerceIn(SelectionBounds.MIN_SCALE, limitX)
    var sy = rawY.coerceIn(SelectionBounds.MIN_SCALE, limitY)
    if (keepAspect) {
        val s = when {
            w <= RESIZE_EPSILON -> rawY
            h <= RESIZE_EPSILON -> rawX
            else -> (rawX + rawY) / 2
        }.coerceIn(SelectionBounds.MIN_SCALE, min(limitX, limitY))
        sx = s; sy = s
    }
    val nw = w * sx; val nh = h * sy
    return SelectionBounds(if (right) ax else ax - nw, if (bottom) ay else ay - nh,
        if (right) ax + nw else ax, if (bottom) ay + nh else ay)
}

/** Maps ink from bounds [from] onto bounds [to]; line width follows the average scale. */
fun Ink.mapped(from: SelectionBounds, to: SelectionBounds): Ink {
    val w = from.maxX - from.minX; val h = from.maxY - from.minY
    val sx = if (w > RESIZE_EPSILON) (to.maxX - to.minX) / w else 1f
    val sy = if (h > RESIZE_EPSILON) (to.maxY - to.minY) / h else 1f
    val scale = when {
        w <= RESIZE_EPSILON -> sy
        h <= RESIZE_EPSILON -> sx
        else -> kotlin.math.sqrt(sx * sy)
    }
    fun map(p: InkPoint) = InkPoint(to.minX + (p.x - from.minX) * sx, to.minY + (p.y - from.minY) * sy, p.pressure)
    return withMappedStickyFrame(copy(width = width * scale,
        points = points.map { map(it).let { p -> p.copy(x = p.x.coerceIn(0f, 1f), y = p.y.coerceIn(0f, 1f)) } },
        shape = shape?.let { spec ->
            spec.copy(controls = spec.controls.map { map(it).let { p ->
                InkPoint(p.x.coerceIn(CONTROL_MIN, CONTROL_MAX), p.y.coerceIn(CONTROL_MIN, CONTROL_MAX)) } })
        }), ::map)
}

/** Free rotation snaps to multiples of 15 degrees within 4 degrees, so straight angles are easy to hit. */
fun snapSelectionAngle(degrees: Float): Float {
    val nearest = kotlin.math.round(degrees / 15f) * 15f
    return if (kotlin.math.abs(degrees - nearest) <= 4f) nearest else degrees
}

fun selectionBounds(strokes: List<Ink>, indices: Set<Int>): SelectionBounds? {
    val points = indices.filter { it in strokes.indices }.flatMap { strokes[it].points }
    if (points.isEmpty()) return null
    return SelectionBounds(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
}

/** Scales around the top-left corner of [box], then translates. Stroke width scales with the ink. */
fun Ink.transformed(box: SelectionBounds, scale: Float, dx: Float, dy: Float): Ink {
    if (scale == 1f && dx == 0f && dy == 0f) return this
    fun move(p: InkPoint) = InkPoint(box.minX + (p.x - box.minX) * scale + dx, box.minY + (p.y - box.minY) * scale + dy, p.pressure)
    // The shape definition moves with its outline, so it stays editable after a lasso move or resize.
    return withMappedStickyFrame(copy(width = width * scale,
        points = points.map { move(it).let { p -> p.copy(x = p.x.coerceIn(0f, 1f), y = p.y.coerceIn(0f, 1f)) } },
        shape = shape?.let { spec ->
            spec.copy(controls = spec.controls.map { move(it).let { p ->
                InkPoint(p.x.coerceIn(CONTROL_MIN, CONTROL_MAX), p.y.coerceIn(CONTROL_MIN, CONTROL_MAX)) } })
        }), ::move)
}

/** Selects strokes with at least half of their points inside the closed lasso polygon. */
fun selectByLasso(strokes: List<Ink>, lasso: List<InkPoint>, options: SelectionOptions = SelectionOptions()): Set<Int> {
    if (lasso.size < 3) return emptySet()
    return strokes.indices.filter { i ->
        if (!options.accepts(strokes[i])) return@filter false
        val points = strokes[i].points
        val contained = points.count { insidePolygon(it, lasso) }
        if (options.fullyContained) contained == points.size && points.zipWithNext().all { (a,b) ->
            segmentInsidePolygon(a,b,lasso)
        } else if (strokes[i].isAreaTape && points.size > 2) {
            val target = strokes[i].copy(locked = false)
            contained > 0 || lasso.indices.any { index ->
                target.hitByEraser(lasso[index], lasso[(index + 1) % lasso.size], 1f, 1f, 0f)
            }
        } else contained * 2 >= points.size
    }.toSet()
}

/** Even-odd ray casting; works in normalized coordinates because the test is affine-invariant. */
fun insidePolygon(p: InkPoint, polygon: List<InkPoint>): Boolean {
    var inside = false
    var j = polygon.lastIndex
    for (i in polygon.indices) {
        val a = polygon[i]
        val b = polygon[j]
        val dx = b.x-a.x; val dy = b.y-a.y
        val length = dx*dx+dy*dy
        if (length > 0f) {
            val t = ((p.x-a.x)*dx+(p.y-a.y)*dy)/length
            if (t in 0f..1f && kotlin.math.abs((p.x-a.x)*dy-(p.y-a.y)*dx) <= 1e-7f) return true
        }
        if ((a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) inside = !inside
        j = i
    }
    return inside
}

/** Test each segment interval, including crossings through a concave lasso. */
private fun segmentInsidePolygon(a: InkPoint, b: InkPoint, polygon: List<InkPoint>): Boolean {
    val dx = b.x-a.x; val dy = b.y-a.y
    val cuts = mutableListOf(0f,1f)
    polygon.indices.forEach { index ->
        val c = polygon[index]; val d = polygon[(index+1)%polygon.size]
        val ex = d.x-c.x; val ey = d.y-c.y
        val cross = dx*ey-dy*ex
        if (kotlin.math.abs(cross) > 1e-9f) {
            val t = ((c.x-a.x)*ey-(c.y-a.y)*ex)/cross
            val u = ((c.x-a.x)*dy-(c.y-a.y)*dx)/cross
            if (t in 0f..1f && u in 0f..1f) cuts += t
        }
    }
    return cuts.sorted().zipWithNext().all { (from,to) ->
        val t = (from+to)/2
        insidePolygon(InkPoint(a.x+dx*t,a.y+dy*t),polygon)
    }
}
