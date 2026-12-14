package com.opennote.app

import java.util.Locale
import kotlin.math.abs

/** Only explicit cleanup commands bypass the question/answer service; never interpret its answer as an edit. */
fun isMagicCleanupRequest(question: String): Boolean = question.trim().lowercase(Locale.ROOT)
    .trimEnd('.', '!', '?').replace(Regex("\\s+"), " ") in setOf(
        "clean the area", "clean the area, please", "clean this area", "clear the area",
        "clean the selected area", "clear the selected area", "clean selection", "clear selection", "remove the scribble",
        "alanı temizle", "bu alanı temizle", "seçili alanı temizle", "seçilen alanı temizle",
        "seçili alanı temizler misin", "lütfen seçili alanı temizle", "karalamayı sil", "karalamayı temizle", "karalamayı kaldır")

/** Cut editable freehand centerlines at polygon intersections; preserve all other layers and outside fragments. */
fun NoteDocument.cleanMagicArea(outline: List<InkPoint>, indices: Set<Int>? = null): NoteDocument {
    if (outline.size < 3 || outline.any { !it.x.isFinite() || !it.y.isFinite() || it.x !in 0f..1f || it.y !in 0f..1f }) return this
    val area = outline.indices.sumOf { i ->
        val a = outline[i]; val b = outline[(i + 1) % outline.size]
        a.x.toDouble() * b.y - b.x.toDouble() * a.y
    }
    if (abs(area) < 1e-8) return this
    val hidden = hiddenByFoldedStickies(strokes)
    val changes = strokes.mapIndexedNotNull { index, ink ->
        if (index in hidden || indices != null && index !in indices || ink.locked || ink.isBackground ||
            ink.tool != InkTool.PEN && ink.tool != InkTool.HIGHLIGHTER || ink.points.isEmpty()) null
        else index to ink.outsideMagicArea(outline)
    }.toMap()
    return replaceFragments(changes)
}

private fun Ink.outsideMagicArea(polygon: List<InkPoint>): List<Ink> {
    fun inside(point: InkPoint): Boolean = insidePolygon(point, polygon)
    if (points.size == 1) return if (inside(points.first())) emptyList() else listOf(this)
    val fragments = mutableListOf<Ink>()
    var run = mutableListOf<InkPoint>()
    var removed = false
    fun finish() { if (run.isNotEmpty()) { fragments += copy(points = run.toList()); run = mutableListOf() } }
    points.zipWithNext().forEach { (a, b) ->
        val dx = (b.x - a.x).toDouble(); val dy = (b.y - a.y).toDouble()
        val cuts = mutableListOf(0.0, 1.0)
        polygon.indices.forEach { i ->
            val c = polygon[i]; val d = polygon[(i + 1) % polygon.size]
            val ex = (d.x - c.x).toDouble(); val ey = (d.y - c.y).toDouble()
            val cross = dx * ey - dy * ex
            if (abs(cross) > 1e-12) {
                val cx = (c.x - a.x).toDouble(); val cy = (c.y - a.y).toDouble()
                val t = (cx * ey - cy * ex) / cross
                val u = (cx * dy - cy * dx) / cross
                if (t in 0.0..1.0 && u in 0.0..1.0) cuts += t
            } else if (dx * dx + dy * dy > 0 && abs((c.x - a.x) * dy - (c.y - a.y) * dx) < 1e-10) {
                // Collinear edges also split at vertices, so a stroke along the border is cleaned.
                for (p in listOf(c, d)) {
                    val t = ((p.x - a.x) * dx + (p.y - a.y) * dy) / (dx * dx + dy * dy)
                    if (t in 0.0..1.0) cuts += t
                }
            }
        }
        fun at(t: Double) = when (t) {
            0.0 -> a
            1.0 -> b
            else -> InkPoint((a.x + dx * t).toFloat(), (a.y + dy * t).toFloat(),
                (a.pressure + (b.pressure - a.pressure) * t).toFloat())
        }
        cuts.distinct().sorted().zipWithNext().forEach { (start, end) ->
            if (inside(at((start + end) / 2))) { removed = true; finish() }
            else {
                val first = at(start); val last = at(end)
                if (run.lastOrNull() != first) run += first
                if (last != first) run += last
            }
        }
    }
    finish()
    return if (removed) fragments else listOf(this)
}
