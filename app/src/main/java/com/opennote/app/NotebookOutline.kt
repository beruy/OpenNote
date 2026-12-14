package com.opennote.app

data class PageHeading(val title: String,val level: Int = 0) {
    init {
        require(title.isNotBlank() && title.length <= 120 && title.none(Char::isISOControl))
        require(level in 0..5)
    }
}
data class OutlineEntry(
    val pageIndex: Int, val heading: PageHeading, val key: String = pageIndex.toString(),
    val pdfSource: String? = null, val depth: Int = heading.level
) {
    fun hasChild(next: OutlineEntry?) = next != null && next.pdfSource == pdfSource && next.depth > depth
}

/** Search the displayed titles, never the encoded metadata or erased backgrounds. */
internal fun NoteDocument.outlineTitles(): List<String> =
    listOfNotNull(heading?.title) + strokes.flatMap(Ink::pdfBookmarks).map { it.title }.distinct()

fun Notebook.outline(): List<OutlineEntry> {
    val manual = pages.mapIndexedNotNull { index, page -> page.heading?.let { OutlineEntry(index, it) } }
    val groups = pages.flatMapIndexed { index, page ->
        page.strokes.flatMap(Ink::pdfBookmarks).map { index to it }
    }.groupBy { (_, bookmark) -> bookmark.source }
    return manual + groups.values.flatMap { group ->
        val ordered = group.distinctBy { (_, bookmark) -> bookmark.order }.sortedBy { (_, bookmark) -> bookmark.order }
        val orders = ordered.mapTo(mutableSetOf()) { (_, bookmark) -> bookmark.order }
        // A deleted parent promotes its children to roots. Keep surviving subtrees contiguous
        // so collapsing a heading never hides a bookmark from a different branch.
        val children = ordered.groupBy { (_, bookmark) -> bookmark.parent?.takeIf { it in orders } }
        val pending = ArrayDeque<Pair<Pair<Int, PdfBookmark>, Int>>()
        children[null].orEmpty().asReversed().forEach { pending.addLast(it to 0) }
        buildList {
            while (pending.isNotEmpty()) {
                val (target, depth) = pending.removeLast()
                val (index, bookmark) = target
                add(OutlineEntry(index, PageHeading(bookmark.title, depth.coerceAtMost(5)),
                    "${bookmark.source}:${bookmark.order}", bookmark.source, depth))
                children[bookmark.order].orEmpty().asReversed().forEach { pending.addLast(it to depth + 1) }
            }
        }
    }
}

internal fun List<OutlineEntry>.expandableKeys(): Set<String> =
    zipWithNext { entry, next -> entry.key.takeIf { entry.hasChild(next) } }.filterNotNull().toSet()
/** A heading belongs to its page, so page reordering cannot leave a stale page reference. */
fun Notebook.withHeading(pageIndex: Int,heading: PageHeading?): Notebook {
    if (pageIndex !in pages.indices || pages[pageIndex].heading == heading) return this
    return copy(pages = pages.mapIndexed { index,page -> if (index == pageIndex) page.copy(heading = heading) else page })
}
fun visibleOutline(entries: List<OutlineEntry>,collapsed: Set<String>,query: String): List<OutlineEntry> {
    if (query.isNotBlank()) return entries.filter { it.heading.title.contains(query.trim(),true) }
    var folded: OutlineEntry? = null
    return entries.filter { entry ->
        if (folded?.hasChild(entry) == true) false
        else {
            folded = entry.takeIf { it.key in collapsed }
            true
        }
    }
}
