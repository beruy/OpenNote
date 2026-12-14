package com.opennote.app

import java.io.IOException
import java.nio.file.Files
import java.util.Base64
import java.util.Random
import org.junit.Assert.*
import org.junit.Test

class CloudChunksTest {
    @Test fun sharedContentNeverCopiesUndoIntoANewNotebookAndExistingHistoryKeepsItsDiskIdentity() {
        val directory = Files.createTempDirectory("cloud-local-history").toFile()
        try {
            val page = NoteDocument().add(Ink(objectPoints(0f,0f,1f,1f), 0, 1f, InkTool.IMAGE, image = "QUJD"))
            val source = NotebookLibrary(listOf(NamedNotebook("old", "Existing", Notebook(listOf(page)), modified = 1)), "old")
            val cache = CloudChunkCache(directory).apply { installed = source }
            val transfer = CloudChunkTransfer(cache)
            val objects = mutableMapOf<String, ByteArray>()
            fun upload(hash: String, media: Boolean, bytes: ByteArray) = "object-${objects.size}".also { objects[it] = bytes }
            val newBook = source.copy(books = source.books + NamedNotebook("new", "New",
                Notebook(listOf(page.copy(undo = emptyList()))), modified = 2), selectedId = "new")
            val root = transfer.prepare(newBook, null, null, ::upload)
            val received = transfer.receive(root, { _, _ -> fail("Shared content is already installed"); byteArrayOf() })
            assertTrue(received.selected!!.notebook.page.undo.isEmpty())
            val renamed = source.rename("old", "Renamed")
            val update = transfer.prepare(renamed, null, null, ::upload)
            val reconciled = reconcileCloudLibrary(source, transfer.receive(update, { _, _ -> fail("Shared content is installed"); byteArrayOf() }), source)
            assertSame(page, reconciled.selected!!.notebook.page)
        } finally { directory.deleteRecursively() }
    }

    @Test fun exportCrossPlatformFixtureWhenRequested() {
        val destination = System.getProperty("opennote.cloudFixture")
        org.junit.Assume.assumeTrue(destination != null)
        val directory = Files.createTempDirectory("cloud-cross-platform").toFile()
        try {
            val source = NotebookLibrary().create("Ink", "ink").create("PDF", "pdf").let { library ->
                library.metadata("pdf") { it.copy(notebook = Notebook(listOf(NoteDocument(strokes = listOf(
                    Ink(objectPoints(0f,0f,1f,1f), 0, 1f, InkTool.IMAGE, image = "QUJD")), undo = emptyList())))) }
            }
            val out = java.io.File(destination!!).apply { mkdirs() }
            var count = 0
            val root = CloudChunkTransfer(CloudChunkCache(directory)).prepare(source, null, null, { _, _, bytes ->
                "object-${count++}".also { java.io.File(out, "$it.bin").writeBytes(bytes) }
            })
            java.io.File(out, "root.json").writeBytes(root.encode())
        } finally { directory.deleteRecursively() }
    }

