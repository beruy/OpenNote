package com.opennote.app

import java.util.IdentityHashMap

/** New notebook identities must also reach links stored in erased objects and edit histories. */
internal fun Notebook.remapNotebookLinks(ids: Map<String, String>): Notebook {
    val changedIds = ids.filter { (old, new) -> old != new }
    if (changedIds.isEmpty()) return this
    val mapped = IdentityHashMap<Ink, Ink>()
    fun remapInk(ink: Ink): Ink {
        val address = ink.linkUrl ?: return ink
        val target = notebookLinkId(address)?.let(changedIds::get) ?: return ink
        return mapped.getOrPut(ink) { ink.copy(linkUrl = "opennote://notebook/$target" +
            (notebookLinkAnchor(address)?.let { "#$it" } ?: "")) }
    }
    fun remapEdit(edit: InkEdit) = edit.copy(
        added = edit.added.map { it.copy(ink = remapInk(it.ink)) },
        removed = edit.removed.map { it.copy(ink = remapInk(it.ink)) })
    return mapStoredPages { _, page ->
        if (page.savedInk().none { remapInk(it) !== it }) page
        else page.copy(strokes = page.strokes.map(::remapInk), undo = page.undo.map(::remapEdit), redo = page.redo.map(::remapEdit))
    }
}
