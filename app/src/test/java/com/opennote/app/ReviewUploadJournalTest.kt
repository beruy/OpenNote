package com.opennote.app

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Upload-journal regressions. No network, devices or personal notebooks. */
class ReviewUploadJournalTest {
    @Test fun aDamagedPageEntryDoesNotEraseOtherCompletedUploads() {
        val directory = Files.createTempDirectory("opennote-review-damaged-journal").toFile()
        try {
            val first = CloudChunkCache(directory)
            first.scope("existing-root")
            first.remember("a".repeat(64), false, "pack-file@0+100")
            first.remember("b".repeat(64), true, "media-file")
            first.remember("c".repeat(64), false, "invalid reference")
            first.persistUploads()
            val restarted = CloudChunkCache(directory)
            restarted.scope("existing-root")
            assertEquals("pack-file@0+100", restarted.uploadedPages["a".repeat(64)])
            assertEquals("media-file", restarted.uploadedMedia["b".repeat(64)])
            assertTrue("c".repeat(64) !in restarted.uploadedPages)
        } finally { directory.deleteRecursively() }
    }
    @Test fun packedPageAndMediaJournalShouldSurviveRestart() {
        val directory = Files.createTempDirectory("opennote-review-packed-journal").toFile()
        try {
            val pageHash = "a".repeat(64)
            val mediaHash = "b".repeat(64)
            val reference = PagePackRef("pack-file", 0, 100).toString()
            val first = CloudChunkCache(directory)
            first.scope("existing-root")
            first.remember(pageHash, false, reference)
            first.remember(mediaHash, true, "media-file")
            first.persistUploads()
            val restarted = CloudChunkCache(directory)
            restarted.scope("existing-root")
            assertEquals("Completed packed pages must survive a restart", reference, restarted.uploadedPages[pageHash])
            assertEquals("A packed page must not invalidate completed media", "media-file", restarted.uploadedMedia[mediaHash])
        } finally { directory.deleteRecursively() }
    }

    @Test fun unpublishedFirstSyncMediaShouldSurviveRestart() {
        val directory = Files.createTempDirectory("opennote-review-first-sync").toFile()
        try {
            val mediaHash = "b".repeat(64)
            val first = CloudChunkCache(directory)
            first.scope(initialCloudUploadScope("account-folder"))
            first.remember(mediaHash, true, "media-file")
            first.persistUploads()
            val restarted = CloudChunkCache(directory)
            restarted.scope(initialCloudUploadScope("account-folder"))
            assertEquals("Completed first-sync media must survive a restart before root publication", "media-file", restarted.uploadedMedia[mediaHash])
            restarted.scope(initialCloudUploadScope("different-account-folder"))
            assertEquals("Another account must never inherit upload IDs", emptyMap<String, String>(), restarted.uploadedMedia)
        } finally { directory.deleteRecursively() }
    }
}
