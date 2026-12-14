package com.opennote.app

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class StreamingRestoreTest {
    @Test fun portableBackupBeyondTheOld256MiBLimitRestoresToDiskBackedPages() {
        val directory = Files.createTempDirectory("backup-above-256mib").toFile()
        try {
            val page = NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f,
                InkTool.IMAGE, image = "A".repeat(1024 * 1024))), undo = emptyList())
            val source = NotebookLibrary(listOf(NamedNotebook("a", "Large backup", Notebook(List(260) { page }))), "a")
            val archive = directory.resolve("backup.zip")
            archive.outputStream().use { NotebookBackups.write(source, directory.resolve("videos"), it) }
            archive.inputStream().use { input ->
                NotebookBackups.prepare(input, directory.resolve("restored-videos")).use { prepared ->
                    val book = prepared.library.selected!!
                    assertNotNull("Restore must not materialize the whole notebook", book.notebook.onDisk)
                    assertEquals(260, book.pageCount)
                    assertEquals(page, book.notebook.pages.first())
                    assertEquals(page, book.notebook.pages.last())
                }
            }
            val plain = directory.resolve("plain.onlb")
            plain.outputStream().use { NotebookBackups.writePlain(source, it) }
            assertTrue("The plain export must exceed the former budget", plain.length() > 256L * 1024 * 1024)
            plain.inputStream().use { input ->
                NotebookBackups.prepare(input, directory.resolve("plain-videos")).use { prepared ->
                    assertNotNull(prepared.library.selected!!.notebook.onDisk)
                    assertEquals(260, prepared.library.selected!!.pageCount)
                    assertEquals(page, prepared.library.selected!!.notebook.pages.last())
                }
            }
        } finally { directory.deleteRecursively() }
    }

    @Test fun completedCloudReceiveStoresPagesOnDiskAndPreservesTheirContent() {
        val directory = Files.createTempDirectory("cloud-disk-receive").toFile()
        try {
            val source = NotebookLibrary(listOf(NamedNotebook("a", "Received", Notebook(List(20) { index ->
                NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f), index, 1f,
                    InkTool.IMAGE, image = ('A' + index).toString().repeat(128 * 1024))), undo = emptyList())
            }))), "a")
            val objects = mutableMapOf<String, ByteArray>()
            val root = CloudChunkTransfer(CloudChunkCache(directory.resolve("out")), packPages = true)
                .prepare(source, null, null, { _, _, bytes -> "file-${objects.size}".also { objects[it] = bytes } })
            val receiverCache = CloudChunkCache(directory.resolve("in"))
            val transfer = CloudChunkTransfer(receiverCache, 4)
            val received = transfer.receive(root, { id, _ -> objects.getValue(id) })
            assertTrue(received.books.all { it.notebook.onDisk != null })
            assertTrue(source.sameCloudContent(received))

            val requests = root.pages.keys.map { LocalPullReceive.Request(it, media = false) }
            val legacy = CloudChunkRoot(root.manifest, root.pages.mapValues { "plain-file" }, root.media)
            assertEquals("Unknown-size legacy pages need a conservative batch", 1, transfer.boundedBatch(requests, legacy).size)
            val largePacked = CloudChunkRoot(root.manifest, root.pages.mapValues { "pack-file@0+8388608" }, root.media)
            assertEquals("Large packed pages must respect the byte budget", 2, transfer.boundedBatch(requests, largePacked).size)

            val store = LibraryStore(directory.resolve("installed"))
            store.write(received)
            val edited = source.metadata("a") { book -> book.copy(modified = 2, notebook = book.notebook.withPage(
                book.notebook.page.add(Ink(objectPoints(.1f, .1f, .2f, .2f), 0, 1f, InkTool.TEXT, text = "One edit")))) }
            val update = CloudChunkTransfer(CloudChunkCache(directory.resolve("update")), packPages = true)
                .prepare(edited, root, null, { _, _, bytes -> "file-${objects.size}".also { objects[it] = bytes } })
            receiverCache.installed = received
            val changed = transfer.receive(update, { id, media ->
                assertFalse("Installed media must not transfer again", media)
                objects.getValue(id)
            })
            store.write(changed)
            assertEquals("Disk-backed receives must reuse unchanged immutable page files", 1, store.lastPagesWritten)
            assertTrue(edited.sameCloudContent(requireNotNull(store.read())))
        } finally { directory.deleteRecursively() }
    }
}
