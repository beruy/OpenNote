package com.opennote.app

import java.io.File
import java.util.IdentityHashMap

/** Imported video references are filenames, never paths or URLs supplied by a document. */
fun localVideoFile(directory: File, name: String): File? =
    if (name.length <= 200 && name.matches(Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9]{1,10}"))) File(directory, name) else null

internal fun NotebookLibrary.videoNames(): Set<String> = books.asSequence().flatMap { it.notebook.pages.asSequence() }
    .flatMap { it.savedInk() }.filter { it.tool == InkTool.VIDEO }.map { it.text }.toSet()

/** Include erased videos and redo history so undo never resurrects an old device's filename. */
internal fun Notebook.remapVideoReferences(names: Map<String, String>): Notebook {
    if (names.isEmpty()) return this
    val mapped = IdentityHashMap<Ink, Ink>()
    fun remap(ink: Ink): Ink = if (ink.tool == InkTool.VIDEO && ink.text in names)
        mapped.getOrPut(ink) { ink.copy(text = names.getValue(ink.text)) } else ink
    fun edit(value: InkEdit) = value.copy(added = value.added.map { it.copy(ink = remap(it.ink)) },
        removed = value.removed.map { it.copy(ink = remap(it.ink)) })
    return mapStoredPages { _, page ->
        if (page.savedInk().none { it.tool == InkTool.VIDEO && it.text in names }) page
        else page.copy(strokes = page.strokes.map(::remap), undo = page.undo.map(::edit), redo = page.redo.map(::edit))
    }
}

/** Layers after the video must also be rendered above the native playback surface. */
fun videoAnnotationLayers(strokes: List<Ink>, index: Int): List<Ink> {
    if (strokes.getOrNull(index)?.tool != InkTool.VIDEO) return emptyList()
    val hidden = hiddenByFoldedStickies(strokes)
    return strokes.filterIndexed { i, _ -> i > index && i !in hidden }
}
