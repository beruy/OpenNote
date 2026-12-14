package com.opennote.app

import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class DriveUploadStreamingTest {
    private fun library(): NotebookLibrary {
        val image = Base64.getEncoder().encodeToString(ByteArray(256 * 1024) { it.toByte() })
        val page = NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f, InkTool.IMAGE, image = image)), undo = emptyList())
        return NotebookLibrary(listOf(NamedNotebook("book", "Large PDF", Notebook(List(40) { page }))), "book")
    }

    @Test fun conditionalUploadStreamsTheExistingBinaryFormatWithItsExactLength() {
        val library = library()
        val requests = mutableListOf<Connection>()
        val progress = mutableListOf<DriveProgress>()
        val books = mutableListOf<NotebookTransferProgress>()
        val client = DriveClient("test", openConnection = { url -> Connection(url).also { requests += it } })
            .apply {
                onLibraryProgress = { progress.add(it) }
                onNotebookProgress = { transfer, book ->
                    assertEquals(DriveTransfer.UPLOAD, transfer)
                    books.add(book)
                }
            }
        assertEquals(CloudFile("existing", 2), client.writeLibrary(CloudFile("existing", 1), library))
        assertEquals(DriveProgress(DriveTransfer.UPLOAD, 0), progress.first())
        assertEquals(DriveProgress(DriveTransfer.UPLOAD, 100), progress.last())
        assertTrue(progress.size in 3..21)
        assertTrue(progress.zipWithNext().all { (a, b) -> requireNotNull(a.percent) < requireNotNull(b.percent) })
        assertEquals(NotebookTransferProgress("Large PDF", 1, 1, 0), books.first())
        assertEquals(NotebookTransferProgress("Large PDF", 1, 1, 100), books.last())
        assertTrue(books.size in 3..21)
        assertTrue(books.zipWithNext().all { (a, b) -> a.percent < b.percent })
        val initiation = requests.single { it.requestMethod == "PUT" && it.url.query.startsWith("uploadType=resumable") }
        assertEquals("revision-one", initiation.getRequestProperty("If-Match"))
        val upload = requests.single { it.url.query == "upload_id=test" }
        assertEquals("revision-one", upload.getRequestProperty("If-Match"))
        assertTrue(upload.largest <= 350_000)
        assertEquals(upload.length, upload.written)
        val expected = MessageDigest.getInstance("SHA-256")
        writeCloudLibrary(library, java.security.DigestOutputStream(object : OutputStream() {
            override fun write(value: Int) {}
            override fun write(bytes: ByteArray, offset: Int, length: Int) {}
        }, expected))
        assertArrayEquals(expected.digest(), upload.digest.digest())
    }

    @Test fun firstLargeUploadStartsAResumableSessionAndStreamsItsBinaryBody() {
        val requests = mutableListOf<Connection>()
        val client = DriveClient("test", openConnection = { url -> Connection(url).also { requests += it } })
        assertEquals(CloudFile("created", 1), client.writeLibrary(null, library()))
        val initiation = requests.single { it.requestMethod == "POST" }
        assertTrue(initiation.url.query.startsWith("uploadType=resumable"))
        val upload = requests.single { it.url.query == "upload_id=test" }
        assertTrue(upload.written > 13 * 1024 * 1024)
        assertEquals(upload.length, upload.written)
        assertTrue(upload.largest <= 350_000)
        assertEquals(upload.length.toString(), initiation.getRequestProperty("X-Upload-Content-Length"))
    }

    @Test fun driveDistinguishesFullStorageFromTemporaryRateLimits() {
        fun failedRequest(reason: String): Throwable? {
            val client = DriveClient("test", openConnection = { url -> Connection(url, reason) })
            return runCatching { client.findLibrary() }.exceptionOrNull()
        }
        assertTrue(failedRequest("storageQuotaExceeded") is DriveStorageFull)
        val rateLimit = failedRequest("userRateLimitExceeded")
        assertTrue(rateLimit is java.io.IOException && rateLimit !is DriveStorageFull)
    }

    @Test fun concurrentFirstSetupTrashesOnlyTheLosingNewFileEvenWhenCleanupFails() {
        for (cleanupFails in listOf(false,true)) {
            var listing=0
            val requests=mutableListOf<Connection>()
            val client=DriveClient("test",openConnection={ url ->
                val libraryQuery=URLDecoder.decode(url.query.orEmpty(),"UTF-8").contains("OpenNote-library.onlb")
                val response=if(libraryQuery && ++listing > 1)
                    """{"files":[{"id":"canonical","version":"1","createdTime":"2026-01-01T00:00:00Z"}]}""" else null
                Connection(url,if(cleanupFails && url.path.endsWith("/created") && url.query.isNullOrEmpty()) "storageQuotaExceeded" else null,response)
                    .also { requests+=it }
            })
            assertThrows(CloudVersionChanged::class.java) { client.writeLibrary(null,library()) }
            val cleanup=requests.single { it.url.path.endsWith("/created") }
            assertTrue(cleanup.last.contains("trashed"))
            assertTrue(requests.none { it.url.path.endsWith("/canonical") })
        }
    }

    private class Connection(url: URL, private val failure: String? = null, private val responseOverride: String? = null) : HttpURLConnection(url) {
        var length = -1L
        var written = 0L
        var largest = 0
        var last = ""
        val digest = MessageDigest.getInstance("SHA-256")
        override fun setFixedLengthStreamingMode(contentLength: Long) { length = contentLength }
        override fun getOutputStream() = object : OutputStream() {
            override fun write(value: Int) { written++; digest.update(value.toByte()) }
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                written += length; largest = maxOf(largest, length); digest.update(bytes, offset, length)
                last = if (length < 256) String(bytes, offset, length) else ""
            }
        }
        override fun getResponseCode() = if (failure == null) 200 else 403
        override fun getHeaderField(name: String): String? = if (name == "Location" && url.query?.startsWith("uploadType=resumable") == true)
            "https://www.googleapis.com${url.path}?upload_id=test" else null
        override fun getErrorStream() = failure?.let { """{"error":{"errors":[{"reason":"$it"}]}}""".byteInputStream() }
        override fun getInputStream(): java.io.InputStream {
            responseOverride?.let { return it.byteInputStream() }
            val response = when {
                requestMethod == "PUT" && url.path.endsWith("/files") -> """{"id":"created","version":"1"}"""
                requestMethod == "PUT" -> """{"version":"2"}"""
                requestMethod == "POST" -> """{"id":"created","version":"1"}"""
                url.path.contains("/drive/v2/") -> """{"version":"1","etag":"revision-one","labels":{"trashed":false}}"""
                URLDecoder.decode(url.query.orEmpty(), "UTF-8").contains("application/vnd.google-apps.folder") -> """{"files":[{"id":"folder"}]}"""
                else -> """{"files":[]}"""
            }
            return response.byteInputStream()
        }
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
    }
}
