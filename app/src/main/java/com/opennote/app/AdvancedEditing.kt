package com.opennote.app

import kotlin.math.ceil
import kotlin.math.hypot

/** Remove only the swept part of freehand ink; vector/media objects erase as a unit. */
fun Ink.eraseSegment(from: InkPoint, to: InkPoint, radius: Float, pageSize: PageSize = PageSize()): List<Ink> {
    if (locked || !hitByEraser(from, to, pageSize.width, pageSize.height, radius)) return listOf(this)
    if (isAreaTape || (tool != InkTool.PEN && tool != InkTool.HIGHLIGHTER)) return emptyList()
    val samples = mutableListOf(points.first())
    points.zipWithNext().forEach { (a, b) ->
        val length = hypot((b.x-a.x)*pageSize.width, (b.y-a.y)*pageSize.height)
        val count = ceil(length / minOf(3f, radius.coerceAtLeast(1f))).toInt().coerceIn(1, 4096)
        for (i in 1..count) {
            val t = i.toFloat()/count
            samples += InkPoint(a.x+(b.x-a.x)*t, a.y+(b.y-a.y)*t, a.pressure+(b.pressure-a.pressure)*t)
        }
    }
    val fragments = mutableListOf<Ink>()
    var run = mutableListOf<InkPoint>()
    fun finish() { if (run.isNotEmpty()) { fragments += copy(points = run.toList()); run = mutableListOf() } }
    samples.forEach { point ->
        if (copy(points = listOf(point)).hitByEraser(from, to, pageSize.width, pageSize.height, radius)) finish()
        else run += point
    }
    finish()
    return fragments
}

fun NoteDocument.replaceFragments(changes: Map<Int, List<Ink>>): NoteDocument {
    val valid = changes.filter { (i, inks) -> i in strokes.indices && inks != listOf(strokes[i]) }
    if (valid.isEmpty()) return this
    var delta = 0
    val added = mutableListOf<IndexedInk>()
    val removed = mutableListOf<IndexedInk>()
    valid.toSortedMap().forEach { (index, fragments) ->
        removed += IndexedInk(index, strokes[index])
        fragments.forEachIndexed { offset, ink -> added += IndexedInk(index + delta + offset, ink) }
        delta += fragments.size - 1
    }
    val edit = InkEdit(added, removed)
    return copy(strokes = edit.applyTo(strokes), undo = undo + edit, redo = emptyList())
}

fun NoteDocument.arrange(indices: Set<Int>, front: Boolean): NoteDocument {
    val chosen = strokes.filterIndexed { i, ink -> i in indices && !ink.locked }
    if (chosen.isEmpty()) return this
    val rest = strokes.filterIndexed { i, ink -> i !in indices || ink.locked }
    val next = if (front) rest + chosen else rest.filter { it.isBackground } + chosen + rest.filterNot { it.isBackground }
    return replace(next.mapIndexed { i, ink -> i to ink }.toMap())
}

/** Project in page units so angles stay correct on the portrait page. */
fun projectToRuler(point: InkPoint, angle: Float, y: Float, pageSize: PageSize = PageSize(), x: Float = 0.5f): InkPoint {
    val radians = Math.toRadians(angle.toDouble())
    val dx = kotlin.math.cos(radians).toFloat(); val dy = kotlin.math.sin(radians).toFloat()
    val cx = x*pageSize.width; val cy = y*pageSize.height
    var low = Float.NEGATIVE_INFINITY; var high = Float.POSITIVE_INFINITY
    fun clip(origin: Float, direction: Float, maximum: Float) {
        if (kotlin.math.abs(direction) < 0.00001f) return
        val a = -origin/direction; val b = (maximum-origin)/direction
        low = maxOf(low,minOf(a,b)); high = minOf(high,maxOf(a,b))
    }
    clip(cx,dx,pageSize.width); clip(cy,dy,pageSize.height)
    val distance = ((point.x*pageSize.width-cx)*dx + (point.y*pageSize.height-cy)*dy).coerceIn(low,high)
    return InkPoint((cx+distance*dx)/pageSize.width,(cy+distance*dy)/pageSize.height,point.pressure)
}
