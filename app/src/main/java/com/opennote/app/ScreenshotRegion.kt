package com.opennote.app

import kotlin.math.roundToInt

/** Switching preview shape never loses the original freeform outline. */
fun screenshotOutline(original: List<InkPoint>, rectangle: Boolean): List<InkPoint> =
    if (!rectangle || original.isEmpty()) original else objectPoints(original.minOf { it.x }, original.minOf { it.y },
        original.maxOf { it.x }, original.maxOf { it.y })

/** Cropped raster geometry in page coordinates, bounded independently of full-page zoom. */
data class ScreenshotRegion(val outline: List<InkPoint>, val left: Float, val top: Float,
    val right: Float, val bottom: Float, val pixelsPerUnit: Float, val width: Int, val height: Int) {
    companion object {
        fun create(outline: List<InkPoint>, pageSize: PageSize, screenScale: Float): ScreenshotRegion {
            require(outline.size >= 3 && outline.all { it.x.isFinite() && it.y.isFinite() }) { "Draw a screenshot region" }
            require(screenScale.isFinite() && screenScale > 0f)
            val points = outline.map { InkPoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }
            val left = points.minOf { it.x }; val right = points.maxOf { it.x }
            val top = points.minOf { it.y }; val bottom = points.maxOf { it.y }
            val w = (right - left) * pageSize.width; val h = (bottom - top) * pageSize.height
            val area = kotlin.math.abs(points.indices.sumOf { i ->
                val a = points[i]; val b = points[(i + 1) % points.size]
                a.x.toDouble() * b.y - b.x.toDouble() * a.y
            })
            require(w >= 1f && h >= 1f && area > 1e-8) { "Draw a larger screenshot region" }
            // Approximately twice screen resolution, capped at 4096 pixels per side (64 MiB).
            val scale = minOf(screenScale * 2, 4096f / maxOf(w, h))
            return ScreenshotRegion(points, left, top, right, bottom, scale,
                (w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
        }
    }
}

/** A selection screenshot captures the page at its bounds, including the stroke's visible edge. */
fun selectionScreenshotOutline(strokes: List<Ink>, selection: Set<Int>, pageSize: PageSize): List<InkPoint>? {
    val visible = selection - hiddenByFoldedStickies(strokes)
    val box = selectionBounds(strokes, visible) ?: return null
    val pad = visible.mapNotNull { strokes.getOrNull(it) }.maxOfOrNull {
        if (it.tool == InkTool.PEN || it.tool == InkTool.HIGHLIGHTER || it.tool.isShape) it.width / 2 else 0f
    } ?: 0f
    val x = (pad + 1) / pageSize.width; val y = (pad + 1) / pageSize.height
    return objectPoints((box.minX - x).coerceAtLeast(0f), (box.minY - y).coerceAtLeast(0f),
        (box.maxX + x).coerceAtMost(1f), (box.maxY + y).coerceAtMost(1f))
}

/** Resolve folded-note visibility before excluding background layers. */
fun screenshotStrokes(page: NoteDocument, includeBackground: Boolean): List<Ink> =
    page.shownStrokes().filter { includeBackground || !it.isBackground }
