package com.opennote.app

import kotlin.math.cos
import kotlin.math.sin

/** Control points may lie a little off the page (for example the frame of a tilted ellipse). */
const val CONTROL_MIN = -1f
const val CONTROL_MAX = 2f
const val MAX_SHAPE_CONTROLS = 1_000
/** Point count supported by the shape details panel. */
const val MAX_STAR_POINTS = 72

/**
 * The editable definition of a shape, stored next to its drawn outline.
 *
 * [controls] are normalized page coordinates. For lines and arrows they are the start and end; for
 * rectangles, ellipses, and triangles they are two opposite corners of the unrotated frame; for a
 * polygon they are its vertices in order. [rotation] (radians) turns the shape about the centre of
 * its frame; polygons carry their rotation in their vertices and always use 0.
 */
data class ShapeSpec(val kind: ShapeKind, val controls: List<InkPoint>, val rotation: Float = 0f,
    val detail: Float = if (kind in setOf(ShapeKind.ARC, ShapeKind.OPEN_ARC)) 0.25f else 0.5f, val corners: Int = 5,
    /** Corner radius for every corner (0 sharp, 1 as round as the sides allow), as in Notewise. */
    val rounding: Float = 0f,
    /** Corner radius of each corner when they were set one by one ("Individual"); empty means [rounding] for all. */
    val cornerRounds: List<Float> = emptyList(),
    val startHead: LineHead = LineHead.DEFAULT, val endHead: LineHead = LineHead.DEFAULT,
    val squareCaps: Boolean = false, val show3dLines: Boolean = true, val connector: ConnectorSpec? = null) {
    init {
        require(when (kind) { ShapeKind.POLYGON -> controls.size in 3..MAX_SHAPE_CONTROLS; ShapeKind.BEZIER -> controls.size == 4;
            ShapeKind.FREE_CURVE -> controls.size in 2..MAX_SHAPE_CONTROLS; else -> controls.size == 2 })
        require(controls.all { it.x.isFinite() && it.y.isFinite() && it.x in CONTROL_MIN..CONTROL_MAX && it.y in CONTROL_MIN..CONTROL_MAX })
        require(rotation.isFinite() && (!kind.editsPoints || rotation == 0f))
        require(connector == null || kind == ShapeKind.LINE)
        require(detail.isFinite() && detail in 0f..1f && corners in 3..(if (kind == ShapeKind.REGULAR_POLYGON) 72 else MAX_STAR_POINTS))
        require(rounding.isFinite() && rounding in 0f..1f && cornerRounds.size <= MAX_SHAPE_CONTROLS &&
            cornerRounds.all { it.isFinite() && it in 0f..1f })
    }

    /** True when some corner is rounded with the corner radius setting. */
    val isRounded: Boolean get() = kind.roundable && (rounding > 0f || cornerRounds.any { it > 0f })
    /** The same shape with sharp corners: its handles sit on these corners. */
    fun sharp(): ShapeSpec = if (rounding == 0f && cornerRounds.isEmpty()) this else copy(rounding = 0f, cornerRounds = emptyList())
    /** The radius shown for "All": the setting, or an older rectangle's rounding. */
    val shownRounding: Float get() = if (rounding == 0f && cornerRounds.isEmpty() && kind == ShapeKind.RECTANGLE) cornerRounding(corners) else rounding
    /** Corner [i]'s radius. */
    fun roundingAt(i: Int): Float = cornerRounds.getOrNull(i) ?: rounding

    /** Regenerates the outline (normalized page coordinates) that is drawn, erased, and selected. */
    fun outline(strokeWidth: Float, pageSize: PageSize = PageSize()): List<InkPoint> {
        val page = controls.map { InkPoint(it.x * pageSize.width, it.y * pageSize.height) }
        if(kind.editsPoints && kotlin.math.hypot(page.maxOf { it.x }-page.minOf { it.x },page.maxOf { it.y }-page.minOf { it.y }) < MIN_SHAPE_SIZE) return listOf(pageSize.normalized(page.first()))
        val base = if (connector != null) connectorPath(page[0], page[1], connector)
            else if (kind == ShapeKind.POLYGON) page + page.first()
            else if (kind == ShapeKind.BEZIER) cubicBezier(page)
            else if (kind == ShapeKind.FREE_CURVE) catmullRom(page, 12)
            else if (!show3dLines && kind.isThreeDimensional) shapeSilhouette(kind, page[0], page[1], detail)
            else shapeOutlinePage(if (customHeads && kind in setOf(ShapeKind.ARROW, ShapeKind.VECTOR)) ShapeKind.LINE else kind, page[0], page[1], strokeWidth, detail, corners)
        val raw = roundedOutline(base) + if (customHeads && base.size > 1) {
            lineHeadOutline(effectiveStartHead, base.first(), headTangentAnchor(base,true), strokeWidth) +
                lineHeadOutline(effectiveEndHead, base.last(), headTangentAnchor(base,false), strokeWidth)
        } else emptyList()
        if (rotation == 0f) return raw.map(pageSize::normalized)
        val cx = (page[0].x + page[1].x) / 2
        val cy = (page[0].y + page[1].y) / 2
        val c = cos(rotation)
        val s = sin(rotation)
        return raw.map {
            pageSize.normalized(InkPoint(cx + (it.x - cx) * c - (it.y - cy) * s, cy + (it.x - cx) * s + (it.y - cy) * c))
        }
    }
}

