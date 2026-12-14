package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class QuickSwitchTest {
    @Test fun openingUpdatesBoundedHistoryWithoutDuplicates() {
        val ids = (1..30).map { "note$it" }
        val recent = recentNotebookIds(ids, "note5")
        assertEquals("note5", recent.first())
        assertEquals(20, recent.size)
        assertEquals(1, recent.count { it == "note5" })
    }

    @Test fun panelUsesVisitOrderAndHidesDeletedTrashedAndPinnedDuplicates() {
        val library = NotebookLibrary(listOf(
            NamedNotebook("a", "Alpha", Notebook(), modified = 999),
            NamedNotebook("b", "Beta", Notebook()),
            NamedNotebook("c", "Gamma", Notebook(), trashed = true),
            NamedNotebook("d", "Delta", Notebook(), folder = "trash")), "b",
            folders = listOf("trash"), folderDetails = listOf(FolderInfo("trash", "Trash", trashed = true)))
        val result = library.quickSwitchNotes(listOf("c", "d", "deleted", "a", "b"), setOf("a", "c", "deleted"))
        assertEquals(listOf("a"), result.pinned.map { it.id })
        assertEquals(listOf("b"), result.recent.map { it.id })
        val unpinned = library.quickSwitchNotes(listOf("b", "a"), emptySet())
        assertEquals(listOf("b", "a"), unpinned.recent.map { it.id })
        assertEquals(999, library.books.first().modified)
    }
}
