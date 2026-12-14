package com.opennote.app

/** Inclusive cell rectangle, persisted in TableData rather than the note codec. */
data class TableMerge(val top: Int, val left: Int, val bottom: Int, val right: Int) {
    fun contains(row: Int, column: Int) = row in top..bottom && column in left..right
    fun overlaps(other: TableMerge) = top <= other.bottom && bottom >= other.top && left <= other.right && right >= other.left
    val single: Boolean get() = top == bottom && left == right
    fun inserted(at: Int, row: Boolean): TableMerge = if (row) copy(
        top = top + if (at <= top) 1 else 0, bottom = bottom + if (at <= bottom) 1 else 0)
        else copy(left = left + if (at <= left) 1 else 0, right = right + if (at <= right) 1 else 0)
    fun deleted(at: Int, row: Boolean): TableMerge? {
        if (row && top == bottom && top == at || !row && left == right && left == at) return null
        val next = if (row) copy(top = top - if (at < top) 1 else 0, bottom = bottom - if (at <= bottom) 1 else 0)
            else copy(left = left - if (at < left) 1 else 0, right = right - if (at <= right) 1 else 0)
        return next.takeUnless { it.single }
    }
}

fun TableData.mergeAt(row: Int, column: Int): TableMerge? = merges.firstOrNull { it.contains(row, column) }
fun TableData.anchor(row: Int, column: Int): Pair<Int, Int> = mergeAt(row, column)?.let { it.top to it.left } ?: (row to column)
fun TableData.hiddenCell(row: Int, column: Int): Boolean = anchor(row, column) != (row to column)

fun TableData.mergeCells(area: TableMerge): TableData {
    if (area.single || area.top < 0 || area.left < 0 || area.bottom >= rows || area.right >= columns) return this
    // A selection may absorb complete merged cells but may not slice through one.
    if (merges.any { it.overlaps(area) && !(area.contains(it.top, it.left) && area.contains(it.bottom, it.right)) }) return this
    val anchors = (area.top..area.bottom).flatMap { r -> (area.left..area.right).map { c -> anchor(r, c) } }.distinct()
    val text = anchors.map { (r, c) -> cells[r * columns + c] }.filter { it.isNotBlank() }.joinToString("\n")
    val next = cells.toMutableList()
    for (r in area.top..area.bottom) for (c in area.left..area.right) next[r * columns + c] = ""
    next[area.top * columns + area.left] = text
    return copy(cells = next, merges = merges.filterNot { it.overlaps(area) } + area)
}

fun TableData.splitCell(row: Int, column: Int): TableData = mergeAt(row, column)?.let { merged ->
    copy(merges = merges - merged)
} ?: this

/** Delete a merged anchor's row/column without losing the surviving merged cell's text. */
fun TableData.cellsAfterDeletion(at: Int, row: Boolean): List<String> {
    val nextColumns = columns - if (row) 0 else 1
    val next = cells.filterIndexed { i, _ -> if (row) i / columns != at else i % columns != at }.toMutableList()
    merges.forEach { old ->
        val surviving = old.deleted(at, row)
        val remaining = if (row) old.bottom > old.top else old.right > old.left
        if (remaining && (if (row) old.top == at else old.left == at)) {
            val r = surviving?.top ?: old.top
            val c = surviving?.left ?: old.left
            next[r * nextColumns + c] = cells[old.top * columns + old.left]
        }
    }
    return next
}
