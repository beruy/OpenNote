package com.opennote.app

import kotlin.math.abs

enum class AlignmentTargetKind { SHAPE_OR_OBJECT, PAPER_GRID, PAGE_CENTRE, PAGE_EDGE }

/** Normalized coordinates: an x guide has a y span; a y guide has an x span. */
data class AlignmentGuide(val coordinate: Float, val start: Float, val end: Float,
    val kind: AlignmentTargetKind, val targetBounds: SelectionBounds? = null)

internal data class AlignmentResult(val dx: Float = 0f, val dy: Float = 0f,
    val x: AlignmentGuide? = null, val y: AlignmentGuide? = null, val xTier: Int = 3, val yTier: Int = 3)

private data class AlignmentTarget(val bounds: SelectionBounds, val vertices: List<InkPoint>)
private data class AxisCandidate(val delta: Float, val guide: AlignmentGuide, val tier: Int, val anchor: InkPoint,
    val line: Boolean = false)
private data class PointCandidate(val from: InkPoint, val to: InkPoint, val bounds: SelectionBounds?, val tier: Int)

internal fun Ink.isAlignmentObject() = !isBackground &&
    (shape != null || isFramedTape || tool == InkTool.IMAGE || tool == InkTool.TEXT || tool == InkTool.TABLE || tool == InkTool.STICKY)

internal fun alignmentObjects(strokes: List<Ink>, excluded: Set<Int>, visible: SelectionBounds? = null): List<Pair<Ink, SelectionBounds>> {
    val hidden = hiddenByFoldedStickies(strokes)
    return strokes.indices.filter { it !in excluded && it !in hidden }.mapNotNull { index ->
        val ink = strokes[index]
        if (!ink.isAlignmentObject()) return@mapNotNull null
        val bounds = selectionBounds(strokes, setOf(index)) ?: return@mapNotNull null
        if (visible != null && (bounds.maxX < visible.minX || bounds.minX > visible.maxX ||
                bounds.maxY < visible.minY || bounds.minY > visible.maxY)) return@mapNotNull null
        ink to bounds
    }
}

private fun alignmentTargets(strokes: List<Ink>, excluded: Set<Int>, page: PageSize): List<AlignmentTarget> =
    alignmentObjects(strokes, excluded).map { (ink, bounds) ->
        val vertices = ink.shape?.let { shape ->
            if (shape.kind.editsPoints) shape.controls
            else shape.handles(ink.width, page).filter { it.index in 0..3 }.map { it.point }
        } ?: if (ink.studyTapeShape == StudyTapeShape.RECTANGLE) ink.points.dropLast(1) else emptyList()
        AlignmentTarget(bounds, vertices)
    }

/** A nearly straight handwritten line, such as a ground or axis line, that objects can be aligned to. */
internal data class LineTarget(val bounds: SelectionBounds, val horizontal: Boolean, val vertical: Boolean,
    /** Normalized y of a horizontal line or x of a vertical one. */
    val coordinate: Float, val ends: List<InkPoint>)

private const val LINE_MIN_LENGTH_MM = 15f
private const val LINE_MAX_DEVIATION = 0.02f
private const val LINE_AXIS_DEGREES = 3.0

/**
 * A pen stroke at least 1.5 cm long whose points stay within 2% of its length from the chord between its ends.
 * Strokes within 3 degrees of horizontal/vertical also give an axis; other straight strokes only their ends.
 */
