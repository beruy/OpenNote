package com.opennote.app

import java.io.*
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class SyncStreamingTest {
    @Test fun baselineWritesLargeLibrariesInMediaSizedChunksAndKeepsTheExistingFormat() {
        val image = Base64.getEncoder().encodeToString(ByteArray(256 * 1024) { it.toByte() })
        val ink = Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f, InkTool.IMAGE, image = image)
        val library = NotebookLibrary(listOf(NamedNotebook("book", "PDF", Notebook(
            List(40) { NoteDocument(strokes = listOf(ink), undo = emptyList()) }))), "book")
        val value = CloudSyncResult(CloudFile("drive", 3), library)
        var total = 0L
        var largest = 0
        CloudBaselineCodec.write(value, object : OutputStream() {
            override fun write(value: Int) { total++ }
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                total += length; largest = maxOf(largest, length)
            }
        })
        assertTrue(total > 13 * 1024 * 1024)
        assertTrue("Must not allocate and write a whole notebook/library", largest <= image.length)
        val small = value.copy(library = library.copy(books = library.books.map {
            it.copy(notebook = Notebook(listOf(it.notebook.page)))
        }))
        val encoded = ByteArrayOutputStream().also { CloudBaselineCodec.write(small, it) }.toByteArray()
        val legacy = ByteArrayOutputStream().also { output -> DataOutputStream(output).apply {
            writeInt(0x4F4E4342); writeInt(1); writeUTF("drive"); writeLong(3)
            write(cloudLibraryBytes(small.library))
        } }.toByteArray()
        assertArrayEquals(legacy, encoded)
        assertEquals(small, CloudBaselineCodec.read(encoded.inputStream()))
    }

    @Test fun framedStreamsPreserveFollowingDataAndRejectTruncation() {
        val input = byteArrayOf(1, 2, 3).inputStream()
        val frame = SizedInputStream(input, 2)
        assertArrayEquals(byteArrayOf(1, 2), frame.readBytes())
        assertEquals(3, input.read())
        assertThrows(EOFException::class.java) { SizedInputStream(byteArrayOf(1).inputStream(), 2).readBytes() }
        assertThrows(IllegalArgumentException::class.java) {
            SizeLimitedInputStream(ByteArray(33).inputStream(), 32).readBytes()
        }
        assertEquals(32, SizeLimitedInputStream(ByteArray(32).inputStream(), 32).readBytes().size)
        assertThrows(IllegalArgumentException::class.java) {
            writeSized(DataOutputStream(ByteArrayOutputStream()), 32) { it.write(ByteArray(33)) }
        }
    }
}
