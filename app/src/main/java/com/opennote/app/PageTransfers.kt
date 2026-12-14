package com.opennote.app

import java.util.IdentityHashMap

/** Both notebooks are published in the same atomic library save. Invalid moves change neither. */
internal fun NotebookLibrary.moveNotebookPages(sourceId: String, targetId: String, indices: Set<Int>,
    position: Int, newNotebookName: String? = null, now: Long = System.currentTimeMillis()): NotebookLibrary {
    val source = books.firstOrNull { it.id == sourceId && !isNotebookTrashed(it) } ?: return this
    val chosen = indices.filter { it in source.notebook.pages.indices }.sorted()
    if (chosen.isEmpty()) return this
    fun NamedNotebook.changed(notebook: Notebook) = copy(notebook = notebook,
        modified = maxOf(now, modified.coerceAtMost(Long.MAX_VALUE - 1) + 1))
    if (sourceId == targetId) {
        val moved = source.notebook.movePages(chosen.toSet(), position)
        return if (moved === source.notebook) this else copy(books = books.map {
            if (it.id == sourceId) it.changed(moved) else it
        })
    }
    val target = books.firstOrNull { it.id == targetId }
    val creating = target == null
    if (creating && (newNotebookName == null || !NotebookLibrary.validName(newNotebookName.trim()) ||
            books.size >= NotebookLibrary.MAX_BOOKS || targetId in deletedBookIds)) return this
    if (target != null && (newNotebookName != null || isNotebookTrashed(target))) return this
    val moved = chosen.map { source.notebook.pages[it] }
    if (creating && position != 0 || target != null &&
        (position !in 0..target.notebook.pages.size || target.notebook.pages.size + moved.size > NotebookCodec.MAX_PAGES)) return this
    val targetBook = target ?: NamedNotebook(targetId, newNotebookName!!.trim(), Notebook(), folder = source.folder)
    val inserted = if (creating) Notebook(moved) else targetBook.notebook.insertPages(position, moved)
    // Refuse ambiguous anchor collisions rather than silently breaking existing page links.
    if (!creating && moved.mapNotNull { it.linkAnchor }.any { anchor ->
            targetBook.notebook.pages.any { it.linkAnchor == anchor } }) return this
    val next = books.map { when (it.id) {
        sourceId -> it.changed(source.notebook.deletePages(chosen.toSet()))
        targetId -> it.changed(inserted)
        else -> it
    } } + if (creating) listOf(targetBook.changed(inserted)) else emptyList()
    val anchors = moved.mapNotNull { it.linkAnchor }.toSet()
    val result = copy(books = next.map { book ->
        val remapped = book.notebook.remapMovedPageLinks(sourceId, targetId, anchors)
        if (remapped === book.notebook) book else book.changed(remapped)
    })
    return result
}

/** Links to moved pages follow them, including links in other books and their ink histories. */
private fun Notebook.remapMovedPageLinks(source: String, target: String, anchors: Set<String>): Notebook {
    if (anchors.isEmpty()) return this
    val mapped = IdentityHashMap<Ink, Ink>()
    fun ink(value: Ink): Ink {
        val url = value.linkUrl ?: return value
        val anchor = notebookLinkAnchor(url)
        if (notebookLinkId(url) != source || anchor !in anchors) return value
        return mapped.getOrPut(value) { value.copy(linkUrl = "opennote://notebook/$target#$anchor") }
    }
    fun edit(value: InkEdit) = value.copy(
        added = value.added.map { it.copy(ink = ink(it.ink)) }, removed = value.removed.map { it.copy(ink = ink(it.ink)) })
    val next = pages.map { page ->
        if (page.savedInk().none { ink(it) !== it }) page else page.copy(
            strokes = page.strokes.map(::ink), undo = page.undo.map(::edit), redo = page.redo.map(::edit))
    }
    return if (next.indices.all { next[it] === pages[it] }) this else copy(pages = next)
}
