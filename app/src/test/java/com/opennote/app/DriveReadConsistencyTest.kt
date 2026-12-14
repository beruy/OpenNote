package com.opennote.app

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import org.junit.Assert.*
import org.junit.Test

class DriveReadConsistencyTest {
    private val library = NotebookLibrary(
        listOf(NamedNotebook("book", "Concurrent download", Notebook(), modified = 1)), "book")

    private fun client(version: Long, trashed: Boolean = false, status: Int = 200, knownLength: Boolean = true): DriveClient =
        DriveClient("test", openConnection = { url ->
            val media = url.query.orEmpty().contains("alt=media")
            object : HttpURLConnection(url) {
                override fun getContentLengthLong() = if (media && knownLength) cloudLibraryBytes(library).size.toLong() else -1L
                override fun getResponseCode() = if (media) 200 else status
                override fun getInputStream() = if (media) cloudLibraryBytes(library).inputStream()
                    else """{"version":"$version","trashed":$trashed}""".byteInputStream()
                override fun getErrorStream() = "{}".byteInputStream()
                override fun connect() {}
                override fun disconnect() {}
                override fun usingProxy() = false
            }
        })

    @Test fun unchangedDownloadKeepsItsExpectedRevision() {
        val progress = mutableListOf<DriveProgress>()
        val drive = client(7).apply { onLibraryProgress = { progress.add(it) } }
        assertTrue(library.sameCloudContent(drive.readLibrary(CloudFile("remote", 7))))
        assertEquals(listOf(DriveProgress(DriveTransfer.DOWNLOAD, 0), DriveProgress(DriveTransfer.DOWNLOAD, 100)), progress)
    }

    @Test fun downloadWithoutContentLengthShowsIndeterminateProgress() {
        val progress = mutableListOf<DriveProgress>()
        val books = mutableListOf<NotebookTransferProgress>()
        val drive = client(7, knownLength = false).apply {
            onLibraryProgress = { progress.add(it) }
            onNotebookProgress = { transfer, book ->
                assertEquals(DriveTransfer.DOWNLOAD, transfer)
                books.add(book)
            }
        }
        assertTrue(library.sameCloudContent(drive.readLibrary(CloudFile("remote", 7))))
        assertEquals(listOf(DriveProgress(DriveTransfer.DOWNLOAD, null)), progress)
        assertEquals(NotebookTransferProgress("Concurrent download", 1, 1, 0), books.first())
        assertEquals(NotebookTransferProgress("Concurrent download", 1, 1, 100), books.last())
    }

    @Test fun notebookProgressResetsAtEachPayloadWithoutChangingTheLibraryFormat() {
        val second = NamedNotebook("second", "Second notebook", Notebook(), modified = 2)
        val twoBooks = library.copy(books = library.books + second)
        val bytes = java.io.ByteArrayOutputStream()
        val writes = mutableListOf<NotebookTransferProgress>()
        writeCloudLibrary(twoBooks, bytes) { writes.add(it) }
        assertArrayEquals(cloudLibraryBytes(twoBooks), bytes.toByteArray())

        val reads = mutableListOf<NotebookTransferProgress>()
        assertTrue(twoBooks.sameCloudContent(NotebookLibraryCodec.read(bytes.toByteArray().inputStream()) { reads.add(it) }))
        for (events in listOf(writes, reads)) {
            assertEquals(listOf(1, 2), events.map { it.index }.distinct())
            twoBooks.books.forEachIndexed { index, book ->
                val percentages = events.filter { it.index == index + 1 }
                assertTrue(percentages.all { it.count == 2 && it.name == book.name })
                assertEquals(0, percentages.first().percent)
                assertEquals(100, percentages.last().percent)
                assertTrue(percentages.zipWithNext().all { (a, b) -> a.percent < b.percent })
            }
        }
    }

    @Test fun downloadChangedByAnotherDeviceMustBeRetried() {
        assertThrows(CloudVersionChanged::class.java) {
            client(8).readLibrary(CloudFile("remote", 7))
        }
    }

    @Test fun trashedOrRemovedDownloadsCannotBecomeTheSyncBaseline() {
        assertThrows(CloudVersionChanged::class.java) {
            client(7, trashed = true).readLibrary(CloudFile("remote", 7))
        }
        assertThrows(CloudVersionChanged::class.java) {
            client(7, status = 404).readLibrary(CloudFile("remote", 7))
        }
    }

