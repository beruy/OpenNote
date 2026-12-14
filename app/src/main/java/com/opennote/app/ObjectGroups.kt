package com.opennote.app

import java.util.UUID

fun NoteDocument.groupObjects(indices: Set<Int>, id: String = UUID.randomUUID().toString()): NoteDocument {
    require(id.isNotBlank() && id.length <= 80)
    val members = withContents(strokes, indices)
    if (members.size < 2 || members.any { strokes[it].locked || strokes[it].isBackground }) return this
    return replace(members.associateWith { strokes[it].copy(groupId = id) })
}

fun NoteDocument.ungroupObjects(indices: Set<Int>): NoteDocument = replace(
    withContents(strokes, indices).filter { !strokes[it].locked && strokes[it].groupId != null }
        .associateWith { strokes[it].copy(groupId = null) })

/** A pasted selection gets its own group and folded-note relationships. */
fun List<Ink>.withFreshGroups(): List<Ink> {
    val ids = mapNotNull { it.groupId }.distinct().associateWith { UUID.randomUUID().toString() }
    val folds = mapNotNull { it.stickyFoldId }.distinct().associateWith { UUID.randomUUID().toString() }
    val objects = mapNotNull { it.objectId }.distinct().associateWith { UUID.randomUUID().toString() }
    return map { ink -> ink.copy(groupId = ids[ink.groupId], stickyFoldId = folds[ink.stickyFoldId],
        stickyFoldOwner = folds[ink.stickyFoldOwner], objectId = objects[ink.objectId],
        shape = ink.shape?.let { shape -> shape.copy(connector = shape.connector?.let { connector ->
            connector.copy(start = connector.start?.let { a -> objects[a.objectId]?.let { a.copy(objectId = it) } },
                end = connector.end?.let { a -> objects[a.objectId]?.let { a.copy(objectId = it) } })
        }) }) }
}

/** Connected selection units preserve permanent groups and container contents during alignment. */
fun selectionUnits(strokes: List<Ink>, selected: Set<Int>): List<Set<Int>> {
    val pending = withContents(strokes, selected).toMutableSet()
    val units = mutableListOf<Set<Int>>()
    while (pending.isNotEmpty()) {
        val unit = withContents(strokes, setOf(pending.first())).toMutableSet()
        var changed: Boolean
        do {
            changed = false
            pending.toList().forEach { index ->
                val candidate = withContents(strokes, setOf(index))
                if (candidate.any { it in unit } && unit.addAll(candidate)) changed = true
            }
        } while (changed)
        pending.removeAll(unit)
        if (unit.none { strokes[it].locked || strokes[it].isBackground }) units += unit
    }
    return units
}

enum class ObjectAlignment(val label: String) {
    LEFT("Align left"), CENTER_X("Center horizontally"), RIGHT("Align right"),
    TOP("Align top"), CENTER_Y("Center vertically"), BOTTOM("Align bottom"),
    SPACE_X("Distribute horizontally"), SPACE_Y("Distribute vertically")
}

fun NoteDocument.alignObjects(indices: Set<Int>, alignment: ObjectAlignment): NoteDocument {
    val units = selectionUnits(strokes, indices).mapNotNull { unit -> selectionBounds(strokes, unit)?.let { unit to it } }
    if (units.size < 2) return this
    val all = selectionBounds(strokes, units.flatMap { it.first }.toSet()) ?: return this
    val changes = mutableMapOf<Int, Ink>()
    fun move(unit: Pair<Set<Int>, SelectionBounds>, dx: Float, dy: Float) {
        unit.first.forEach { index -> changes[index] = strokes[index].transformed(unit.second, 1f, dx, dy) }
    }
    if (alignment == ObjectAlignment.SPACE_X || alignment == ObjectAlignment.SPACE_Y) {
        if (units.size < 3) return this
        val horizontal = alignment == ObjectAlignment.SPACE_X
        val sorted = units.sortedBy { if (horizontal) it.second.minX else it.second.minY }
        val total = sorted.sumOf { (if (horizontal) it.second.maxX - it.second.minX else it.second.maxY - it.second.minY).toDouble() }.toFloat()
        val extent = if (horizontal) all.maxX - all.minX else all.maxY - all.minY
        val gap = (extent - total) / (sorted.size - 1)
        var edge = if (horizontal) all.minX else all.minY
        sorted.forEach { unit ->
            val box = unit.second
            move(unit, if (horizontal) edge - box.minX else 0f, if (horizontal) 0f else edge - box.minY)
            edge += (if (horizontal) box.maxX - box.minX else box.maxY - box.minY) + gap
        }
    } else units.forEach { unit ->
        val b = unit.second
        val dx = when (alignment) {
            ObjectAlignment.LEFT -> all.minX - b.minX
            ObjectAlignment.CENTER_X -> (all.minX + all.maxX - b.minX - b.maxX) / 2
            ObjectAlignment.RIGHT -> all.maxX - b.maxX
            else -> 0f
        }
        val dy = when (alignment) {
            ObjectAlignment.TOP -> all.minY - b.minY
            ObjectAlignment.CENTER_Y -> (all.minY + all.maxY - b.minY - b.maxY) / 2
            ObjectAlignment.BOTTOM -> all.maxY - b.maxY
            else -> 0f
        }
        move(unit, dx, dy)
    }
    return replace(changes)
}
