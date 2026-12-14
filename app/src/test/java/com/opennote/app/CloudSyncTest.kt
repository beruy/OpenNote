package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Merging this device's library with the Google Drive copy. */
class CloudSyncTest {
    private fun book(id: String, modified: Long, name: String = id, folder: String = "") =
        NamedNotebook(id, name, Notebook(), folder = folder, modified = modified)

    @Test fun newerNotebookWinsAndBothSidesAreKept() {
        val local = NotebookLibrary(listOf(book("a", 10, "A local"), book("b", 5)), "a")
        val remote = NotebookLibrary(listOf(book("a", 20, "A remote"), book("c", 1)), "c")
        val merged = syncMerge(local, remote)
        assertEquals(listOf("a", "b", "c"), merged.books.map { it.id })
        assertEquals("A remote", merged.books[0].name)
        assertEquals("a", merged.selectedId)
    }

    @Test fun remoteEditsKeepTheOpenPagesLocalDrawingSettings() {
        val localPage = NoteDocument(color = 0xFF345678.toInt(), width = 9f, highlighterColor = 0x66334455)
        val remoteInk = Ink(listOf(InkPoint(.5f, .5f)), 0xFFAB4321.toInt(), 12f, penStyle = PenStyle.OIL)
        val mine = book("a", 10).copy(notebook = Notebook(listOf(NoteDocument(), localPage), current = 1))
        val theirs = book("a", 20).copy(notebook = Notebook(listOf(NoteDocument(strokes = listOf(remoteInk)))))
        val local = NotebookLibrary(listOf(mine), mine.id)
        val remote = NotebookLibrary(listOf(theirs), theirs.id)
        for (merged in listOf(
            syncMerge(local, remote),
            reconcileCloudLibrary(local, remote, local),
            reconcileCloudLibrary(local, remote, base = null),
            applyDesktopEdits(local, listOf(DesktopEdit(10, theirs)))
        )) {
            val notebook = merged.books.first { it.id == mine.id }.notebook
            assertEquals(0, notebook.current)
            assertEquals(listOf(remoteInk), notebook.page.strokes)
            assertEquals(localPage.color, notebook.page.color)
            assertEquals(localPage.width, notebook.page.width, 0f)
            assertEquals(localPage.highlighterColor, notebook.page.highlighterColor)
        }
    }

    @Test fun driveWinsATieAndDeletedNotebooksStayDeleted() {
        val local = NotebookLibrary(listOf(book("a", 10, "Mine")), "a")
        val remote = NotebookLibrary(listOf(book("a", 10, "Theirs"), book("gone", 3)), "a")
        val merged = syncMerge(local, remote, deleted = setOf("gone"))
        assertEquals(listOf("Theirs"), merged.books.map { it.name })
    }

    @Test fun remoteFoldersAreAdded() {
        val local = NotebookLibrary(listOf(book("a", 1)), "a")
        val remote = NotebookLibrary(listOf(book("b", 1, folder = "f1")), "b", listOf("f1"), listOf(FolderInfo("f1", "Chemistry")))
        val merged = syncMerge(local, remote)
        assertTrue("f1" in merged.folders)
        assertEquals("f1", merged.books.first { it.id == "b" }.folder)
    }

    @Test fun desktopUpdatesRequireTheSameBaseAndNeverResurrectDeletedBooks() {
        val local = NotebookLibrary(
            listOf(book("a", 10, "Tablet").copy(tags = "Study", favorite = true), book("b", 15, "Tablet edit")),
            "a", deletedBookIds = setOf("gone"))
        val edits = listOf(DesktopEdit(10, book("a", 20, "Desktop edit")),
            DesktopEdit(10, book("b", 25, "Stale desktop edit")),
            DesktopEdit(-1, book("c", 21, "New desktop note")), DesktopEdit(-1, book("gone", 22)))
        val merged = applyDesktopEdits(local, edits)
        assertEquals(listOf("Desktop edit", "Tablet edit", "New desktop note"), merged.books.map { it.name })
        assertEquals("Study", merged.books[0].tags)
        assertTrue(merged.books[0].favorite)
        assertTrue(merged === applyDesktopEdits(merged, edits))
    }

    @Test fun desktopEnvelopeReadsTheStandardNotebookPayload() {
        val source = book("windows", 50, "Türkçe ✍")
        val notebook = java.io.ByteArrayOutputStream().also {
            NotebookLibraryCodec.write(NotebookLibrary(listOf(source), source.id), it)
        }.toByteArray()
        val file = java.io.ByteArrayOutputStream().also { output ->
            java.io.DataOutputStream(output).use {
                it.writeInt(0x4F4E5758)
                it.writeInt(1)
                it.writeInt(1)
                it.writeLong(-1)
                it.writeInt(notebook.size)
                it.write(notebook)
            }
        }.toByteArray()
        assertEquals(listOf(DesktopEdit(-1, source)), readDesktopEdits(file.inputStream()))
        System.getenv("OPENNOTE_WINDOWS_SYNC_FIXTURE")?.let { path ->
            val windows = java.io.File(path)
            val incoming = windows.inputStream().use(::readDesktopEdits).single().book
            assertEquals("Windows ink ✍", incoming.name)
            assertEquals(2, incoming.notebook.pages.size)
            assertEquals(listOf(InkTool.PEN, InkTool.HIGHLIGHTER), incoming.notebook.pages[0].strokes.map { it.tool })
            val tablet = incoming.copy(name = "Android ink ✍")
            windows.resolveSibling("android-sync.onlb").outputStream().use {
                NotebookLibraryCodec.write(NotebookLibrary(listOf(tablet), tablet.id), it)
            }
        }
    }

    @Test fun desktopPreviewRequestsUseARevisionSpecificZipName() {
        val bytes = java.io.ByteArrayOutputStream().also { output ->
            java.io.DataOutputStream(output).use {
                it.writeInt(0x4F4E5758)
                it.writeInt(2)
                it.writeInt(0)
                it.writeInt(1)
                it.writeUTF("abc")
                it.writeLong(42)
            }
        }.toByteArray()
        val preview = readDesktopOutbox(bytes.inputStream()).previews.single()
        assertEquals(DesktopPreviewRequest("abc", 42), preview)
        assertEquals("OpenNote-preview-ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad-42.zip", preview.filename)
    }
}
