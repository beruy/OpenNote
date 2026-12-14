package com.opennote.app

import kotlin.math.abs

data class ObjectSnap(val dx: Float, val dy: Float, val guideX: Float? = null, val guideY: Float? = null,
    val alignmentX: AlignmentGuide? = null, val alignmentY: AlignmentGuide? = null,
    val equalGuides: EqualGuides = EqualGuides())

/**
 * Uses vertex, paper, equal gap, object and page priority with translated edges and centres. For a selection that
 * mixes shapes and other ink, the shapes' edges and centres are aligned; the whole selection is still kept on the page.
 */
fun snapObjectMove(strokes: List<Ink>, selection: Set<Int>, dx: Float, dy: Float,
    thresholdX: Float, thresholdY: Float, pageSize: PageSize = PageSize(), paper: PaperSnapGeometry? = null,
    visible: SelectionBounds? = null): ObjectSnap {
    val box = selectionBounds(strokes, selection) ?: return ObjectSnap(dx, dy)
    val members = withContents(strokes, selection)
    // In a mixed selection the shapes decide the alignment, not the handwriting around them.
    val shapes = members.filter { strokes.getOrNull(it)?.let { ink -> ink.shape != null || ink.isFramedTape } == true }.toSet()
    val anchorBox = if (shapes.isNotEmpty() && shapes.size < members.size) selectionBounds(strokes, shapes) ?: box else box
    val moved = anchorBox.translated(dx, dy)
    val snap = alignToTargets(moved.alignmentAnchors(), moved, strokes, members,
        thresholdX, thresholdY, pageSize, paper)
    val targets = if (members.any { strokes[it].isAlignmentObject() })
        alignmentObjects(strokes, members, visible).map { it.second } else emptyList()
    var equalX = if (snap.xTier > 1) equalSpacingDelta(moved.translated(0f, snap.dy), targets, true, thresholdX) {
        abs(box.clampTranslation(dx + it, dy).first - dx - it) < 1e-6f
    } else null
    var equalY = if (snap.yTier > 1) equalSpacingDelta(moved.translated(equalX ?: snap.dx, 0f), targets, false, thresholdY) {
        abs(box.clampTranslation(dx, dy + it).second - dy - it) < 1e-6f
    } else null
    var (clampedX, clampedY) = box.clampTranslation(dx + (equalX ?: snap.dx), dy + (equalY ?: snap.dy))
    // Dropping an invalid row match can invalidate the perpendicular column once more.
    repeat(2) {
        if (equalX != null && equalSpacingGuides(anchorBox.translated(clampedX, clampedY), targets, true).isEmpty()) {
            equalX = null
            clampedX = box.clampTranslation(dx + snap.dx, clampedY).first
        }
        if (equalY != null && equalSpacingGuides(anchorBox.translated(clampedX, clampedY), targets, false).isEmpty()) {
            equalY = null
            clampedY = box.clampTranslation(clampedX, dy + snap.dy).second
        }
    }
    var x = snap.x?.takeIf { equalX == null && abs(clampedX - dx - snap.dx) < 1e-6f }
    var y = snap.y?.takeIf { equalY == null && abs(clampedY - dy - snap.dy) < 1e-6f }
    if ((snap.xTier == 0 || paper?.isometric == true && snap.xTier == 1) && (x == null || y == null)) {
        val (freeX,freeY) = box.clampTranslation(dx,dy)
        return ObjectSnap(freeX,freeY)
    }
    val final = anchorBox.translated(clampedX, clampedY)
    // A perpendicular snap can move a short object out of the reference row. Recheck the final row.
    val spacing = (if (equalX != null) equalSpacingGuides(final, targets, true) else emptyList()) +
        (if (equalY != null) equalSpacingGuides(final, targets, false) else emptyList())
    x = x?.withMovingSpan(final, true); y = y?.withMovingSpan(final, false)
    return ObjectSnap(clampedX, clampedY, x?.coordinate, y?.coordinate, x, y, EqualGuides(spacing = spacing))
}

data class ObjectResizeSnap(val bounds: SelectionBounds, val alignmentX: AlignmentGuide? = null,
    val alignmentY: AlignmentGuide? = null, val equalGuides: EqualGuides = EqualGuides())

