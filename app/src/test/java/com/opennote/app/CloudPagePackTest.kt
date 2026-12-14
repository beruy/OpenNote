package com.opennote.app

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CloudPagePackTest {
    private fun page(i: Int) = NoteDocument(strokes = listOf(Ink(listOf(InkPoint(0.01f * (i % 90), 0.2f), InkPoint(0.9f, 0.5f)), i, 2f)),
        undo = emptyList(), heading = PageHeading("Page $i", 1))

    private fun library(pages: Int) = NotebookLibrary(listOf(
        NamedNotebook("book", "Book", Notebook(List(pages) { page(it) }), modified = 1),
        NamedNotebook("pic", "Picture", Notebook(listOf(NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f,
            InkTool.IMAGE, image = "QUJD")), undo = emptyList()))), modified = 2)), "book")

    private class Remote {
        val files = java.util.Collections.synchronizedMap(linkedMapOf<String, ByteArray>())
        var uploads = 0; var downloads = 0; var ranges = 0
        @Synchronized fun upload(hash: String, media: Boolean, bytes: ByteArray) = "file-${files.size}".also { files[it] = bytes; uploads++ }
        @Synchronized fun download(id: String, media: Boolean) = files.getValue(id).also { downloads++ }
        @Synchronized fun range(id: String, first: Long, last: Long) = files.getValue(id).copyOfRange(first.toInt(), last.toInt() + 1).also { ranges++ }
    }

    private fun <T> temporary(block: (java.io.File) -> T): T {
        val directory = Files.createTempDirectory("cloud-packs").toFile()
        try { return block(directory) } finally { directory.deleteRecursively() }
    }

    @Test fun manyPagesUploadAsAFewPacksAndArriveIntact() = temporary { directory ->
        val source = library(900)
        val remote = Remote()
        val root = CloudChunkTransfer(CloudChunkCache(java.io.File(directory, "out")), 4, packPages = true)
            .prepare(source, null, null, remote::upload)
        // 901 pages in packs of at most 400, plus one image.
        assertEquals(4, remote.uploads)
        val decoded = CloudChunkRoot.decode(root.encode())
        assertEquals(4, org.json.JSONObject(String(root.encode())).getInt("version"))
        val withRanges = CloudChunkTransfer(CloudChunkCache(java.io.File(directory, "in-ranges")), 4)
            .receive(decoded, remote::download, downloadRange = remote::range)
        assertTrue(source.sameCloudContent(withRanges))
        assertTrue("ranged requests, not one per page", remote.ranges in 1..12)
        val withoutRanges = CloudChunkTransfer(CloudChunkCache(java.io.File(directory, "in-whole")))
            .receive(decoded, remote::download)
        assertTrue(source.sameCloudContent(withoutRanges))
    }

    @Test fun editingOnePageUploadsOneSmallPack() = temporary { directory ->
        val source = library(300)
        val remote = Remote()
        val transfer = CloudChunkTransfer(CloudChunkCache(directory), 1, packPages = true)
        val first = transfer.prepare(source, null, null, remote::upload)
        val before = remote.uploads
        val book = source.books[0]
        val edited = source.copy(books = listOf(book.copy(notebook = book.notebook.copy(
            pages = book.notebook.pages.toMutableList().also { it[150] = page(150).add(Ink(listOf(InkPoint(0.1f, 0.1f), InkPoint(0.2f, 0.3f)), 7, 3f)).copy(undo = emptyList()) }),
            modified = 5), source.books[1]))
        val second = transfer.prepare(edited, first, null, remote::upload)
        assertEquals(1, remote.uploads - before)
        val newest = "file-${remote.files.size - 1}"
        assertEquals(1, second.pages.values.count { ref -> PagePackRef.parse(ref)?.fileId == newest })
    }

    @Test fun unpackedRootsAreStillReadAndPackReferencesNeedVersionFour() = temporary { directory ->
        val source = library(5)
        val remote = Remote()
        val plain = CloudChunkTransfer(CloudChunkCache(java.io.File(directory, "plain"))).prepare(source, null, null, remote::upload)
        assertTrue(plain.pages.values.none { PagePackRef.parse(it) != null })
        val received = CloudChunkTransfer(CloudChunkCache(java.io.File(directory, "in")))
            .receive(CloudChunkRoot.decode(plain.encode()), remote::download, downloadRange = remote::range)
        assertTrue(source.sameCloudContent(received))
        assertEquals(0, remote.ranges)
        val packed = CloudChunkTransfer(CloudChunkCache(java.io.File(directory, "packed")), packPages = true)
            .prepare(source, null, null, remote::upload)
        val json = org.json.JSONObject(String(packed.encode())).put("version", 3)
        assertThrows(IllegalArgumentException::class.java) { CloudChunkRoot.decode(json.toString().toByteArray()) }
        assertNull(PagePackRef.parse("file-1@12+0"))
        assertNull(PagePackRef.parse("file 1@12+5"))
        assertEquals(PagePackRef("file-1", 12, 5), PagePackRef.parse("file-1@12+5"))
    }
}
