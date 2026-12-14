package com.opennote.app

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Page-unit geometry shared by paper rendering and alignment; ruled paper has no lattice. */
data class PaperSnapGeometry(
    val template: PageTemplate, val pageSize: PageSize,
    val origin: InkPoint, val stepX: Float, val stepY: Float,
    val columns: Int, val rows: Int
) {
    val xs: List<Float> get() = List(columns) { origin.x + it * stepX }
    val ys: List<Float> get() = List(rows) { origin.y + it * stepY }
    val isometric: Boolean get() = template == PageTemplate.ISOMETRIC

    /** Isometric points are coupled: independent axis snaps would land between lattice nodes. */
    fun nearbyLatticePoints(point: InkPoint, thresholdX: Float, thresholdY: Float): List<InkPoint> {
        if (!isometric) return emptyList()
        val x = point.x * pageSize.width; val y = point.y * pageSize.height
        val first = ceil((x - thresholdX * pageSize.width) / stepX).toInt().coerceAtLeast(0)
        val last = floor((x + thresholdX * pageSize.width) / stepX).toInt().coerceAtMost(columns - 1)
        return (first..last).mapNotNull { column ->
            val offset = (column % 2) * stepY / 2f
            val row = ((y - offset) / stepY).roundToInt()
            val py = row * stepY + offset
            if (py !in 0f..pageSize.height || kotlin.math.abs(py - y) > thresholdY * pageSize.height) null
            else InkPoint(column * stepX / pageSize.width, py / pageSize.height)
        }
    }
}

fun paperSnapGeometry(template: PageTemplate, paper: PaperStyle, page: PageSize): PaperSnapGeometry? {
    val step = 24f * paper.spacing
    if (!step.isFinite() || step <= 0f) return null
    return when (template) {
        PageTemplate.GRID, PageTemplate.DOTTED -> PaperSnapGeometry(template, page, InkPoint(step, step), step, step,
            (ceil(page.width / step).toInt() - 1).coerceAtLeast(0),
            (ceil(page.height / step).toInt() - 1).coerceAtLeast(0))
        PageTemplate.ENGINEERING -> {
            val fine = step * .6f
            val (left, columns) = wholeGrid(page.width, 40f, fine, 5)
            val (top, rows) = wholeGrid(page.height, 40f, fine, 5)
            PaperSnapGeometry(template, page, InkPoint(left, top), fine, fine, columns + 1, rows + 1)
        }
        PageTemplate.ISOMETRIC -> PaperSnapGeometry(template, page, InkPoint(0f, 0f), step * 1.5f * sqrt(3f) / 2f,
            step * 1.5f, ceil(page.width / (step * 1.5f * sqrt(3f) / 2f)).toInt(), ceil(page.height / (step * 1.5f)).toInt())
        else -> null
    }
}
