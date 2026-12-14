package com.opennote.app

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ConflictDeletionTest {
    private val id="457bc437-2d8c-47de-8333-95e3a631bca8"
    private fun book(text: String="PDF",time: Long=1)=NamedNotebook(id,"pdf",Notebook(listOf(NoteDocument().add(
        Ink(objectPoints(.1f,.1f,.5f,.3f),0,24f,InkTool.TEXT,text=text)))),modified=time)
    private fun library(vararg books: NamedNotebook)=NotebookLibrary(books.toList(),books.firstOrNull()?.id)
    private fun legacy(source: NamedNotebook)=source.copy(id=conflictRecoveryId(source),name="pdf (sync conflict)",favorite=false,trashed=false)
    private fun reload(value: NotebookLibrary)=NotebookLibraryCodec.read(ByteArrayOutputStream().also { NotebookLibraryCodec.write(value,it) }.toByteArray().inputStream())

    @Test fun trashAgainstAStaleCopyDoesNotCreateAnyActiveConflictWithoutABaseline() {
        val active=book();val trash=active.copy(trashed=true,modified=2)
        for ((a,b) in listOf(trash to active,active to trash)) {
            val result=reconcileCloudLibrary(library(a),library(b),null)
            assertEquals(1,result.books.size);assertTrue(result.books.single().trashed)
        }
    }
    @Test fun concurrentEditsSurviveInTrashWhenTheOtherDeviceDeletes() {
        val trash=book("Original",2).copy(trashed=true);val edited=book("Other tablet's new notes",3)
        for ((a,b) in listOf(trash to edited,edited to trash)) {
            val result=reconcileCloudLibrary(library(a),library(b),null)
            assertTrue(result.books.all { it.trashed })
            assertEquals(setOf("Original","Other tablet's new notes"),result.books.map { it.notebook.page.strokes.single().text }.toSet())
            assertEquals(id,result.books.single { it.id!=id }.conflictSourceId)
        }
    }
    @Test fun explicitRestoreFromATrashedBaselineStillWorks() {
        val trash=book().copy(trashed=true);val restored=trash.copy(trashed=false,modified=2)
        val result=reconcileCloudLibrary(library(restored),library(trash),library(trash))
        assertFalse(result.books.single().trashed)
    }
    @Test fun aStaleActiveVersionIsNotMistakenForRestoreFromATrashedBaseline() {
        val active=book(time=1);val trash=active.copy(trashed=true,modified=10)
        for ((a,b) in listOf(trash to active,active to trash)) {
            assertTrue(reconcileCloudLibrary(library(a),library(b),library(trash)).books.all { it.trashed })
        }
        val restored=library(trash).restoreNotebook(id,2)
        assertTrue(restored.books.single().modified>trash.modified)
        assertFalse(reconcileCloudLibrary(restored,library(trash),library(trash)).books.single().trashed)
        val deletedAgain=restored.metadata(id) { it.copy(trashed=true,modified=20) }
        assertTrue(reconcileCloudLibrary(restored,deletedAgain,library(trash)).books.all { it.trashed })
        assertFalse(reconcileCloudLibrary(restored,library(trash),library(active)).books.single().trashed)
    }
    @Test fun existingExactLegacyPdfCopyIsLinkedAndMovedToTrashButNewImportStaysActive() {
        val source=book();val copy=legacy(source)
        val fresh=source.copy(id="new-import",folder="Fizik11")
        val local=library(source.copy(trashed=true,modified=3),copy,fresh).copy(folders=listOf("Fizik11"))
        val result=reconcileCloudLibrary(local,library(source,copy),null)
        assertTrue(result.books.first { it.id==copy.id }.trashed)
        assertEquals(id,result.books.first { it.id==copy.id }.conflictSourceId)
        assertFalse(result.books.first { it.id==fresh.id }.trashed)
        assertEquals(3,result.books.size)
    }
    @Test fun aLegacyCopyWithDifferentNewContentIsNeverGuessedFromItsName() {
        val source=book();val copy=legacy(source).copy(notebook=book("Unique new annotations").notebook)
        val result=reconcileCloudLibrary(library(source.copy(trashed=true),copy),library(source),null)
        assertFalse(result.books.first { it.id==copy.id }.trashed)
        assertNull(result.books.first { it.id==copy.id }.conflictSourceId)
    }
    @Test fun permanentSourceDeletionHidesLinkedCopiesWithoutDiscardingTheirNotes() {
        val source=book();val copy=legacy(source).copy(conflictSourceId=id)
        val local=library(source,copy).delete(id)
        assertTrue(local.books.single().trashed)
        val result=syncMerge(local,library(source,copy))
        assertEquals(copy.notebook,result.books.single().notebook)
        assertTrue(result.books.single().trashed)
        assertTrue(id in result.deletedBookIds)
    }
    @Test fun deletingAConflictItselfPreventsItBeingRecreated() {
        val a=book("A",1);val b=book("B",2)
        val merged=reconcileCloudLibrary(library(a),library(b),null)
        val copy=merged.books.single { it.id!=id }
        val deleted=merged.delete(copy.id)
        assertTrue(reconcileCloudLibrary(deleted,library(b),null).books.none { it.id==copy.id })
    }
    @Test fun restoringAConflictExplicitlyMakesItIndependentOfTheDeletedSource() {
        val source=book().copy(trashed=true)
        val copy=legacy(source).copy(conflictSourceId=id,trashed=true)
        val restored=library(source,copy).restoreNotebook(copy.id,3)
        assertFalse(restored.books.last().trashed);assertNull(restored.books.last().conflictSourceId)
        assertTrue(restored.books.last().restoredFromTrash)
        val decoded=reload(restored)
        val replayed=reconcileCloudLibrary(decoded,library(source,copy),null)
        assertFalse(replayed.books.first { it.id==copy.id }.trashed)
        assertEquals(2,replayed.books.size)
    }
    @Test fun ancestrySurvivesCloudDiskAndLocalPatchRoundTrips() {
        val source=book();val copy=legacy(source).copy(conflictSourceId=id)
        val original=library(source,copy)
        val decoded=reload(original)
        assertEquals(original,decoded)
        val dir=Files.createTempDirectory("conflict-ancestry").toFile()
        try {
            LibraryStore(dir).write(original)
            val disk=LibraryStore(dir).read()!!
            assertEquals(original,disk)
            val next=disk.metadata(id) { it.copy(trashed=true,modified=3) }
            val encoded=LocalSyncMedia().encode(LocalSyncPatch.between(disk,next))
            val result=LocalSyncMedia().decode(encoded).applyTo(disk)
            assertTrue(result.books.all { it.trashed })
        } finally { dir.deleteRecursively() }
    }
    @Test fun copiesInsideAndOutsideATrashedFolderFollowTheirSource() {
        val source=book().copy(folder="Course");val copy=legacy(source).copy(folder="",conflictSourceId=id)
        val original=library(source,copy).copy(folders=listOf("Course"))
        assertTrue(original.trashFolder("Course",3).books.last().trashed)
        assertTrue(original.trashFolder("Course",3).deleteTrashedFolder("Course").books.single().trashed)
    }
    @Test fun manualDuplicatesHaveIndependentIdentitiesAndOrdinaryLibrariesStayVersionFive() {
        val original=library(book(),legacy(book()).copy(conflictSourceId=id))
        val duplicate=original.duplicate(original.books.last().id).books.last()
        assertNull(duplicate.conflictSourceId)
        val bytes=ByteArrayOutputStream().also { NotebookLibraryCodec.write(library(book()),it) }.toByteArray()
        assertEquals(5,java.io.DataInputStream(bytes.inputStream()).let { it.readInt();it.readInt() })
        assertEquals(library(book()),reload(library(book())))
    }
}
