package com.opennote.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

/** How neighbouring pages sit on screen, which decides where a selection can be dragged to. */
internal enum class PageArrangement { VERTICAL, HORIZONTAL, TWO_PAGES }

/** The side of the current page that a dragged selection left through. */
internal enum class PageExit { TOP, BOTTOM, LEFT, RIGHT }

/** The page next to [index] on the [exit] side, or null at the notebook's ends or when no page is there. */
internal fun neighbourPage(index: Int, pageCount: Int, arrangement: PageArrangement, exit: PageExit): Int? {
    val target = when (arrangement) {
        PageArrangement.VERTICAL -> when (exit) {
            PageExit.TOP -> index - 1
            PageExit.BOTTOM -> index + 1
            else -> return null
        }
        PageArrangement.HORIZONTAL -> when (exit) {
            PageExit.LEFT -> index - 1
            PageExit.RIGHT -> index + 1
            else -> return null
        }
        // Spreads of two: the left page is even, the right page odd.
        PageArrangement.TWO_PAGES -> when (exit) {
            PageExit.TOP -> index - 2
            PageExit.BOTTOM -> index + 2
            PageExit.LEFT -> if (index % 2 == 1) index - 1 else return null
            PageExit.RIGHT -> if (index % 2 == 0) index + 1 else return null
        }
    }
    return target.takeIf { it in 0 until pageCount }
}

/**
 * Which side of the page the pointer left through, if it is more than [margin] page units outside.
 * [x] and [y] are in physical page units of a page of [size].
 */
internal fun pageExit(x: Float, y: Float, size: PageSize, margin: Float): PageExit? {
    val beyond = listOf(
        PageExit.TOP to -y - margin,
        PageExit.BOTTOM to y - size.height - margin,
        PageExit.LEFT to -x - margin,
        PageExit.RIGHT to x - size.width - margin,
    ).filter { it.second > 0f }
    return beyond.maxByOrNull { it.second }?.first
}

/**
 * Where a selection whose top-left corner is at ([left], [top]) in physical units of the current page
 * lands on the neighbouring page reached through [exit]. Pages shown one after another are drawn at
 * the same width (vertical) or height (side by side), separated by [gap] units of the current page.
 * Returns the top-left corner in the target page's normalized coordinates (not yet clamped).
 */
internal fun crossPagePlacement(left: Float, top: Float, from: PageSize, to: PageSize, exit: PageExit, gap: Float): InkPoint {
    return when (exit) {
        PageExit.BOTTOM, PageExit.TOP -> {
            val scale = to.width / from.width
            val y = if (exit == PageExit.BOTTOM) (top - from.height - gap) * scale else to.height + (top + gap) * scale
            InkPoint(left * scale / to.width, y / to.height)
        }
        PageExit.RIGHT, PageExit.LEFT -> {
            val scale = to.height / from.height
            val x = if (exit == PageExit.RIGHT) (left - from.width - gap) * scale else to.width + (left + gap) * scale
            InkPoint(x / to.width, top * scale / to.height)
        }
    }
}

/** Re-expresses ink drawn on a page of [from] size on a page of [to] size, keeping its physical size. */
internal fun Ink.reframed(from: PageSize, to: PageSize): Ink {
    if (from == to) return this
    fun move(point: InkPoint) = point.copy(x = point.x * from.width / to.width, y = point.y * from.height / to.height)
    return withMappedStickyFrame(copy(points = points.map(::move),
        shape = shape?.let { it.copy(controls = it.controls.map(::move)) }), ::move)
}

/**
 * Moves the strokes at [indices] of [source] onto [target], with their top-left corner at
 * ([left], [top]) in the target's normalized coordinates. The selection keeps its physical size,
 * shrinking only when it would not fit, and is kept inside the target page.
 * Returns the changed source and target pages and the moved strokes' indices on the target,
 * or null when nothing can be moved.
 */
internal fun transferObjects(source: NoteDocument, target: NoteDocument, indices: Set<Int>,
    left: Float, top: Float): Triple<NoteDocument, NoteDocument, Set<Int>>? {
    val moving = indices.sorted().mapNotNull { source.strokes.getOrNull(it) }
    if (moving.isEmpty() || moving.any { it.locked || it.isBackground }) return null
    val reframed = moving.map { it.reframed(source.pageSize, target.pageSize) }
    val box = selectionBounds(reframed, reframed.indices.toSet()) ?: return null
    val width = box.maxX - box.minX
    val height = box.maxY - box.minY
    val scale = minOf(1f, if (width > 1f) 1f / width else 1f, if (height > 1f) 1f / height else 1f)
    val (dx, dy) = box.scaled(scale).clampTranslation(left - box.minX, top - box.minY)
    val placed = reframed.map { it.transformed(box, scale, dx, dy) }
    val start = target.strokes.size
    return Triple(source.erase(indices), target.addAll(placed), (start until start + placed.size).toSet())
}

/**
 * A selection being dragged over another page in continuous view. It is drawn as a ghost under the finger,
 * above all sheets, so it can cross the gap between pages.
 */
internal data class CrossPageDrag(
    val strokes: List<Ink>,
    /** Size of the page the strokes come from (their normalized coordinates refer to it). */
    val pageSize: PageSize,
    /** Where the finger took hold of the selection, in the source page's units. */
    val grab: InkPoint,
    /** Finger position in root coordinates. */
    val pointer: Offset,
    /** Screen pixels per page unit under the finger: the target page's, or the source page's over a gap. */
    val scale: Float,
    /** Page that receives the selection on release, or -1 while over a gap. */
    val target: Int,
    /** The target sheet's visible bounds in root coordinates, for its highlight. */
    val targetBounds: Rect? = null,
)

/** A viewport drawing a page of [page] size at [scale] px per unit with its top-left corner at ([left], [top]). */
internal fun placedViewport(page: PageSize, width: Float, height: Float, scale: Float, left: Float, top: Float): PageViewport {
    val base = PageViewport(width, height, pageSize = page)
    val placed = base.copy(zoom = scale / base.fitScale)
    return placed.copy(panX = left - (width - page.width * scale) / 2, panY = top - placed.restTop)
}

/**
 * Top-left corner (target-normalized) that keeps the point held at [grab] (source units) under the finger at
 * [finger] (target-normalized). The selection keeps its physical size, so offsets are in page units.
 */
internal fun landingUnderFinger(finger: InkPoint, target: PageSize, grab: InkPoint,
    boxLeft: Float, boxTop: Float, source: PageSize): InkPoint {
    val offsetX = grab.x - boxLeft * source.width
    val offsetY = grab.y - boxTop * source.height
    return InkPoint((finger.x * target.width - offsetX) / target.width, (finger.y * target.height - offsetY) / target.height)
}

/** Auto-scroll step (px per frame) when [position] is within [edge] px of [start] or [end]; 0 elsewhere. */
internal fun edgeScrollSpeed(position: Float, start: Float, end: Float, edge: Float, maximum: Float): Float = when {
    edge <= 0f || end - start <= 2 * edge -> 0f
    position < start + edge -> -maximum * ((start + edge - position) / edge).coerceIn(0f, 1f)
    position > end - edge -> maximum * ((position - (end - edge)) / edge).coerceIn(0f, 1f)
    else -> 0f
}

/** Single-page view: the selection is held at the top (-1) or bottom (1) edge, [steps] pages chosen so far. */
internal data class EdgeHold(val direction: Int, val steps: Int = 0)
internal const val EDGE_HOLD_MS = 600L
/** [SelectionDrag.transferPage] while the ghost is between pages: releasing there keeps the selection on its page. */
internal const val GHOST_ONLY = -2