    private class DownloadScenario(
        private val downloads: List<ByteArray>,
        private val versions: List<Long> = listOf(7, 7),
        private val networkFailureAt: Int? = null
    ) {
        var mediaRequests = 0
        var metadataRequests = 0
        val drive = DriveClient("test", openConnection = { url ->
            val media = url.query.orEmpty().contains("alt=media")
            object : HttpURLConnection(url) {
                override fun getResponseCode() = 200
                override fun getInputStream(): java.io.InputStream {
                    if (!media) return """{"version":"${versions[metadataRequests++]}","trashed":false}""".byteInputStream()
                    val index = mediaRequests++
                    if (index == networkFailureAt) return object : java.io.InputStream() {
                        override fun read(): Int = throw java.io.IOException("Connection reset")
                    }
                    return downloads[index].inputStream()
                }
                override fun connect() {}
                override fun disconnect() {}
                override fun usingProxy() = false
            }
        })
    }

    @Test fun malformedRevisionIsPermanentOnlyAfterTwoDownloadsAndTwoVersionChecks() {
        val scenario = DownloadScenario(listOf(ByteArray(4), ByteArray(4)))
        val error = assertThrows(CloudLibraryFormatException::class.java) {
            scenario.drive.readLibrary(CloudFile("remote", 7))
        }
        assertTrue(error.cause is IllegalArgumentException)
        assertNotNull(permanentCloudFailure(error))
        assertEquals(2, scenario.mediaRequests)
        assertEquals(2, scenario.metadataRequests)
    }

    @Test fun damagedDownloadRecoversWhenTheSecondDownloadDecodes() {
        val scenario = DownloadScenario(listOf(byteArrayOf(1), cloudLibraryBytes(library)))
        assertTrue(library.sameCloudContent(scenario.drive.readLibrary(CloudFile("remote", 7))))
        assertEquals(2, scenario.mediaRequests)
        assertEquals(2, scenario.metadataRequests)
    }

    @Test fun changedRevisionAfterEitherDecodeFailureRemainsRetryable() {
        for (versions in listOf(listOf(8L), listOf(7L, 8L))) {
            val scenario = DownloadScenario(listOf(ByteArray(4), ByteArray(4)), versions)
            assertThrows(CloudVersionChanged::class.java) { scenario.drive.readLibrary(CloudFile("remote", 7)) }
            assertEquals(versions.size, scenario.mediaRequests)
        }
    }

    @Test fun networkFailureDuringEitherDownloadRemainsRetryable() {
        for (failureAt in 0..1) {
            val scenario = DownloadScenario(listOf(ByteArray(4), ByteArray(4)), networkFailureAt = failureAt)
            val error = assertThrows(java.io.IOException::class.java) { scenario.drive.readLibrary(CloudFile("remote", 7)) }
            assertFalse(error is CloudLibraryFormatException)
            assertNull(permanentCloudFailure(error))
            assertEquals(failureAt + 1, scenario.mediaRequests)
        }
    }

    @Test fun repeatedlyTruncatedDownloadIsConfirmedBeforeBlocking() {
        val scenario = DownloadScenario(listOf(byteArrayOf(1), byteArrayOf(1)))
        val error = assertThrows(CloudLibraryFormatException::class.java) { scenario.drive.readLibrary(CloudFile("remote", 7)) }
        assertTrue(error.cause is java.io.EOFException)
        assertEquals(2, scenario.mediaRequests)
    }

    @Test fun simultaneousFirstSetupRetriesAgainstTheCanonicalFile() {
        var created = false
        val client = DriveClient("test", openConnection = { url ->
            object : HttpURLConnection(url) {
                override fun setFixedLengthStreamingMode(contentLength: Long) {}
                override fun getOutputStream() = java.io.ByteArrayOutputStream()
                override fun getResponseCode() = 200
                override fun getInputStream(): java.io.InputStream {
                    val response = when {
                        requestMethod == "POST" -> {
                            created = true
                            """{"id":"our-new-file","version":"1"}"""
                        }
                        URLDecoder.decode(url.query.orEmpty(), "UTF-8").contains("application/vnd.google-apps.folder") ->
                            """{"files":[{"id":"folder"}]}"""
                        created ->
                            """{"files":[{"id":"other-device-file","version":"1","createdTime":"2026-11-10T00:00:00Z"}]}"""
                        else -> """{"files":[]}"""
                    }
                    return response.byteInputStream()
                }
                override fun connect() {}
                override fun disconnect() {}
                override fun usingProxy() = false
            }
        })
        assertThrows(CloudVersionChanged::class.java) { client.writeLibrary(null, library) }
        assertEquals(CloudFile("other-device-file", 1), client.findLibrary())
    }
}
