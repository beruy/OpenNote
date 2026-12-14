package com.opennote.app

/** Opening a note moves it to the front without changing its modification date. */
fun recentNotebookIds(previous: List<String>, opened: String): List<String> =
    (listOf(opened) + previous).distinct().take(20)

data class QuickSwitchNotes(val pinned: List<NamedNotebook>, val recent: List<NamedNotebook>)

fun NotebookLibrary.quickSwitchNotes(recentIds: List<String>, pinnedIds: Set<String>): QuickSwitchNotes {
    val available = books.filterNot(::isNotebookTrashed).associateBy { it.id }
    val pinned = books.filter { it.id in pinnedIds && it.id in available }
    val recent = (listOfNotNull(selectedId) + recentIds).distinct().mapNotNull(available::get)
        .filterNot { it.id in pinnedIds }.take(20)
    return QuickSwitchNotes(pinned, recent)
}