/** Snap only the dragged edge/corner, then reapply the existing resize and page limits. */
fun snapObjectResize(strokes: List<Ink>, selection: Set<Int>, proposed: SelectionBounds, corner: Int,
    edge: Int, keepAspect: Boolean, thresholdX: Float, thresholdY: Float,
    pageSize: PageSize = PageSize(), paper: PaperSnapGeometry? = null, visible: SelectionBounds? = null,
    draggedWidth: Boolean? = null, frameBounds: SelectionBounds? = null): ObjectResizeSnap {
    val box = frameBounds ?: selectionBounds(strokes, selection) ?: return ObjectResizeSnap(proposed)
    val right = corner == 1 || corner == 2
    val bottom = corner >= 2
    val point = if (edge >= 0) InkPoint(if (edge == 3) proposed.minX else proposed.maxX,
        if (edge == 0) proposed.minY else proposed.maxY)
        else InkPoint(if (right) proposed.maxX else proposed.minX, if (bottom) proposed.maxY else proposed.minY)
    val allowX = edge < 0 || edge == 1 || edge == 3
    val allowY = edge < 0 || edge == 0 || edge == 2
    val snap = alignToTargets(listOf(point), proposed, strokes, withContents(strokes, selection),
        thresholdX, thresholdY, pageSize, paper, allowX, allowY)
    val members = withContents(strokes, selection)
    val targets = if (members.any { strokes[it].isAlignmentObject() })
        alignmentObjects(strokes, members, visible).map { it.second } else emptyList()
    fun sizedPoint(size: Float, width: Boolean): InkPoint {
        val sign = if (width) { if (edge == 3 || edge < 0 && !right) -1 else 1 }
            else if (edge == 0 || edge < 0 && !bottom) -1 else 1
        return if (width) point.copy(x = point.x + sign * (size - proposed.extent(true)))
            else point.copy(y = point.y + sign * (size - proposed.extent(false)))
    }
    fun fits(size: Float, width: Boolean): Boolean {
        var at = sizedPoint(size, width)
        if (keepAspect && edge < 0) {
            val ax = if (right) box.minX else box.maxX
            val ay = if (bottom) box.minY else box.maxY
            val factor = size / proposed.extent(width)
            at = InkPoint(ax + (point.x - ax) * factor, ay + (point.y - ay) * factor)
        }
        val resized = objectResizeBounds(box, corner, edge, at, keepAspect)
        return abs(resized.extent(width) - size) < 1e-6f
    }
    var sizeX = if (allowX && snap.xTier > 1) closestSizeMatch(proposed.extent(true), thresholdX, targets, true) { fits(it, true) } else null
    var sizeY = if (allowY && snap.yTier > 1) closestSizeMatch(proposed.extent(false), thresholdY, targets, false) { fits(it, false) } else null
    if (keepAspect && edge < 0) {
        // A corner or scale gesture chooses one dimension. Coupled vertex/grid snaps retain priority.
        if (minOf(snap.xTier, snap.yTier) <= 1) { sizeX = null; sizeY = null }
        else {
            val width = draggedWidth ?: (sizeX != null && (sizeY == null ||
                abs(sizeX.delta / thresholdX) <= abs(sizeY.delta / thresholdY)))
            if (width) sizeY = null else sizeX = null
        }
    }
    val dx = sizeX?.let { sizedPoint(it.extent, true).x - point.x } ?: snap.dx
    val dy = sizeY?.let { sizedPoint(it.extent, false).y - point.y } ?: snap.dy
    val xTier = if (sizeX != null) 3 else snap.xTier * 2
    val yTier = if (sizeY != null) 3 else snap.yTier * 2
    var to = point.copy(x = point.x + dx, y = point.y + dy)
    if (keepAspect && edge < 0) {
        val ax = if (right) box.minX else box.maxX; val ay = if (bottom) box.minY else box.maxY
        val width = point.x - ax; val height = point.y - ay
        val useX = (sizeX != null || snap.x != null) && (sizeY == null && snap.y == null || xTier < yTier ||
            xTier == yTier && abs(dx / thresholdX) <= abs(dy / thresholdY))
        val factor = if (useX && abs(width) > 1e-6f) (to.x - ax) / width
            else if ((sizeY != null || snap.y != null) && abs(height) > 1e-6f) (to.y - ay) / height else 1f
        to = InkPoint(ax + width * factor, ay + height * factor)
    }
    val bounds = objectResizeBounds(box, corner, edge, to, keepAspect)
    val finalX = if (edge == 3 || edge < 0 && !right) bounds.minX else bounds.maxX
    val finalY = if (edge == 0 || edge < 0 && !bottom) bounds.minY else bounds.maxY
    var x = snap.x?.takeIf { sizeX == null && abs(it.coordinate - finalX) < 1e-6f }
    var y = snap.y?.takeIf { sizeY == null && abs(it.coordinate - finalY) < 1e-6f }
    if (snap.xTier == 0 && (x == null || y == null) || paper?.isometric == true && snap.xTier == 1 && (x == null || y == null))
        return ObjectResizeSnap(proposed)
    x = x?.withMovingSpan(bounds, true); y = y?.withMovingSpan(bounds, false)
    val sizes = listOfNotNull(sizeX?.takeIf { abs(bounds.extent(true) - it.extent) < 1e-6f }
        ?.let { SizeGuide(bounds.sizeMarker(true), it.marker, true) },
        sizeY?.takeIf { abs(bounds.extent(false) - it.extent) < 1e-6f }
            ?.let { SizeGuide(bounds.sizeMarker(false), it.marker, false) })
    return ObjectResizeSnap(bounds, x, y, EqualGuides(sizes = sizes))
}

