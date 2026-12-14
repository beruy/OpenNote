package com.opennote.app

import kotlin.math.abs

internal data class FrameResizeSnap(val shape: ShapeSpec, val guide: ShapePointSnap,
    val equalGuides: EqualGuides = EqualGuides())

/** Share resize priorities with objects while retaining the shape's rotated, opposite-corner anchor. */
internal fun snapFrameResize(strokes: List<Ink>, index: Int, handle: Int, raw: InkPoint, keepAspect: Boolean,
    thresholdX: Float, thresholdY: Float, page: PageSize, paper: PaperSnapGeometry?, visible: SelectionBounds?): FrameResizeSnap {
    val ink = strokes[index]
    val shape = requireNotNull(ink.shape)
    val corners = shape.frameCorners(page)
    val fixed = corners[(handle + 2) % 4]
    fun resized(at: InkPoint): ShapeSpec {
        val next = shape.moveHandle(handle, at, ink.width, page, keepAspect)
        // Aspect adjustment changes the local frame centre. Restore its fixed world corner afterwards.
        val anchor = next.frameCorners(page)[(handle + 2) % 4]
        return next.copy(controls = next.controls.map { it.copy(x = it.x + fixed.x - anchor.x, y = it.y + fixed.y - anchor.y) })
    }
    val proposed = resized(raw)
    val draggedWidth = abs((raw.x - corners[handle].x) * page.width) >= abs((raw.y - corners[handle].y) * page.height)
    if (abs(shape.rotation) < 1e-6f &&
        (raw.x - fixed.x) * (corners[handle].x - fixed.x) > 0f &&
        (raw.y - fixed.y) * (corners[handle].y - fixed.y) > 0f) {
        val snapped = snapObjectResize(strokes, setOf(index), proposed.menuBounds(page), handle, -1, keepAspect,
            thresholdX, thresholdY, page, paper, visible, draggedWidth, shape.menuBounds(page))
        if (snapped.alignmentX == null && snapped.alignmentY == null && snapped.equalGuides.sizes.isEmpty())
            return FrameResizeSnap(proposed, ShapePointSnap(raw))
        val box = snapped.bounds
        val at = InkPoint(if (handle == 1 || handle == 2) box.maxX else box.minX, if (handle >= 2) box.maxY else box.minY)
        val result = shape.moveHandle(handle, at, ink.width, page, false)
        return FrameResizeSnap(result, ShapePointSnap(at, snapped.alignmentX?.coordinate, snapped.alignmentY?.coordinate,
            snapped.alignmentX, snapped.alignmentY), snapped.equalGuides)
    }
    val alignment = alignToTargets(listOf(raw), proposed.menuBounds(page), strokes, withContents(strokes, setOf(index)),
        thresholdX, thresholdY, page, paper)
    val alignedPoint = raw.copy(x = raw.x + alignment.dx, y = raw.y + alignment.dy)
    val aligned = resized(alignedPoint)
    fun fallback() = FrameResizeSnap(aligned, ShapePointSnap(alignedPoint, alignment.x?.coordinate,
        alignment.y?.coordinate, alignment.x, alignment.y))
    // A rotated frame couples the axes, so a lattice/vertex constraint retains the complete point.
    if (minOf(alignment.xTier, alignment.yTier) <= 1) return fallback()
    val targets = alignmentObjects(strokes, withContents(strokes, setOf(index)), visible).map { it.second }
    val box = proposed.menuBounds(page)
    var width = closestSizeMatch(box.extent(true), thresholdX, targets, true) { true }
    var height = closestSizeMatch(box.extent(false), thresholdY, targets, false) { true }
    if (keepAspect) {
        if (draggedWidth) height = null else width = null
    }
    if (width == null && height == null) return fallback()
    var at: InkPoint
    if (keepAspect) {
        val factor = width?.let { it.extent / box.extent(true) } ?: (height!!.extent / box.extent(false))
        val moving = proposed.frameCorners(page)[handle]
        at = InkPoint(fixed.x + (moving.x - fixed.x) * factor, fixed.y + (moving.y - fixed.y) * factor)
    } else {
        // Frame extents are piecewise linear in the dragged world point. Solve their local Jacobian.
        val step = 1e-4f
        val bx = shape.moveHandle(handle, raw.copy(x = raw.x + step), ink.width, page).menuBounds(page)
        val by = shape.moveHandle(handle, raw.copy(y = raw.y + step), ink.width, page).menuBounds(page)
        val wx = (bx.extent(true) - box.extent(true)) / step
        val wy = (by.extent(true) - box.extent(true)) / step
        val hx = (bx.extent(false) - box.extent(false)) / step
        val hy = (by.extent(false) - box.extent(false)) / step
        val determinant = wx * hy - wy * hx
        if (width != null && height != null && abs(determinant) > 1e-4f) {
            at = InkPoint(raw.x + (width.delta * hy - height.delta * wy) / determinant,
                raw.y + (height.delta * wx - width.delta * hx) / determinant)
        } else {
            val useWidth = width != null && (height == null || abs(width.delta / thresholdX) <= abs(height.delta / thresholdY))
            val dx = if (useWidth) wx else hx
            val dy = if (useWidth) wy else hy
            val delta = if (useWidth) width!!.delta else height!!.delta
            val squared = dx * dx + dy * dy
            if (squared < 1e-6f) return fallback()
            at = InkPoint(raw.x + delta * dx / squared, raw.y + delta * dy / squared)
            if (useWidth) height = null else width = null
        }
    }
    if (at.x !in 0f..1f || at.y !in 0f..1f) return fallback()
    val result = shape.moveHandle(handle, at, ink.width, page, false)
    val final = result.menuBounds(page)
    val sizes = listOfNotNull(width?.takeIf { abs(final.extent(true) - it.extent) < 1e-5f }
        ?.let { SizeGuide(final.sizeMarker(true), it.marker, true) },
        height?.takeIf { abs(final.extent(false) - it.extent) < 1e-5f }
            ?.let { SizeGuide(final.sizeMarker(false), it.marker, false) })
    if (sizes.isEmpty()) return fallback()
    return FrameResizeSnap(result, ShapePointSnap(at), EqualGuides(sizes = sizes))
}