/** Converts a page-unit point into a shape control point. */
fun controlPoint(page: InkPoint, pageSize: PageSize = PageSize()) = InkPoint((page.x / pageSize.width).coerceIn(CONTROL_MIN, CONTROL_MAX),
    (page.y / pageSize.height).coerceIn(CONTROL_MIN, CONTROL_MAX))

/** Shapes made of straight sides, whose corners can be rounded (circles and curves cannot). */
val ShapeKind.roundable: Boolean get() = this in setOf(ShapeKind.RECTANGLE, ShapeKind.TRIANGLE, ShapeKind.RIGHT_TRIANGLE,
    ShapeKind.DIAMOND, ShapeKind.PARALLELOGRAM, ShapeKind.TRAPEZOID, ShapeKind.STAR, ShapeKind.HEXAGON, ShapeKind.PENTAGON,
    ShapeKind.OCTAGON, ShapeKind.BLOCK_ARROW, ShapeKind.CROSS, ShapeKind.POLYGON, ShapeKind.REGULAR_POLYGON)

/** Points per rounded corner. */
private const val CORNER_STEPS = 10

/**
 * The closed outline [sharp] (page units, last point equal to the first) with its corners rounded:
 * each corner is cut back along both sides by its radius share of half the shorter side and
 * joined with a smooth curve, so 1 makes neighbouring curves meet in the middle of a side.
 */
private fun ShapeSpec.roundedOutline(sharp: List<InkPoint>): List<InkPoint> {
    if (!isRounded || sharp.size < 4) return sharp
    val v = sharp.dropLast(1)
    val n = v.size
    val result = ArrayList<InkPoint>(n * (CORNER_STEPS + 1) + 1)
    for (i in 0 until n) {
        val c = v[i]; val prev = v[(i - 1 + n) % n]; val next = v[(i + 1) % n]
        val r = roundingAt(i)
        val l1 = kotlin.math.hypot(prev.x - c.x, prev.y - c.y); val l2 = kotlin.math.hypot(next.x - c.x, next.y - c.y)
        val cut = r * kotlin.math.min(l1, l2) / 2
        if (cut <= 1e-3f || l1 < 1e-4f || l2 < 1e-4f) { result += c; continue }
        val a = InkPoint(c.x + (prev.x - c.x) / l1 * cut, c.y + (prev.y - c.y) / l1 * cut)
        val b = InkPoint(c.x + (next.x - c.x) / l2 * cut, c.y + (next.y - c.y) / l2 * cut)
        // A quadratic curve from a to b with the old corner as its control point.
        for (k in 0..CORNER_STEPS) {
            val t = k / CORNER_STEPS.toFloat(); val u = 1 - t
            result += InkPoint(u * u * a.x + 2 * u * t * c.x + t * t * b.x, u * u * a.y + 2 * u * t * c.y + t * t * b.y)
        }
    }
    result += result.first()
    return result
}
