package com.opennote.app

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class LibraryStoreTest {
    private val ink = Ink(listOf(InkPoint(0.2f, 0.2f), InkPoint(0.3f, 0.3f)), 0, 2f)
    private fun tempDir(): File = Files.createTempDirectory("opennote-store").toFile().also { it.deleteOnExit() }
    private fun pageFiles(dir: File) = File(dir, "pages").listFiles()!!.map { it.name }.toSet()
    private fun library(vararg pages: NoteDocument) =
        NotebookLibrary(listOf(NamedNotebook("a", "Physics", Notebook(pages.toList()))), "a")

    @Test fun emptyDirectoryHasNoLibraryYet() {
        assertNull(LibraryStore(tempDir()).read())
    }

    @Test fun libraryRoundTripsThroughIndexAndPageFiles() {
        val dir = tempDir()
        val original = NotebookLibrary(listOf(
            NamedNotebook("a", "Physics", Notebook(listOf(NoteDocument().add(ink), NoteDocument(template = PageTemplate.GRID)), 1)),
            NamedNotebook("b", "Café notes", Notebook())), "b")
        LibraryStore(dir).write(original)
        assertEquals(3, pageFiles(dir).size)
        assertEquals(original, LibraryStore(dir).read())
    }

    @Test fun largeLibraryIsReadInPageOrderAndNotRewritten() {
        val dir = tempDir()
        fun pages(count: Int, offset: Int) = List(count) { i ->
            (0..(i + offset) % 5).fold(NoteDocument(heading = PageHeading("Page ${i + offset}", 1))) { page, _ -> page.add(ink) }
        }
        val original = NotebookLibrary(listOf(
            NamedNotebook("a", "Physics", Notebook(pages(30, 0), 7)),
            NamedNotebook("b", "Empty", Notebook()),
            NamedNotebook("c", "Chemistry", Notebook(pages(25, 100), 3))), "c")
        LibraryStore(dir).write(original)
        val reopened = LibraryStore(dir)
        val loaded = reopened.read()
        assertEquals(original, loaded)
        reopened.write(loaded!!)
        assertEquals(0, reopened.lastPagesWritten)
    }

    @Test fun notebookAboveTheOldThousandPageLimitRoundTrips() {
        val dir = tempDir()
        val pages = List(1_500) { i -> NoteDocument(heading = PageHeading("Page $i", 1)) }
        val original = NotebookLibrary(listOf(NamedNotebook("a", "Long book", Notebook(pages, 1_234))), "a")
        LibraryStore(dir).write(original)
        assertEquals(original, LibraryStore(dir).read())
        val bytes = java.io.ByteArrayOutputStream().also { NotebookCodec.write(original.books[0].notebook, it) }.toByteArray()
        assertEquals(original.books[0].notebook, NotebookCodec.read(bytes.inputStream()))
    }

    @Test fun unreadablePageInALargeLibraryStillFailsTheLoad() {
        val dir = tempDir()
        LibraryStore(dir).write(library(*Array(20) { NoteDocument().add(ink) }))
        File(dir, "pages").listFiles()!!.first().writeBytes(byteArrayOf(1, 2, 3))
        assertThrows(Exception::class.java) { LibraryStore(dir).read() }
    }

    @Test fun onlyChangedPagesAreWritten() {
        val dir = tempDir()
        val store = LibraryStore(dir)
        val first = library(NoteDocument().add(ink), NoteDocument(), NoteDocument())
        store.write(first)
        assertEquals(3, store.lastPagesWritten)
        val book = first.selected!!.notebook
        val edited = first.update(book.withPage(book.page.add(ink)))
        store.write(edited)
        assertEquals(1, store.lastPagesWritten)
        store.write(edited)
        assertEquals(0, store.lastPagesWritten)
        assertEquals(3, pageFiles(dir).size)
        assertEquals(edited, LibraryStore(dir).read())
    }

    @Test fun reopenedStoreDoesNotRewriteLoadedPages() {
        val dir = tempDir()
        LibraryStore(dir).write(library(NoteDocument().add(ink), NoteDocument()))
        val reopened = LibraryStore(dir)
        val loaded = reopened.read()!!
        reopened.write(loaded.rename("a", "Physics 10"))
        assertEquals(0, reopened.lastPagesWritten)
        assertEquals("Physics 10", LibraryStore(dir).read()!!.selected!!.name)
    }

    @Test fun savingWithUnopenedBooksPreservesTheirFilesAndContents() {
        val dir = tempDir()
        val original = withUnopenedBook()
        val store = LibraryStore(dir)
        store.write(original)
        val files = pageFiles(dir)
        val uiThread = Thread.currentThread()
        val reader = java.util.concurrent.Executors.newSingleThreadExecutor()
        val startup = try { reader.submit<NotebookLibrary> { store.readSelected(uiThread)!! }.get() }
        finally { reader.shutdown() }
        val unopened = startup.books.last()
        assertFalse(unopened.loaded)
        assertEquals(20, unopened.pageCount)
        assertThrows(IllegalStateException::class.java) { unopened.notebook.page }
        val renamed = startup.rename(unopened.id, "Renamed")
        store.write(renamed)
        assertEquals(0, store.lastPagesWritten)
        assertEquals(files, pageFiles(dir))
        assertEquals(original.rename(unopened.id, "Renamed"), store.read())
    }

    @Test fun remoteEditsMergeWithAnUnopenedBookAndReachTheNextStartup() {
        val dir = tempDir()
        val base = withUnopenedBook()
        val store = LibraryStore(dir)
        store.write(base)
        val local = store.readSelected()!!
        val remote = base.metadata("cold") { book ->
            book.copy(modified = 2, notebook = book.notebook.withPage(book.notebook.page.add(ink.copy(color = 1))))
        }
        val patch = LocalSyncPatch.between(base, remote)
        val merged = patch.applyTo(local)
        assertEquals("warm", merged.selectedId)
        assertTrue(remote.books.last().sameCloudContent(merged.books.last()))
        assertEquals(listOf(0, 1), merged.books.last().notebook.page.strokes.map { it.color })
        assertSame(local.selected!!.notebook.pages.first(), merged.selected!!.notebook.pages.first())
        store.write(merged)
        assertTrue(remote.sameCloudContent(store.read()!!))
    }

    @Test fun localDeletionKeepsTheTombstoneAndOlderReadersCanFinish() {
        val dir = tempDir()
        val base = withUnopenedBook()
        val store = LibraryStore(dir)
        store.write(base)
        val startup = store.readSelected()!!
        val removedBook = startup.books.last()
        val deleted = startup.delete(removedBook.id)
        store.write(deleted)
        assertEquals(deleted, store.read())
        assertTrue(removedBook.id in store.read()!!.deletedBookIds)
        assertEquals(base.books.last().notebook, removedBook.notebook.loaded())
        assertEquals(deleted, reconcileCloudLibrary(deleted, base, base))
    }

    @Test fun conflictingRemoteChangeKeepsBothVersionsOfAnUnopenedBook() {
        val dir = tempDir()
        val base = withUnopenedBook()
        fun edit(color: Int) = base.metadata("cold") {
            val page = it.notebook.page.copy(strokes = listOf(ink.copy(color = color)), undo = emptyList())
            it.copy(modified = 2, notebook = it.notebook.withPage(page))
        }
        val store = LibraryStore(dir)
        store.write(edit(1))
        val local = store.readSelected()!!
        val merged = reconcileCloudLibrary(local, edit(2), base = null)
        val editions = merged.books.filter { it.id == "cold" || it.conflictSourceId == "cold" }
        assertEquals(2, editions.size)
        assertEquals(setOf(1, 2), editions.map { it.notebook.page.strokes.single().color }.toSet())
        store.write(merged)
        assertEquals(setOf(1, 2), store.read()!!.books.filter { it.id in editions.map { book -> book.id } }
            .map { it.notebook.pages.first().strokes.single().color }.toSet())
    }

    @Test fun backupsIncludeUnopenedBooksAndTheirPageHistories() {
        val dir = tempDir()
        val store = LibraryStore(dir)
        val original = withUnopenedBook()
        store.write(original)
        val startup = store.readSelected()!!
        val output = java.io.ByteArrayOutputStream()
        NotebookBackups.write(startup, File(dir, "videos"), output)
        NotebookBackups.prepare(output.toByteArray().inputStream(), File(dir, "restore")).use { prepared ->
            assertEquals(original, prepared.library.copy(books = prepared.library.books.map {
                it.copy(notebook = it.notebook.loaded())
            }))
        }
    }

    private fun withUnopenedBook() = NotebookLibrary(listOf(
        NamedNotebook("warm", "Selected", Notebook()),
        NamedNotebook("cold", "Unopened", Notebook(List(20) { index ->
            NoteDocument(heading = PageHeading("Page $index", 1)).add(ink)
        }), modified = 1)
    ), "warm")

    @Test fun deletedPagesAndNotebooksLoseTheirFiles() {
        val dir = tempDir()
        val store = LibraryStore(dir)
        val three = library(NoteDocument(), NoteDocument().add(ink), NoteDocument())
        store.write(three)
        store.write(three.update(three.selected!!.notebook.deleteCurrent()))
        assertEquals(2, pageFiles(dir).size)
        store.write(NotebookLibrary())
        assertTrue(pageFiles(dir).isEmpty())
        assertEquals(NotebookLibrary(), LibraryStore(dir).read())
    }

    @Test fun missingOrDamagedPageFilesAreReportedNotSilentlyDropped() {
        val dir = tempDir()
        LibraryStore(dir).write(library(NoteDocument().add(ink), NoteDocument()))
        val page = File(dir, "pages").listFiles()!!.first()
        page.writeBytes(page.readBytes().copyOf(10))
        assertThrows(Exception::class.java) { LibraryStore(dir).read() }
        page.delete()
        assertThrows(Exception::class.java) { LibraryStore(dir).read() }
    }

    @Test fun indexCannotPointOutsideThePagesFolder() {
        val dir = tempDir()
        LibraryStore(dir).write(library(NoteDocument()))
        val index = File(dir, LibraryStore.INDEX_NAME)
        val name = pageFiles(dir).single()
        val bytes = index.readBytes()
        val text = String(bytes, Charsets.ISO_8859_1)
        val start = text.indexOf(name)
        val evil = "../../../../../../../../../etc/passwd.onote".padEnd(name.length).take(name.length)
        val patched = bytes.copyOf().also { evil.toByteArray(Charsets.ISO_8859_1).copyInto(it, start) }
        index.writeBytes(patched)
        assertThrows(IllegalArgumentException::class.java) { LibraryStore(dir).read() }
    }
}
