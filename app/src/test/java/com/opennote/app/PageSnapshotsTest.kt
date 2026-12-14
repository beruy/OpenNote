package com.opennote.app

import java.lang.ref.WeakReference
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class PageSnapshotsTest {
    @Test fun transformedDiskBooksReuseUnchangedFilesAlreadyInTheMainStore() {
        val directory = Files.createTempDirectory("snapshot-main-store-alias").toFile()
        try {
            val store = LibraryStore(directory)
            val source = NotebookLibrary(listOf(NamedNotebook("a", "Book", Notebook(List(3) { NoteDocument() }))), "a")
            val saved = store.write(source, pinSnapshot = true)
            val transformed = saved.selected!!.notebook.mapStoredPages { index, page ->
                if (index == 1) page.copy(bookmarked = true) else page
            }
            store.write(saved.update(transformed))
            assertEquals(1, store.lastPagesWritten)
            assertTrue(store.read()!!.selected!!.notebook.pages[1].bookmarked)
        } finally { directory.deleteRecursively() }
    }
    @Test fun unchangedStoredPagesKeepTheirFilesWhenAnotherPageIsTransformed() {
        val storage = PageSnapshots()
        val pages = storage.pages(listOf(storage.write(NoteDocument()), storage.write(NoteDocument())))
        val source = Notebook(pages)
        assertSame(source, source.mapStoredPages { _, page -> page.copy() })
        val changed = source.mapStoredPages { index, page -> if (index == 1) page.copy(bookmarked = true) else page }
        assertEquals(pages.file(0), changed.onDisk!!.file(0))
        assertNotEquals(pages.file(1), changed.onDisk!!.file(1))
        assertTrue(changed.pages[1].bookmarked)
        PageSnapshots()
        assertEquals(source.pages[0], changed.pages[0])
    }
    private fun imagePage(value: String) = NoteDocument(strokes = listOf(
        Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f, InkTool.IMAGE, image = value)), undo = emptyList())

    private fun snapshot(): Pair<DiskNotebookPages, WeakReference<NoteDocument>> {
        val storage = PageSnapshots()
        val page = imagePage("QUJD".repeat(16_384))
        return storage.pages(listOf(storage.write(page))) to WeakReference(page)
    }

    @Test fun temporaryPagesReleaseDecodedObjectsAndKeepTheirFilesForLiveReaders() {
        val (pages, decoded) = snapshot()
        repeat(40) { if (decoded.get() != null) { System.gc(); Thread.sleep(10) } }
        assertNull("The disk snapshot must not retain decoded pages", decoded.get())
        PageSnapshots() // Pruning must not remove files owned by a live page list.
        assertEquals("QUJD".repeat(16_384), pages[0].strokes.single().image)
    }

    @Test fun aForeignSnapshotCanBeOpenedAndSavedIntoTheMainLibrary() {
        val directory = Files.createTempDirectory("snapshot-open-save").toFile()
        try {
            val pages = snapshot().first
            val source = NotebookLibrary(listOf(NamedNotebook("a", "Imported", Notebook(pages))), "a")
            val store = LibraryStore(directory)
            val loaded = store.readNotebook(source.selected!!)
            assertEquals(pages[0], loaded.page)
            store.write(source.withLoadedNotebook("a", loaded))
            assertEquals(loaded, store.read()!!.selected!!.notebook)
        } finally { directory.deleteRecursively() }
    }

    @Test fun recoverySnapshotsPinFilesAcrossLaterSavesWithoutKeepingDecodedPages() {
        val directory = Files.createTempDirectory("recovery-pinned-save").toFile()
        try {
            val store = LibraryStore(directory)
            val original = NotebookLibrary(listOf(NamedNotebook("a", "Original", Notebook(listOf(imagePage("QUJD"))))), "a")
            val saved = store.write(original, pinSnapshot = true)
            store.write(NotebookLibrary().create("Replacement", "b"))
            System.gc()
            assertNotNull(saved.selected!!.notebook.onDisk)
            assertEquals("QUJD", saved.selected!!.notebook.page.strokes.single().image)
            assertEquals("Replacement", store.read()!!.selected!!.name)
        } finally { directory.deleteRecursively() }
    }

    @Test fun releasingASavedBookNeverReplacesANewerEditOrTheVisibleNotebook() {
        val directory = Files.createTempDirectory("release-saved-books").toFile()
        try {
            val original = NotebookLibrary().create("First", "a").create("Second", "b")
            val disk = LibraryStore(directory).write(original, pinSnapshot = true)
            val released = original.releaseSavedBooks(original, disk, setOf("a", "b"), setOf("b"))
            assertFalse(released.books.first { it.id == "a" }.loaded)
            assertSame(original.selected, released.selected)
            val edited = original.metadata("a") { it.copy(name = "A newer name") }
            assertSame(edited, edited.releaseSavedBooks(original, disk, setOf("a"), setOf("b")))
        } finally { directory.deleteRecursively() }
    }
}