internal fun Ink.straightLineTarget(page: PageSize): LineTarget? {
    if (tool != InkTool.PEN || shape != null || isBackground || points.size < 2) return null
    val ax = points.first().x * page.width; val ay = points.first().y * page.height
    val bx = points.last().x * page.width; val by = points.last().y * page.height
    val length = kotlin.math.hypot(bx - ax, by - ay)
    if (length < LINE_MIN_LENGTH_MM * 1000f / 210f) return null
    val limit = LINE_MAX_DEVIATION * length
    for (p in points) {
        val px = p.x * page.width - ax; val py = p.y * page.height - ay
        if (abs((bx - ax) * py - (by - ay) * px) / length > limit) return null
    }
    val angle = abs(Math.toDegrees(kotlin.math.atan2((by - ay).toDouble(), (bx - ax).toDouble())))
    val horizontal = angle <= LINE_AXIS_DEGREES || angle >= 180 - LINE_AXIS_DEGREES
    val vertical = abs(angle - 90) <= LINE_AXIS_DEGREES
    val coordinate = if (horizontal) points.map { it.y }.average().toFloat() else points.map { it.x }.average().toFloat()
    val bounds = SelectionBounds(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
    return LineTarget(bounds, horizontal, vertical, coordinate, listOf(points.first(), points.last()))
}

// Straight-line detection runs on every move event; the page's stroke list rarely changes meanwhile.
private var lineCache: Triple<List<Ink>, PageSize, List<LineTarget?>>? = null
private fun lineTargets(strokes: List<Ink>, excluded: Set<Int>, page: PageSize): List<LineTarget> {
    val cached = lineCache?.takeIf { it.first === strokes && it.second == page }?.third
        ?: strokes.map { it.straightLineTarget(page) }.also { lineCache = Triple(strokes, page, it) }
    val hidden = hiddenByFoldedStickies(strokes)
    return cached.mapIndexedNotNull { index, line -> line?.takeIf { index !in excluded && index !in hidden } }
}

internal fun SelectionBounds.alignmentAnchors(): List<InkPoint> =
    listOf(minX, (minX + maxX) / 2, maxX).flatMap { x ->
        listOf(minY, (minY + maxY) / 2, maxY).map { y -> InkPoint(x, y) }
    }

/** Centre matches connect centres; edge matches include the full matched edge. */
internal fun alignmentSpan(box: SelectionBounds, vertical: Boolean, coordinate: Float): Pair<Float, Float> {
    val centre = if (vertical) (box.minX + box.maxX) / 2 else (box.minY + box.maxY) / 2
    if (abs(coordinate - centre) < 1e-6f) {
        val along = if (vertical) (box.minY + box.maxY) / 2 else (box.minX + box.maxX) / 2
        return along to along
    }
    return if (vertical) box.minY to box.maxY else box.minX to box.maxX
}

/**
 * Deterministic tiers: shape vertices (coupled x/y), paper lattice, equal spacing or size (compared
 * by the object move/resize callers), object edges/centres, page.
 * Tier wins before normalized distance; coordinate order breaks exact ties. Handwriting is excluded, except
 * nearly straight pen lines ([straightLineTarget]), which count as objects (tier 2). One exception to the tier
 * order: on an axis where both a paper-grid line and a straight user line are within reach, the closer one wins,
 * so a shape can sit exactly on a hand-drawn ground line that lies between two grid lines.
 */
internal fun alignToTargets(anchors: List<InkPoint>, moving: SelectionBounds?, strokes: List<Ink>, excluded: Set<Int>,
    thresholdX: Float, thresholdY: Float, page: PageSize, paper: PaperSnapGeometry?,
    allowX: Boolean = true, allowY: Boolean = true): AlignmentResult {
    if (thresholdX <= 0f || thresholdY <= 0f || anchors.isEmpty()) return AlignmentResult()
    val targets = alignmentTargets(strokes, excluded, page)
    val lines = lineTargets(strokes, excluded, page)
    val points = mutableListOf<PointCandidate>()
    if (allowX && allowY) for (anchor in anchors) {
        for (target in targets) for (vertex in target.vertices) {
            if (abs(vertex.x - anchor.x) <= thresholdX && abs(vertex.y - anchor.y) <= thresholdY)
                points += PointCandidate(anchor, vertex, target.bounds, 0)
        }
        paper?.nearbyLatticePoints(anchor, thresholdX, thresholdY)?.forEach {
            points += PointCandidate(anchor, it, null, 1)
        }
    }
    val point = points.minWithOrNull(compareBy<PointCandidate>({ it.tier }, {
        val x = (it.to.x - it.from.x) / thresholdX; val y = (it.to.y - it.from.y) / thresholdY
        x * x + y * y
    }, { it.to.x }, { it.to.y }, { it.from.x }, { it.from.y }, { it.bounds?.minX ?: 0f }, { it.bounds?.minY ?: 0f }))
    fun guide(coordinate: Float, vertical: Boolean, anchor: InkPoint, bounds: SelectionBounds?,
        kind: AlignmentTargetKind, dx: Float = 0f, dy: Float = 0f): AlignmentGuide {
        if (kind == AlignmentTargetKind.PAGE_CENTRE || kind == AlignmentTargetKind.PAGE_EDGE)
            return AlignmentGuide(coordinate, 0f, 1f, kind)
        val along = if (vertical) anchor.y + dy else anchor.x + dx
        val source = moving?.translated(dx,dy)?.let {
            alignmentSpan(it, vertical, if (vertical) anchor.x + dx else anchor.y + dy)
        } ?: (along to along)
        val target = bounds?.let { alignmentSpan(it, vertical, coordinate) } ?: source
        return AlignmentGuide(coordinate, minOf(source.first,target.first), maxOf(source.second,target.second), kind, bounds)
    }
    // Coupled shape points beat every other tier. Isometric lattice points beat object/page axes.
    if (point != null) {
        val dx = point.to.x - point.from.x; val dy = point.to.y - point.from.y
        val kind = if (point.tier == 0) AlignmentTargetKind.SHAPE_OR_OBJECT else AlignmentTargetKind.PAPER_GRID
        return AlignmentResult(dx, dy, guide(point.to.x, true, point.from, point.bounds, kind, dx, dy),
            guide(point.to.y, false, point.from, point.bounds, kind, dx, dy), point.tier, point.tier)
    }
    fun axis(vertical: Boolean): AxisCandidate? {
        if (vertical && !allowX || !vertical && !allowY) return null
        val threshold = if (vertical) thresholdX else thresholdY
        val candidates = mutableListOf<AxisCandidate>()
        for (anchor in anchors) {
            val value = if (vertical) anchor.x else anchor.y
            fun add(coordinate: Float, bounds: SelectionBounds?, kind: AlignmentTargetKind, tier: Int, line: Boolean = false) {
                val delta = coordinate - value
                if (abs(delta) <= threshold) candidates += AxisCandidate(delta, guide(coordinate, vertical, anchor, bounds, kind), tier, anchor, line)
            }
            if (paper != null && !paper.isometric) {
                val coordinates = if (vertical) paper.xs else paper.ys
                val size = if (vertical) page.width else page.height
                coordinates.forEach { add(it / size, null, AlignmentTargetKind.PAPER_GRID, 1) }
            }
            for (target in targets) {
                val b = target.bounds
                val coordinates = if (vertical) listOf(b.minX, (b.minX + b.maxX) / 2, b.maxX)
                    else listOf(b.minY, (b.minY + b.maxY) / 2, b.maxY)
                coordinates.forEach { add(it, b, AlignmentTargetKind.SHAPE_OR_OBJECT, 2) }
            }
            for (line in lines) {
                if (if (vertical) line.vertical else line.horizontal)
                    add(line.coordinate, line.bounds, AlignmentTargetKind.SHAPE_OR_OBJECT, 2, line = true)
                else if (!line.horizontal && !line.vertical) line.ends.forEach {
                    add(if (vertical) it.x else it.y, line.bounds, AlignmentTargetKind.SHAPE_OR_OBJECT, 2, line = true)
                }
            }
            for (coordinate in listOf(0f, .5f, 1f)) add(coordinate, null,
                if (coordinate == .5f) AlignmentTargetKind.PAGE_CENTRE else AlignmentTargetKind.PAGE_EDGE, 3)
        }
        val best = candidates.minWithOrNull(compareBy<AxisCandidate>({ it.tier }, { abs(it.delta) },
            { it.guide.coordinate }, { it.guide.start }, { it.guide.end })) ?: return null
        // A closer straight user line beats the paper grid on this axis (see the tier order above).
        if (best.tier == 1) candidates.filter { it.line && abs(it.delta) < abs(best.delta) }
            .minWithOrNull(compareBy<AxisCandidate>({ abs(it.delta) }, { it.guide.coordinate }))?.let { return it }
        return best
    }
    val x = axis(true); val y = axis(false)
    val dx = x?.delta ?: 0f; val dy = y?.delta ?: 0f
    // Include the final perpendicular position in the guide span after an independent axis snap.
    fun shifted(candidate: AxisCandidate?, vertical: Boolean): AlignmentGuide? = candidate?.let {
        guide(it.guide.coordinate, vertical, it.anchor, it.guide.targetBounds, it.guide.kind, dx, dy)
    }
    return AlignmentResult(dx, dy, shifted(x, true), shifted(y, false), x?.tier ?: 3, y?.tier ?: 3)
}
