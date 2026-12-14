package com.opennote.app

import kotlin.math.abs
import kotlin.math.hypot

/** A held closed pen loop only becomes a lasso when it encloses selectable, visible content. */
fun circleLassoSelection(strokes: List<Ink>, loop: List<InkPoint>, pageSize: PageSize,
    options: SelectionOptions = SelectionOptions()): Set<Int> {
    if (loop.size < 8) return emptySet()
    val width = (loop.maxOf { it.x } - loop.minOf { it.x }) * pageSize.width
    val height = (loop.maxOf { it.y } - loop.minOf { it.y }) * pageSize.height
    if (width < 20f || height < 20f) return emptySet()
    val first = loop.first(); val last = loop.last()
    val gap = hypot((last.x - first.x) * pageSize.width, (last.y - first.y) * pageSize.height)
    if (gap > minOf(24f, hypot(width, height) * 0.18f)) return emptySet()
    val area = abs(loop.indices.sumOf { i ->
        val a = loop[i]; val b = loop[(i + 1) % loop.size]
        (a.x.toDouble() * b.y - b.x.toDouble() * a.y)
    }) * pageSize.width * pageSize.height / 2
    if (area < 100.0) return emptySet()
    return selectByLasso(strokes, loop, options) - hiddenByFoldedStickies(strokes)
}
