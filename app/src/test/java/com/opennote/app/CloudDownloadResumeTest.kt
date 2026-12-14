package com.opennote.app

import java.io.IOException
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import org.junit.Assert.*
import org.junit.Test

class CloudDownloadResumeTest {
    private fun library(): NotebookLibrary {
        val pages = List(3) { index ->
            val image = Base64.getEncoder().encodeToString(ByteArray(256 * 1024) { (it + index).toByte() })
            NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f,
                InkTool.IMAGE, image = image)), undo = emptyList())
        }
        return NotebookLibrary(listOf(NamedNotebook("book", "Book", Notebook(pages), modified = 1)), "book")
    }

    @Test fun completedParallelMediaSurviveAnotherDownloadFailingAndAnAppRestart() {
        val directory = Files.createTempDirectory("cloud-download-resume").toFile()
        try {
            val source = library()
            val objects = mutableMapOf<String, ByteArray>()
            val root = CloudChunkTransfer(CloudChunkCache(directory.resolve("sender"))).prepare(source, null, null,
                { _, _, bytes -> "object-${objects.size}".also { objects[it] = bytes } })
            val failedId = root.media.values.elementAt(1)
            val receiverDirectory = directory.resolve("receiver")
            val cache = CloudChunkCache(receiverDirectory)
            val original = NotebookLibrary().create("Local notes", "local")
            cache.installed = original
            val completed = ConcurrentHashMap.newKeySet<String>()
            assertThrows(IOException::class.java) {
                CloudChunkTransfer(cache, 3).receive(root, { id, media ->
                    if (id == failedId) throw IOException("Connection interrupted")
                    objects.getValue(id).also { if (media) completed += id }
                })
            }
            assertSame("A partial download must not publish a library", original, cache.installed)
            assertTrue("At least the first media download completed before the failure was observed", completed.isNotEmpty())
            for ((hash, id) in root.media) if (id in completed) {
                assertNotNull("A successful parallel download must survive a sibling failure", cache.disk.read(hash))
            }

            val resumedMedia = mutableSetOf<String>()
            val restarted = CloudChunkCache(receiverDirectory).apply { installed = original }
            val received = CloudChunkTransfer(restarted).receive(root, { id, media ->
                if (media) {
                    assertFalse("Verified media must not be downloaded twice after restart", id in completed)
                    resumedMedia += id
                }
                objects.getValue(id)
            })
            assertEquals(root.media.values.toSet() - completed, resumedMedia)
            assertTrue(source.sameCloudContent(received))
        } finally { directory.deleteRecursively() }
    }

    @Test fun corruptedParallelMediaAreRejectedBeforeTheyEnterTheResumeCache() {
        val directory = Files.createTempDirectory("cloud-download-corrupt").toFile()
        try {
            val objects = mutableMapOf<String, ByteArray>()
            val root = CloudChunkTransfer(CloudChunkCache(directory.resolve("sender"))).prepare(library(), null, null,
                { _, _, bytes -> "object-${objects.size}".also { objects[it] = bytes } })
            val cache = CloudChunkCache(directory.resolve("receiver"))
            val first = root.media.entries.first()
            val original = cache.installed
            assertThrows(IllegalArgumentException::class.java) {
                CloudChunkTransfer(cache, 3).receive(root, { id, _ ->
                    if (id == first.value) "Invalid data".toByteArray() else objects.getValue(id)
                })
            }
            assertNull(cache.disk.read(first.key))
            assertSame(original, cache.installed)
        } finally { directory.deleteRecursively() }
    }
}
