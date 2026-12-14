package com.opennote.app

import kotlin.math.abs

data class SpacingGuide(val from: InkPoint, val to: InkPoint)
data class SizeGuide(val moving: InkPoint, val target: InkPoint, val width: Boolean)
data class EqualGuides(val spacing: List<SpacingGuide> = emptyList(), val sizes: List<SizeGuide> = emptyList())

private const val EQUAL_EPSILON = 1e-5f

internal fun SelectionBounds.start(x: Boolean) = if (x) minX else minY
internal fun SelectionBounds.end(x: Boolean) = if (x) maxX else maxY
internal fun SelectionBounds.extent(x: Boolean) = end(x) - start(x)

private fun sameRow(a: SelectionBounds, b: SelectionBounds, x: Boolean): Boolean {
    val smaller = minOf(a.extent(!x), b.extent(!x))
    return smaller > EQUAL_EPSILON &&
        minOf(a.end(!x), b.end(!x)) - maxOf(a.start(!x), b.start(!x)) >= smaller * .5f
}

private fun row(moving: SelectionBounds, targets: List<SelectionBounds>, x: Boolean) =
    targets.filter { sameRow(it, moving, x) }
        .sortedWith(compareBy({ it.start(x) }, { it.end(x) }, { it.start(!x) }, { it.end(!x) }))

internal fun equalSpacingDelta(moving: SelectionBounds, targets: List<SelectionBounds>, x: Boolean,
    threshold: Float, canMove: (Float) -> Boolean): Float? {
    val row = row(moving, targets, x)
    val left = row.filter { it.end(x) <= moving.start(x) + threshold }.maxOfOrNull { it.end(x) }
    val right = row.firstOrNull { it.start(x) >= moving.end(x) - threshold }?.start(x)
    val existing = row.zipWithNext().mapNotNull { (a, b) ->
        (b.start(x) - a.end(x)).takeIf { it > EQUAL_EPSILON && sameRow(a, b, x) }
    }
    val start = moving.start(x)
    val end = moving.end(x)
    val candidates = buildList {
        if (left != null && right != null) {
            val gap = (right - left - moving.extent(x)) / 2
            if (gap > EQUAL_EPSILON) add(left + gap - start)
        }
        for (gap in existing) {
            if (left != null) add(left + gap - start)
            if (right != null) add(right - gap - end)
        }
    }
    return candidates.asSequence().filter { delta ->
        abs(delta) <= threshold && canMove(delta) &&
            row.none { it.start(x) < end + delta - EQUAL_EPSILON && it.end(x) > start + delta + EQUAL_EPSILON }
    }.sortedWith(compareBy({ abs(it) }, { it })).firstOrNull { delta ->
        equalSpacingGuides(moving.translated(if (x) delta else 0f, if (x) 0f else delta), targets, x).isNotEmpty()
    }
}

internal fun equalSpacingGuides(moving: SelectionBounds, targets: List<SelectionBounds>, x: Boolean): List<SpacingGuide> {
    val neighbours = row(moving, targets, x).toMutableList()
    val insert = neighbours.indexOfFirst { it.start(x) > moving.start(x) }.let { if (it < 0) neighbours.size else it }
    neighbours.add(insert, moving)
    val gaps = neighbours.zipWithNext().mapIndexedNotNull { index, (a, b) ->
        val gap = b.start(x) - a.end(x)
        if (gap <= EQUAL_EPSILON || !sameRow(a, b, x)) return@mapIndexedNotNull null
        val cross = (maxOf(a.start(!x), b.start(!x)) + minOf(a.end(!x), b.end(!x))) / 2
        val from = if (x) InkPoint(a.end(x), cross) else InkPoint(cross, a.end(x))
        val to = if (x) InkPoint(b.start(x), cross) else InkPoint(cross, b.start(x))
        Triple(gap, SpacingGuide(from, to), index == insert || index == insert - 1)
    }
    val matching = gaps.filter { it.third }.map { it.first }.filter { gap ->
        gaps.count { abs(it.first - gap) <= EQUAL_EPSILON } >= 2
    }
    return gaps.filter { gap -> matching.any { abs(it - gap.first) <= EQUAL_EPSILON } }.map { it.second }
}

internal data class EqualSizeMatch(val extent: Float, val marker: InkPoint, val delta: Float)

internal fun SelectionBounds.sizeMarker(width: Boolean) =
    if (width) InkPoint((minX + maxX) / 2, minY) else InkPoint(maxX, (minY + maxY) / 2)

internal fun closestSizeMatch(extent: Float, threshold: Float, targets: List<SelectionBounds>, width: Boolean,
    fits: (Float) -> Boolean): EqualSizeMatch? {
    if (extent <= EQUAL_EPSILON || threshold <= 0f) return null
    return targets.asSequence().map { it to it.extent(width) }
        .filter { (_, size) -> size > EQUAL_EPSILON && abs(size - extent) <= threshold && fits(size) }
        .map { (box, size) -> EqualSizeMatch(size, box.sizeMarker(width), size - extent) }
        .minWithOrNull(compareBy({ abs(it.delta) }, { it.marker.x }, { it.marker.y }, { it.extent }))
}