    private fun library(): NotebookLibrary {
        val random = Random(51)
        val pages = List(12) {
            val image = Base64.getEncoder().encodeToString(ByteArray(1536 * 1024).also(random::nextBytes))
            NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f,
                InkTool.IMAGE, image = image)), undo = emptyList())
        }
        return NotebookLibrary(listOf(NamedNotebook("pdf", "PDF", Notebook(pages), modified = 1)), "pdf")
    }

    @Test fun capacityCountsAnImageSharedByManyPagesOnce() {
        val image = Base64.getEncoder().encodeToString(ByteArray(1536 * 1024).also(Random(7)::nextBytes))
        val pages = List(40) { index ->
            NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f, InkTool.IMAGE, image = image),
                Ink(listOf(InkPoint(0.1f * (index % 9), 0.5f), InkPoint(0.9f, 0.5f)), 0, 2f)), undo = emptyList())
        }
        val library = NotebookLibrary(listOf(NamedNotebook("book", "Book", Notebook(pages), modified = 1)), "book")
        val offer = LocalPullOffer(LocalSyncPatch(NotebookLibrary(), library), LocalPageIndex())
        assertTrue(offer.expandedLibraryBytes < image.length + 256L * 1024)
    }

    @Test fun editingOnePdfPageTransfersOnlyInkAndNeverResendsItsImageOrOtherPages() {
        val directory = Files.createTempDirectory("cloud-chunks").toFile()
        try {
            val source = library()
            val offer = LocalPullOffer(LocalSyncPatch(NotebookLibrary(), source), LocalPageIndex())
            // Distinct images are counted once each, plus the small page records that refer to them.
            val images = source.books.sumOf { book -> book.notebook.pages.sumOf { page -> page.strokes.sumOf { it.image.length.toLong() } } }
            val encoded = source.books.sumOf { book -> encodedSize { NotebookCodec.write(book.notebook, it) }.toLong() }
            assertTrue(offer.expandedLibraryBytes in images..encoded + 4096)
            val cache = CloudChunkCache(directory)
            val transfer = CloudChunkTransfer(cache)
            val objects = mutableMapOf<String, ByteArray>()
            var uploaded = 0L
            var mediaUploads = 0
            fun upload(hash: String, media: Boolean, bytes: ByteArray): String {
                uploaded += bytes.size
                if (media) mediaUploads++
                val id = "object-${objects.size}"
                objects[id] = bytes
                return id
            }
            val first = transfer.prepare(source, null, "legacy-backup", ::upload)
            assertTrue(uploaded > 24L * 1024 * 1024)
            assertEquals(12, mediaUploads)
            val edit = source.metadata("pdf") { book -> book.copy(modified = 2,
                notebook = book.notebook.withPage(book.notebook.page.add(
                    Ink(objectPoints(.1f, .1f, .4f, .2f), 0, 1f, InkTool.TEXT, text = "One new line")))) }
            uploaded = 0L;mediaUploads = 0
            val count = objects.size
            val second = transfer.prepare(edit, first, null, ::upload)
            assertEquals(1, objects.size - count)
            assertEquals(0, mediaUploads)
            assertTrue("Only the changed page's small ink description should upload", uploaded < 8192)
            assertTrue(second.encode().size < 16384)
            assertEquals("legacy-backup", second.legacyBackup)
            cache.installed = source
            var downloaded = 0L
            val restored = transfer.receive(CloudChunkRoot.decode(second.encode()), { id, media ->
                assertFalse("The PDF background is already installed", media)
                objects.getValue(id).also { downloaded += it.size }
            })
            assertTrue(downloaded < 8192)
            assertTrue(edit.sameCloudContent(restored))
            assertTrue("A small live edit must reuse the already-open notebook", restored.selected!!.loaded)
            for (index in 1 until source.selected!!.notebook.pages.size)
                assertSame("Unchanged pages must retain their disk identity", source.selected!!.notebook.pages[index], restored.selected!!.notebook.pages[index])
            val store = LibraryStore(directory.resolve("library"))
            store.write(source)
            val reconciled = reconcileCloudLibrary(source, restored, source)
            store.write(reconciled)
            assertEquals("One edited page must not rewrite every PDF image", 1, store.lastPagesWritten)
            uploaded = 0L
            val renamed = edit.rename("pdf", "Renamed")
            val third = transfer.prepare(renamed, second, null, ::upload)
            assertEquals(0L, uploaded)
            cache.installed = edit
            assertTrue(renamed.sameCloudContent(transfer.receive(third, { _, _ -> fail("Metadata needs no objects"); byteArrayOf() })))
            val added = renamed.create("New PDF", "new").metadata("new") { it.copy(notebook = Notebook(listOf(
                NoteDocument(strokes = listOf(Ink(objectPoints(0f,0f,1f,1f), 0, 1f,
                    InkTool.IMAGE, image = "REVG")), undo = emptyList())))) }
            uploaded = 0L;mediaUploads = 0
            val beforeAdding = objects.size
            val fourth = transfer.prepare(added, third, null, ::upload)
            assertEquals("Adding a notebook needs only its own page and media", 2, objects.size - beforeAdding)
            assertEquals(1, mediaUploads)
            assertTrue(uploaded < 8192)
            assertTrue(third.pages.all { (hash, id) -> fourth.pages[hash] == id })
            cache.installed = renamed
            assertTrue(added.sameCloudContent(transfer.receive(fourth, { id, _ -> objects.getValue(id) })))
        } finally { directory.deleteRecursively() }
    }

    @Test fun interruptedUploadsResumeWithoutRepublishingOrResendingCompletedObjects() {
        val directory = Files.createTempDirectory("cloud-chunk-retry").toFile()
        try {
            val cache = CloudChunkCache(directory).apply { scope("account-root") }
            val transfer = CloudChunkTransfer(cache, CloudChunkTransfer.DRIVE_PARALLEL_TRANSFERS)
            val source = library()
            // Uploads run in parallel, so how many finish before the failure varies; none may be sent twice.
            val objects = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
            val ids = java.util.concurrent.atomic.AtomicInteger()
            val calls = java.util.concurrent.atomic.AtomicInteger()
            assertThrows(IOException::class.java) {
                transfer.prepare(source, null, null, { _, _, bytes ->
                    if (calls.incrementAndGet() == 4) throw IOException("Disconnected")
                    "object-${ids.getAndIncrement()}".also { objects[it] = bytes }
                })
            }
            val completed = objects.size
            assertTrue(completed in 3 until 24)
            calls.set(0)
            val restarted = CloudChunkTransfer(CloudChunkCache(directory).apply { scope("account-root") }, CloudChunkTransfer.DRIVE_PARALLEL_TRANSFERS)
            val root = restarted.prepare(source, null, null, { _, _, bytes ->
                calls.incrementAndGet()
                "object-${ids.getAndIncrement()}".also { objects[it] = bytes }
            })
            assertEquals(24 - completed, calls.get())
            assertTrue(source.sameCloudContent(restarted.receive(root, { id, _ -> objects.getValue(id) })))
            val otherAccount = CloudChunkCache(directory).apply { scope("different-account-root") }
            assertTrue(otherAccount.uploadedPages.isEmpty())
            assertTrue(otherAccount.uploadedMedia.isEmpty())
        } finally { directory.deleteRecursively() }
    }

    @Test fun corruptObjectsAndInvalidRootVersionsNeverMaterializeOverLocalNotes() {
        val directory = Files.createTempDirectory("cloud-chunk-corrupt").toFile()
        try {
            val cache = CloudChunkCache(directory)
            val source = NotebookLibrary().create("Existing", "existing")
            cache.installed = source
            val transfer = CloudChunkTransfer(cache)
            val next = source.metadata("existing") { it.copy(modified = 2, notebook = Notebook(listOf(
                NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f,
                    InkTool.IMAGE, image = "QUJD")), undo = emptyList())))) }
            val objects = mutableMapOf<String, ByteArray>()
            val root = transfer.prepare(next, null, null, { _, _, bytes ->
                "object-${objects.size}".also { objects[it] = bytes }
            })
            assertThrows(IllegalArgumentException::class.java) {
                transfer.receive(root, { id, media -> if (media) "REVG".toByteArray() else objects.getValue(id) })
            }
            assertSame(source, cache.installed)
            val invalid = org.json.JSONObject(root.encode().toString(Charsets.UTF_8)).put("version", 999).toString().toByteArray()
            assertThrows(IllegalArgumentException::class.java) { CloudChunkRoot.decode(invalid) }
        } finally { directory.deleteRecursively() }
    }
}
