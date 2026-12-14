package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class FolderSyncTest {
    private fun library(vararg folders: FolderInfo): NotebookLibrary = NotebookLibrary(
        books = folders.map { NamedNotebook("book-${it.id}", it.name, Notebook(), folder = it.id) },
        selectedId = folders.firstOrNull()?.let { "book-${it.id}" },
        folders = folders.map { it.id }, folderDetails = folders.toList())

    private fun change(library: NotebookLibrary, id: String, edit: (FolderInfo) -> FolderInfo) =
        library.copy(folderDetails = library.folderDetails.map { if (it.id == id) edit(it) else it })

    @Test fun equalTimestampEditsConvergeInBothDirectionsAndAfterRepeatedWifiPatches() {
        val base = library(FolderInfo("shared", "Course", modified = 1))
        val a = change(base, "shared") { it.copy(name = "Algebra", color = 123, modified = 2) }
        val b = change(base, "shared") { it.copy(name = "Geometry", color = 456, modified = 2) }
        val ab = syncMerge(a, b)
        val ba = syncMerge(b, a)
        assertTrue("Equal clocks must not make folder state depend on the receiving tablet", ab.sameCloudContent(ba))
        assertEquals(ab.folderDetails, LocalSyncPatch.between(base, b).applyTo(a).folderDetails)
        assertEquals(ba.folderDetails, LocalSyncPatch.between(base, a).applyTo(b).folderDetails)
        assertTrue(ab.sameCloudContent(syncMerge(ab, a)))
        assertTrue(ab.sameCloudContent(syncMerge(ab, b)))
    }

    @Test fun independentRenameAndColorEditsAreBothKeptWithACommonBaseline() {
        val base = library(FolderInfo("shared", "Course", modified = 1))
        val a = change(base, "shared") { it.copy(name = "Physics", modified = 2) }
        val b = change(base, "shared") { it.copy(color = 123, modified = 3) }
        val ab = reconcileCloudLibrary(a, b, base)
        val ba = reconcileCloudLibrary(b, a, base)
        assertEquals("Physics", ab.folderInfo("shared")!!.name)
        assertEquals(123, ab.folderInfo("shared")!!.color)
        assertTrue(ab.sameCloudContent(ba))
        assertEquals(ab.folderDetails, LocalSyncPatch.between(base, b).applyTo(a).folderDetails)
        assertTrue(ab.sameCloudContent(reconcileCloudLibrary(ab, b, base)))
    }

    @Test fun independentMoveAndRenameKeepNotebookMembership() {
        val base = library(FolderInfo("parent", "School", modified = 1), FolderInfo("shared", "Course", modified = 1))
        val a = change(base, "shared") { it.copy(parentId = "parent", modified = 2) }
        val b = change(base, "shared") { it.copy(name = "Physics", modified = 3) }
        val merged = reconcileCloudLibrary(a, b, base)
        assertEquals("parent", merged.folderInfo("shared")!!.parentId)
        assertEquals("Physics", merged.folderInfo("shared")!!.name)
        assertEquals("shared", merged.books.first { it.id == "book-shared" }.folder)
        assertTrue(merged.sameCloudContent(reconcileCloudLibrary(b, a, base)))
    }

    @Test fun trashWinsEqualClocksAndExplicitLaterRestoreStillWins() {
        val base = library(FolderInfo("shared", "Course", modified = 1))
        val active = change(base, "shared") { it.copy(name = "Physics", modified = 2) }
        val trash = change(base, "shared") { it.copy(trashed = true, modified = 2) }
        for ((a, b) in listOf(active to trash, trash to active)) {
            assertTrue(syncMerge(a, b).isFolderTrashed("shared"))
            val merged = reconcileCloudLibrary(a, b, base)
            assertTrue(merged.isFolderTrashed("shared"))
            assertEquals("Physics", merged.folderInfo("shared")!!.name)
        }
        val restored = trash.restoreFolder("shared", 3)
        assertFalse(syncMerge(restored, trash).isFolderTrashed("shared"))
        assertFalse(syncMerge(trash, restored).isFolderTrashed("shared"))
    }

    @Test fun equalTimestampColorAndParentConflictsHaveStableWinners() {
        val base = library(FolderInfo("left", "Left"), FolderInfo("right", "Right"), FolderInfo("shared", "Course"))
        val a = change(base, "shared") { it.copy(parentId = "left", color = 11, modified = 2) }
        val b = change(base, "shared") { it.copy(parentId = "right", color = 22, modified = 2) }
        assertTrue(syncMerge(a, b).sameCloudContent(syncMerge(b, a)))
        assertTrue(reconcileCloudLibrary(a, b, base).sameCloudContent(reconcileCloudLibrary(b, a, base)))
    }

    @Test fun concurrentRenameKeepsTrashOrRestoreEvenWhenRenameHasTheLaterClock() {
        val active = library(FolderInfo("shared", "Course", modified = 10))
        val trashed = active.trashFolder("shared", now = 8)
        assertEquals(11L, trashed.folderInfo("shared")!!.modified)
        val restored = trashed.restoreFolder("shared", now = 9)
        assertEquals(12L, restored.folderInfo("shared")!!.modified)
        for ((base, changed) in listOf(active to trashed, trashed to restored)) {
            val renamed = change(base, "shared") { it.copy(name = "Physics", modified = 100) }
            val merged = reconcileCloudLibrary(changed, renamed, base)
            assertEquals(changed.isFolderTrashed("shared"), merged.isFolderTrashed("shared"))
            assertEquals("Physics", merged.folderInfo("shared")!!.name)
            assertTrue(merged.sameCloudContent(reconcileCloudLibrary(renamed, changed, base)))
            assertTrue(merged.sameCloudContent(LocalSyncPatch.between(base, renamed).applyTo(changed)))
        }
    }
}
