package com.opennote.app

import java.io.*
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class FolderTrashTest {
    private fun sample(): NotebookLibrary {
        var result = NotebookLibrary().addFolder("School").addFolder("Child","School")
        val child=result.folderChildren("School").single().id
        result=result.create("Inside","inside").metadata("inside") { it.copy(folder=child) }
        result=result.create("Previously trashed","old").metadata("old") { it.copy(folder=child,trashed=true) }
        return result.create("Keep","keep")
    }
    private fun roundTrip(library: NotebookLibrary): NotebookLibrary {
        val bytes=ByteArrayOutputStream().also { NotebookLibraryCodec.write(library,it) }
        return NotebookLibraryCodec.read(ByteArrayInputStream(bytes.toByteArray()))
    }
    @Test fun folderTrashHidesTheTreeAndRestoringPreservesPreviouslyTrashedNotes() {
        val original=sample();val trash=original.trashFolder("School",100)
        assertTrue(trash.folderChildren().isEmpty());assertTrue(trash.folderTree().isEmpty())
        assertEquals(listOf("School"),trash.trashFolderRoots().map { it.id })
        assertTrue(trash.isNotebookTrashed(trash.books.first { it.id=="inside" }))
        assertFalse(trash.isNotebookTrashed(trash.books.first { it.id=="keep" }))
        assertEquals(original.books,trash.books)
        val restored=roundTrip(trash).restoreFolder("School",101)
        assertFalse(restored.isNotebookTrashed(restored.books.first { it.id=="inside" }))
        assertTrue(restored.isNotebookTrashed(restored.books.first { it.id=="old" }))
    }
    @Test fun anEmptyFolderIsVisibleInTrashAndCanBePermanentlyDeleted() {
        val trash=NotebookLibrary().addFolder("Empty").trashFolder("Empty",100)
        assertEquals(1,trash.trashFolderRoots().size)
        val deleted=roundTrip(trash).deleteTrashedFolder("Empty")
        assertTrue(deleted.folders.isEmpty());assertTrue("Empty" in deleted.deletedFolderIds)
        assertEquals(deleted,syncMerge(deleted,trash))
    }
    @Test fun deletionOfActiveFoldersIsRejectedAndTreeDeletionKeepsOtherNotes() {
        val original=sample();assertSame(original,original.deleteTrashedFolder("School"))
        val deleted=original.trashFolder("School",100).deleteTrashedFolder("School")
        assertEquals(listOf("keep"),deleted.books.map { it.id });assertEquals("keep",deleted.selectedId)
        assertEquals(setOf("inside","old"),deleted.deletedBookIds)
        assertEquals(original.folders.toSet(),deleted.deletedFolderIds)
        assertTrue(deleted.folderTree(includeTrashed=true).isEmpty())
    }
    @Test fun oldDriveCopiesCannotResurrectDeletedFoldersOrNotebooksOnEitherDevice() {
        val original=sample();val deleted=original.trashFolder("School",100).deleteTrashedFolder("School")
        for ((a,b) in listOf(deleted to original,original to deleted)) {
            val merged=syncMerge(a,b)
            assertEquals(listOf("keep"),merged.books.map { it.id });assertTrue(merged.folders.isEmpty())
            assertEquals(deleted.deletedBookIds,merged.deletedBookIds)
            assertEquals(deleted.deletedFolderIds,merged.deletedFolderIds)
            assertEquals(merged,syncMerge(merged,roundTrip(original)))
        }
    }
    @Test fun folderTrashAndRestoreSyncByFolderModificationTime() {
        val original=sample();val time=System.currentTimeMillis()+1000
        val trash=original.trashFolder("School",time)
        for ((a,b) in listOf(trash to original,original to trash)) assertTrue(syncMerge(a,b).isFolderTrashed("School"))
        val restored=trash.restoreFolder("School",time+1)
        assertFalse(syncMerge(trash,restored).isFolderTrashed("School"))
        assertFalse(syncMerge(restored,trash).isFolderTrashed("School"))
    }
    @Test fun individuallyTrashedChildStaysTrashedAfterParentRestore() {
        val original=sample();val child=original.folderChildren("School").single().id
        val nested=original.trashFolder(child,1).trashFolder("School",2)
        val restored=nested.restoreFolder("School",3)
        assertEquals(listOf(child),restored.trashFolderRoots().map { it.id })
        assertTrue(restored.isFolderTrashed(child))
        assertEquals("",nested.restoreFolder(child,3).folderInfo(child)!!.parentId)
    }
    @Test fun restoringANotebookFromATrashedFolderMovesItToRoot() {
        val trash=sample().trashFolder("School",100)
        val restored=trash.restoreNotebook("inside",101)
        val book=restored.books.first { it.id=="inside" }
        assertEquals("",book.folder);assertFalse(restored.isNotebookTrashed(book))
        assertTrue(restored.isFolderTrashed("School"))
    }
    @Test fun reusingAFolderNameAfterDeletionGetsANewIdentity() {
        val deleted=sample().trashFolder("School",100).deleteTrashedFolder("School")
        val created=deleted.addFolder("School")
        assertNotEquals("School",created.folderChildren().single().id)
        assertEquals(1,syncMerge(created,deleted).folderChildren().size)
    }
    @Test fun restoredFolderWithAnActiveNamesakeDoesNotDisappearOrOverwriteIt() {
        val trash=NotebookLibrary().addFolder("Course").trashFolder("Course",100).addFolder("Course")
        val restored=trash.restoreFolder("Course",101)
        assertEquals(2,restored.folderChildren().size)
        assertEquals(2,restored.folderChildren().map { it.name }.distinct().size)
    }
    @Test fun emptyTrashOnlyDeletesTrashAndPersistsDeletionRecords() {
        val deleted=sample().trashFolder("School",100).emptyTrash()
        assertEquals(listOf("keep"),deleted.books.map { it.id })
        assertEquals(deleted,roundTrip(deleted))
        val directory=Files.createTempDirectory("folder-trash").toFile()
        try { LibraryStore(directory).write(deleted);assertEquals(deleted,LibraryStore(directory).read()) }
        finally { directory.deleteRecursively() }
    }
    @Test fun savingTrashToDiskAndExportDoesNotWriteOrLosePageContent() {
        val original=sample();val trash=original.trashFolder("School",100)
        val directory=Files.createTempDirectory("trash-restart").toFile()
        try {
            val store=LibraryStore(directory);store.write(original);store.write(trash)
            assertEquals(0,store.lastPagesWritten)
            assertEquals(trash,LibraryStore(directory).read());assertEquals(trash,roundTrip(trash))
            val imported=NotebookLibrary().merge(trash)
            assertEquals(1,imported.trashFolderRoots().size)
            assertEquals(2,imported.books.count { imported.isNotebookTrashed(it) })
        } finally { directory.deleteRecursively() }
    }
    @Test fun aVersionFourFolderLoadsWithActiveDefaultsAndRoundTripsToFive() {
        val bytes=ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeInt(0x4F4E4C42);writeInt(4);writeInt(0);writeUTF("")
            writeInt(1);writeUTF("Old");writeInt(1)
            writeUTF("Old");writeUTF("Old folder");writeUTF("");writeInt(123)
        }
        val old=NotebookLibraryCodec.read(ByteArrayInputStream(bytes.toByteArray()))
        assertFalse(old.isFolderTrashed("Old"));assertEquals(0L,old.folderInfo("Old")!!.modified)
        assertEquals(123,old.folderInfo("Old")!!.color);assertEquals(old,roundTrip(old))
    }
}