/** Ratio-locked side handles keep the opposite side and the perpendicular centre fixed. */
internal fun objectResizeBounds(box: SelectionBounds, corner: Int, edge: Int, to: InkPoint,
    keepAspect: Boolean): SelectionBounds {
    if (edge < 0) return resizedBounds(box, corner, to, keepAspect)
    val stretched = edgeResizedBounds(box, edge, to)
    if (!keepAspect || box.extent(true) < 1e-6f || box.extent(false) < 1e-6f) return stretched
    val width = edge == 1 || edge == 3
    val farSide = edge == 1 || edge == 2
    val anchor = if (farSide) box.start(width) else box.end(width)
    val center = (box.start(!width) + box.end(!width)) / 2
    val mainLimit = (if (farSide) 1f - anchor else anchor) / box.extent(width)
    val crossLimit = 2 * minOf(center, 1f - center) / box.extent(!width)
    val maximum = minOf(SelectionBounds.MAX_SCALE, mainLimit, crossLimit)
    val factor = (stretched.extent(width) / box.extent(width))
        .coerceIn(minOf(SelectionBounds.MIN_SCALE, maximum), maximum)
    val size = box.extent(width) * factor
    val half = box.extent(!width) * factor / 2
    val start = if (farSide) anchor else anchor - size
    val end = if (farSide) anchor + size else anchor
    return if (width) SelectionBounds(start, center - half, end, center + half)
        else SelectionBounds(center - half, start, center + half, end)
}

/** The legacy scale handle is anchored at top-left and must retain [SelectionBounds.clampScale]. */
fun snapObjectScale(strokes: List<Ink>, selection: Set<Int>, scale: Float, thresholdX: Float, thresholdY: Float,
    pageSize: PageSize = PageSize(), paper: PaperSnapGeometry? = null,
    visible: SelectionBounds? = null): ObjectResizeSnap {
    val box = selectionBounds(strokes, selection) ?: return ObjectResizeSnap(SelectionBounds(0f,0f,0f,0f))
    return snapObjectResize(strokes, selection, box.scaled(box.clampScale(scale)), 2, -1, true,
        thresholdX, thresholdY, pageSize, paper, visible)
}

private fun AlignmentGuide.withMovingSpan(box: SelectionBounds, vertical: Boolean): AlignmentGuide {
    if (kind == AlignmentTargetKind.PAGE_EDGE || kind == AlignmentTargetKind.PAGE_CENTRE) return this
    val source = alignmentSpan(box, vertical, coordinate)
    val target = targetBounds?.let { alignmentSpan(it, vertical, coordinate) } ?: source
    return copy(start = minOf(source.first,target.first), end = maxOf(source.second,target.second))
}
