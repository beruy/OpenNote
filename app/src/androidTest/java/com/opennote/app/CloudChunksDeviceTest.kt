package com.opennote.app

import android.os.Bundle
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import java.nio.file.Files
import java.util.Base64
import java.util.Random
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The fake cloud is only temporary local files in the separate review package. No Google calls. */
class CloudChunksDeviceTest {
    @Test fun waitingCloudCheckpointDoesNotBlockLocalNoteSaves() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(context.packageName == "com.opennote.pdfimportreview")
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "checkpoint-queue-").toFile()
        val application = IsolatedApplication(context, directory)
        val seed = NotebookLibrary().create("Temporary", "temporary")
        LibraryStore(directory.resolve("library")).write(seed)
        val executor = NoteViewModel::class.java.getDeclaredField("cloudCheckpointExecutor").apply {
            isAccessible = true
        }.get(null) as java.util.concurrent.ExecutorService
        val blocked = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        executor.execute { blocked.countDown();release.await(30, java.util.concurrent.TimeUnit.SECONDS) }
        assertTrue(blocked.await(5, java.util.concurrent.TimeUnit.SECONDS))
        lateinit var notes: NoteViewModel
        val models = androidx.lifecycle.ViewModelStore()
        fun waitFor(condition: () -> Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 10_000
            while (!condition()) {
                assertTrue("Timed out waiting for isolated checkpoint test", SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(20)
            }
        }
        try {
            instrumentation.runOnMainSync { notes = NoteViewModel(application);models.put("notes", notes) }
            waitFor { var ready = false;instrumentation.runOnMainSync { ready = notes.ready };ready }
            val fake = object : CloudLibraryStore {
                var library = seed
                var file = CloudFile("isolated-checkpoint", 1)
                override fun findLibrary() = file
                override fun readLibrary(file: CloudFile) = library
                override fun writeLibrary(expected: CloudFile?, library: NotebookLibrary): CloudFile {
                    this.library = library;file = file.copy(version = file.version + 1);return file
                }
            }
            instrumentation.runOnMainSync {
                notes.cloudStoreFactory = { _, _ -> fake }
                notes.onCloudAuthorized("isolated");notes.onAppForeground()
            }
            waitFor { var synced = false;instrumentation.runOnMainSync { synced = notes.cloudStatus == "Synced with Google Drive" };synced }
            val started = SystemClock.elapsedRealtime()
            instrumentation.runOnMainSync {
                notes.add(Ink(objectPoints(.1f,.1f,.5f,.2f), 0, 1f, InkTool.TEXT, text = "Saved while cloud waits"))
            }
            waitFor { var saved = false;instrumentation.runOnMainSync { saved = notes.status == "Saved" };saved }
            val elapsed = SystemClock.elapsedRealtime() - started
            assertTrue("Cloud checkpoint queue must not stall local saves", elapsed < 2_000)
            assertFalse(directory.resolve("cloud-baseline.oncb").exists())
            assertEquals("Saved while cloud waits", requireNotNull(LibraryStore(directory.resolve("library")).read())
                .selected!!.notebook.page.strokes.single().text)
            release.countDown()
            waitFor { directory.resolve("cloud-baseline.oncb").isFile }
            instrumentation.sendStatus(0, Bundle().apply {
                putString("stream", "\nCheckpoint queue ${android.os.Build.MODEL}: local_save_while_cloud_blocked_ms=$elapsed\n")
            })
        } finally {
            release.countDown()
            instrumentation.runOnMainSync { notes.disconnectCloud();notes.onAppBackground();models.clear() }
            val drained = java.util.concurrent.CountDownLatch(1)
            executor.execute { drained.countDown() }
            assertTrue(drained.await(10, java.util.concurrent.TimeUnit.SECONDS))
            application.clean();directory.deleteRecursively()
        }
    }

    @Test fun largePdfResumesAndOneEditedPageDoesNotTransferItsBackgroundAgain() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(context.packageName == "com.opennote.pdfimportreview")
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "cloud-chunks-").toFile()
        val started = SystemClock.elapsedRealtime()
        try {
            val random = Random(84)
            val pages = List(18) {
                val image = Base64.getEncoder().encodeToString(ByteArray(3 * 1024 * 1024).also(random::nextBytes))
                NoteDocument(strokes = listOf(Ink(objectPoints(0f,0f,1f,1f), 0, 1f,
                    InkTool.IMAGE, image = image)), undo = emptyList())
            }
            val source = NotebookLibrary(listOf(NamedNotebook("large", "Large PDF", Notebook(pages), modified = 1)), "large")
            val remote = directory.resolve("fake-drive").apply { mkdirs() }
            val sender = CloudChunkTransfer(CloudChunkCache(directory.resolve("sender")))
            var uploads = 0
            var bytesSent = 0L
            fun upload(hash: String, media: Boolean, bytes: ByteArray): String {
                bytesSent += bytes.size
                return "object-${uploads++}".also { remote.resolve(it).writeBytes(bytes) }
            }
            val root = sender.prepare(source, null, null, ::upload)
            assertTrue(bytesSent > 72L * 1024 * 1024)
            var mediaReads = 0
            val receiverDirectory = directory.resolve("receiver")
            assertThrows(IOException::class.java) {
                CloudChunkTransfer(CloudChunkCache(receiverDirectory)).receive(root, { id, media ->
                    if (media && ++mediaReads == 6) throw IOException("Simulated Wi-Fi loss")
                    remote.resolve(id).readBytes()
                })
            }
            mediaReads = 0
            val receiverCache = CloudChunkCache(receiverDirectory)
            val receiver = CloudChunkTransfer(receiverCache)
            val received = receiver.receive(CloudChunkRoot.decode(root.encode()), { id, media ->
                if (media) mediaReads++
                remote.resolve(id).readBytes()
            })
            assertEquals("Five verified media objects must survive a reconnect", 13, mediaReads)
            assertTrue(source.sameCloudContent(received))
            val store = LibraryStore(directory.resolve("library"))
            store.write(received)
            val initialMillis = SystemClock.elapsedRealtime() - started
            val editStarted = SystemClock.elapsedRealtime()
            val edited = source.metadata("large") { it.copy(modified = 2,
                notebook = it.notebook.withPage(it.notebook.page.add(Ink(objectPoints(.1f,.1f,.5f,.2f), 0, 1f,
                    InkTool.TEXT, text = "One new line")))) }
            bytesSent = 0L
            val update = sender.prepare(edited, root, null, ::upload)
            assertTrue(bytesSent < 8192)
            receiverCache.installed = received
            var bytesReceived = 0L
            val result = receiver.receive(update, { id, media ->
                assertFalse(media)
                remote.resolve(id).readBytes().also { bytesReceived += it.size }
            })
            assertTrue(bytesReceived < 8192)
            store.write(result)
            assertEquals("Unchanged PDF pages must not be written again", 1, store.lastPagesWritten)
            val updateMillis = SystemClock.elapsedRealtime() - editStarted
            assertTrue(edited.sameCloudContent(requireNotNull(LibraryStore(directory.resolve("library")).read())))
            instrumentation.sendStatus(0, Bundle().apply {
                putString("stream", "\nIncremental cloud ${android.os.Build.MODEL}: initial_72MiB_ms=$initialMillis; " +
                    "edit_upload_bytes=$bytesSent; edit_download_bytes=$bytesReceived; " +
                    "edit_and_save_ms=$updateMillis; local_pages_written=${store.lastPagesWritten}; resumed_media=13/18\n")
            })
        } finally { directory.deleteRecursively() }
    }

    private class IsolatedApplication(private val context: android.content.Context, private val directory: java.io.File) : android.app.Application() {
        private val prefix = "checkpoint-${java.util.UUID.randomUUID()}-"
        private val names = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir() = directory
        override fun getCacheDir() = directory.resolve("cache").apply { mkdirs() }
        override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
            names += prefix + name
            return context.getSharedPreferences(prefix + name, mode)
        }
        fun clean() { names.forEach(context::deleteSharedPreferences) }
    }
}
