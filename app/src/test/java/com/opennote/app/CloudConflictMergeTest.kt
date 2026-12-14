package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class CloudConflictMergeTest {
    private fun book(word: String, time: Long) = NamedNotebook("same", "Biology",
        Notebook(listOf(NoteDocument().add(Ink(objectPoints(0.1f, 0.1f, 0.5f, 0.3f), 0, 24f, InkTool.TEXT, text = word)))), modified = time)
    private fun library(book: NamedNotebook) = NotebookLibrary(listOf(book), book.id)

    @Test fun simultaneousConflictingEditsWithoutABaselineKeepBothVersionsInEitherSyncOrder() {
        val earlier = library(book("Earlier edit", 10))
        val latest = library(book("Latest edit", 20))
        for ((first, second) in listOf(earlier to latest, latest to earlier)) {
            val drive = FakeDrive(library(book("Original", 1)))
            val baseline = CloudSyncResult(drive.file, drive.library)
            syncCloudLibrary(drive, first, emptySet(), baseline) { true }
            val result = syncCloudLibrary(drive, second, emptySet()) { true }
            assertEquals("Latest edit",result.library.books.first { it.id == "same" }.notebook.page.strokes.single().text)
            assertEquals(setOf("Earlier edit","Latest edit"),result.library.books.map { it.notebook.page.strokes.single().text }.toSet())
            assertEquals(result.library, drive.library)
        }
    }

    @Test fun unchangedRevisionOnlyChecksMetadataAndLocalEditsSkipTheDownload() {
        val local = library(book("Original", 1))
        val drive = FakeDrive(local)
        val baseline = CloudSyncResult(drive.file, local)
        assertSame(local, syncCloudLibrary(drive, local, emptySet(), baseline) { true }.library)
        assertEquals(0, drive.writes)
        val edited = library(book("Edited", 2))
        syncCloudLibrary(drive, edited, emptySet(), baseline) { true }
        assertEquals(0, drive.reads)
        assertEquals(1, drive.writes)
        assertEquals(edited, drive.library)
    }

    @Test fun aStaleDriveListingDoesNotReplayAnOlderRevision() {
        val local = library(book("Confirmed edit", 2))
        val drive = FakeDrive(library(book("Older revision", 1)))
        val checkpoint = CloudSyncResult(drive.file.copy(version = 2), local)
        assertThrows(CloudVersionChanged::class.java) {
            syncCloudLibrary(drive, local, emptySet(), checkpoint) { true }
        }
        assertEquals(0, drive.reads)
        assertEquals(0, drive.writes)
    }
    @Test fun incomingChangesAreDeliveredEvenWhenACompetingUploadForcesARetry() {
        val original=library(book("Original",1))
        val drive=FakeDrive(original)
        val known=drive.file
        val baseline=CloudSyncResult(known,original)
        val remote=library(book("Incoming",3))
        drive.replace(remote)
        drive.beforeWrite={ drive.replace(library(book("Another concurrent write",4))) }
        var received: NotebookLibrary?=null
        assertThrows(CloudVersionChanged::class.java) {
            syncCloudLibrary(drive,library(book("Local",2)),emptySet(),baseline,
                onRemote={ received=it.library }) { true }
        }
        assertEquals(remote,received)
    }

    @Test fun aChangedDriveRevisionIsReadAgainAfterAnInterruptedUpload() {
        val original = library(book("Original", 1))
        val local = library(book("Local edit", 2))
        val remote = library(book("Newer remote edit", 3))
        val drive = FakeDrive(original)
        val baseline = CloudSyncResult(drive.file, original)
        drive.beforeWrite = { drive.beforeWrite={};drive.replace(remote) }
        assertThrows(CloudVersionChanged::class.java) {
            syncCloudLibrary(drive, local, emptySet(), baseline) { true }
        }
        val merged=syncCloudLibrary(drive, local, emptySet(), baseline) { true }.library
        assertEquals(setOf("Local edit","Newer remote edit"),merged.books.map { it.notebook.page.strokes.single().text }.toSet())
        assertEquals(1, drive.reads)
        assertEquals(1, drive.writes)
    }

    @Test fun navigationAndPenSettingsDoNotRewriteDrive() {
        val original = book("Same content", 1)
        val pages = original.notebook.pages + NoteDocument()
        val remote = library(original.copy(notebook = Notebook(pages, current = 0)))
        val local = library(original.copy(notebook = Notebook(
            pages.map { it.copy(color = 123, width = 8f, undo = emptyList()) }, current = 1)))
        val drive = FakeDrive(remote)
        assertSame(local, syncCloudLibrary(drive, local, emptySet()) { true }.library)
        assertEquals(1, drive.reads)
        assertEquals(0, drive.writes)
    }

    @Test fun receivingRemoteInkKeepsTheOpenPageWhenItStillExists() {
        val local = book("Before", 1).let {
            it.copy(notebook = Notebook(it.notebook.pages + NoteDocument(), current = 1))
        }
        val remote = book("After", 2).let {
            it.copy(notebook = Notebook(it.notebook.pages + NoteDocument(), current = 0))
        }
        val drive = FakeDrive(library(remote))
        val baseline=CloudSyncResult(drive.file.copy(version=0),library(local))
        val result = syncCloudLibrary(drive, library(local), emptySet(), baseline) { true }
        assertEquals(1, result.library.selected?.notebook?.current)
        assertEquals("After", result.library.selected?.notebook?.pages?.first()?.strokes?.first()?.text)
        assertEquals(0, drive.writes)
    }

    @Test fun aSuccessfulSyncAppliesTheFinalRevisionWithoutDeliveringAnIntermediatePageLayout() {
        val original = library(book("Original", 1))
        val drive = FakeDrive(original)
        val checkpoint = CloudSyncResult(drive.file, original)
        val addedPage = original.selected!!.notebook.insertPage(0)
        drive.replace(library(original.selected!!.copy(notebook = addedPage, modified = 2)))
        val edited = addedPage.copy(pages = listOf(addedPage.pages[0].add(
            book("Windows edit", 3).notebook.page.strokes.single()), addedPage.pages[1]))
        drive.edits = listOf(DesktopEdit(2, original.selected!!.copy(notebook = edited, modified = 3)))
        val observed = mutableListOf<CloudSyncResult>()
        val synced = syncCloudLibrary(drive, original, emptySet(), checkpoint, onRemote = observed::add) { true }
        assertEquals(emptyList<CloudSyncResult>(), observed)
        assertEquals(listOf(synced.library.selected), synced.library.books)
        assertEquals(edited.pages, synced.library.selected!!.notebook.pages)
        assertEquals(1, drive.writes)
        val next = syncCloudLibrary(drive, synced.library, emptySet(), synced) { true }
        assertEquals(synced, next)
        assertEquals(1, drive.writes)
    }

    private class FakeDrive(var library: NotebookLibrary) : CloudLibraryStore {
        var file = CloudFile("drive-library", 1)
        var reads = 0
        var writes = 0
        var edits = emptyList<DesktopEdit>()
        var beforeWrite: () -> Unit = {}

        fun replace(next: NotebookLibrary) {
            library = next
            file = file.copy(version = file.version + 1)
        }

        override fun findLibrary() = file
        override fun desktopEdits() = edits

        override fun readLibrary(file: CloudFile): NotebookLibrary {
            reads++
            return library
        }

        override fun writeLibrary(expected: CloudFile?, library: NotebookLibrary): CloudFile {
            beforeWrite()
            if (expected != file) throw CloudVersionChanged()
            writes++
            replace(library)
            return file
        }
    }
}
