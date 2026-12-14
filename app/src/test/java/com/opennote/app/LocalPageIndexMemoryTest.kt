package com.opennote.app

import java.io.File
import java.lang.ref.WeakReference
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class LocalPageIndexMemoryTest {
    @Test fun aLazyCheckpointOfferDoesNotRetainItsDecodedPages() {
        val directory = Files.createTempDirectory("checkpoint-page-index").toFile()
        try {
            val checkpoint = File(directory, "checkpoint.oncb")
            val original = diskLibrary(File(directory, "library"))
            checkpoint.outputStream().use { CloudBaselineCodec.write(CloudSyncResult(CloudFile("root", 1), original), it) }
            val lazy = CloudBaselineCodec.read(checkpoint).library
            val index = LocalPageIndex()
            val pages = index.scan(listOf(lazy))
            val references = weakOriginals(pages.values)
            collect(*references)
            val offer = LocalPullOffer(LocalSyncPatch(lazy, lazy), index)
            assertEquals(4, offer.manifest.pages.size)
            assertTrue(offer.media(offer.mediaHashes.first()).isNotEmpty())
        } finally { directory.deleteRecursively() }
    }
    private fun imagePage(value: String) = NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f),
        0, 1f, InkTool.IMAGE, image = value)), undo = emptyList())

    private fun diskLibrary(directory: File): NotebookLibrary {
        val source = NotebookLibrary(List(4) { index -> NamedNotebook("book-$index", "Book $index",
            Notebook(listOf(imagePage(('A' + index).toString().repeat(128 * 1024)))) ) }, "book-0")
        LibraryStore(directory).write(source)
        return requireNotNull(LibraryStore(directory).readIndex())
    }

    private fun collect(vararg references: WeakReference<*>) {
        repeat(20) {
            if (references.all { it.get() == null }) return
            System.gc(); System.runFinalization(); Thread.sleep(10)
        }
        assertTrue("Metadata caches must not keep decoded pages or media alive", references.all { it.get() == null })
    }

    private fun weakOriginals(pages: Collection<LocalPageIndex.Page>) = pages.map { WeakReference(it.original) }.toTypedArray()

    @Test fun liveDiskOfferKeepsFilesButDoesNotPinDecodedPages() {
        val directory = Files.createTempDirectory("sync-page-metadata").toFile()
        try {
            val source = diskLibrary(directory)
            val index = LocalPageIndex()
            val pages = index.scan(listOf(source))
            val references = weakOriginals(pages.values)
            collect(*references)
            val offer = LocalPullOffer(LocalSyncPatch(NotebookLibrary(), source), index)
            assertEquals(4, offer.manifest.pages.size)
            for (page in pages.values) {
                assertTrue(page.original.strokes.single().image.length == 128 * 1024)
                assertTrue(offer.page(page.hash).isNotEmpty())
            }
        } finally { directory.deleteRecursively() }
    }

    private fun lookup(index: LocalPageIndex, source: NotebookLibrary, hash: String): WeakReference<String> =
        WeakReference(requireNotNull(index.findMedia(source, hash)))

    @Test fun installedMediaLookupDoesNotKeepEveryImageInMemory() {
        val directory = Files.createTempDirectory("sync-media-locations").toFile()
        try {
            val source = diskLibrary(directory)
            val index = LocalPageIndex()
            val hash = index.scan(listOf(source)).values.first().mediaHashes.single()
            val image = lookup(index, source, hash)
            collect(image)
            assertEquals(128 * 1024, requireNotNull(index.findMedia(source, hash)).length)
        } finally { directory.deleteRecursively() }
    }

    private fun indexMemoryPage(index: LocalPageIndex): WeakReference<NoteDocument> {
        val note = imagePage("QUJD".repeat(1024))
        index.scan(listOf(NotebookLibrary(listOf(NamedNotebook("book", "Book", Notebook(listOf(note)))), "book")))
        return WeakReference(note)
    }

    @Test fun finishedMemoryOnlyOfferDoesNotLeakItsSourceThroughTheIndex() {
        val index = LocalPageIndex()
        collect(indexMemoryPage(index))
        assertTrue(index.scan(listOf(NotebookLibrary())).isEmpty())
    }

    private fun writeAndRelease(store: LibraryStore): WeakReference<NoteDocument> {
        val note = imagePage("QUJD".repeat(1024))
        store.write(NotebookLibrary(listOf(NamedNotebook("book", "Book", Notebook(listOf(note)))), "book"))
        return WeakReference(note)
    }

    @Test fun completedLocalWriteDoesNotKeepItsDecodedPageAlive() {
        val directory = Files.createTempDirectory("store-weak-identities").toFile()
        try {
            val store = LibraryStore(directory)
            collect(writeAndRelease(store))
            assertEquals("QUJD".repeat(1024), store.read()!!.selected!!.notebook.page.strokes.single().image)
        } finally { directory.deleteRecursively() }
    }

    @Test fun activeOfferPinsItsImmutableFilesUntilAConcurrentLocalReplacementIsSaved() {
        val directory = Files.createTempDirectory("sync-pinned-page-files").toFile()
        try {
            val store = LibraryStore(directory)
            store.write(NotebookLibrary(listOf(NamedNotebook("old", "Old", Notebook(listOf(imagePage("QUJD"))))), "old"))
            val source = requireNotNull(store.readIndex())
            val offer = LocalPullOffer(LocalSyncPatch(NotebookLibrary(), source), LocalPageIndex())
            store.write(NotebookLibrary().create("Replacement", "new"))
            System.gc()
            assertEquals("QUJD", offer.media(offer.mediaHashes.single()).toString(Charsets.US_ASCII))
            assertTrue(offer.page(offer.manifest.pages.single()).isNotEmpty())
            assertEquals("Replacement", store.read()!!.selected!!.name)
        } finally { directory.deleteRecursively() }
    }
}
