package com.opennote.app

import android.os.Bundle
import android.os.SystemClock
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.*
import org.junit.Test

/** Generated fixtures and local fake cloud only; never run against the personal package. */
class AndroidReliabilityDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    private fun checkIsolated() { check(context.packageName == "com.opennote.pdfimportreview") }
    private fun heap(): Long = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
    private fun collectedHeap(): Long {
        repeat(3) { System.gc(); System.runFinalization(); SystemClock.sleep(50) }
        return heap()
    }

    @Test fun plainBackupFromTheEditorExceedsTheOldBudgetAndRestoresEveryPage() {
        checkIsolated()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "android-plain-export-").toFile()
        val app = PdfImportProcessDeviceTest.TemporaryApplication(context, root)
        val models = ViewModelStore()
        lateinit var notes: NoteViewModel
        var stopIndexing: () -> Unit = {}
        try {
            val page = NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f,
                InkTool.IMAGE, image = "A".repeat(1024 * 1024))), undo = emptyList())
            LibraryStore(File(root, "library")).write(NotebookLibrary(listOf(
                NamedNotebook("open", "Open", Notebook()),
                NamedNotebook("large", "Large plain backup", Notebook(List(260) { page }))), "open"))
            instrumentation.runOnMainSync { notes = NoteViewModel(app); models.put("plain-export", notes) }
            await { notes.ready }
            instrumentation.runOnMainSync {
                val index = NoteViewModel::class.java.getDeclaredField("indexRun").let { it.isAccessible = true; it.get(notes) as Runnable }
                val handler = NoteViewModel::class.java.getDeclaredField("main").let { it.isAccessible = true; it.get(notes) as android.os.Handler }
                stopIndexing = { handler.removeCallbacks(index) }
                stopIndexing() // OCR/model setup is unrelated to this export regression.
            }
            val output = File(root, "plain.onlb")
            instrumentation.runOnMainSync { notes.exportFile(android.net.Uri.fromFile(output), "backup") }
            val deadline = SystemClock.elapsedRealtime() + 120_000
            while (true) {
                var busy = true
                instrumentation.runOnMainSync { busy = notes.operationBusy }
                if (!busy) break
                assertTrue("Editor export timed out", SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(25)
            }
            assertNotNull(notes.exportStatus?.uri)
            assertTrue(output.length() > 256L * 1024 * 1024)
            output.inputStream().use { input ->
                NotebookBackups.prepare(input, File(root, "videos")).use { prepared ->
                    val large = prepared.library.books.single { it.id == "large" }
                    assertEquals(260, large.pageCount)
                    assertEquals(page, large.notebook.pages.last())
                }
            }
            instrumentation.runOnMainSync { notes.restoreFile(android.net.Uri.fromFile(output)) }
            var restoreState = ""
            var nextProgress = SystemClock.elapsedRealtime() + 10_000
            try {
                await(300_000) {
                    restoreState = "busy=${notes.operationBusy}, status=${notes.status}, message=${notes.operationMessage}, books=${notes.library.books.size}, failed=${notes.failed}"
                    if (SystemClock.elapsedRealtime() >= nextProgress) {
                        instrumentation.sendStatus(0, Bundle().apply { putString("stream", "\nPLAIN_RESTORE_PROGRESS $restoreState\n") })
                        nextProgress = SystemClock.elapsedRealtime() + 10_000
                    }
                    if (!notes.operationBusy && notes.library.books.size != 4) fail("Restore did not complete: $restoreState")
                    !notes.operationBusy && !notes.status.startsWith("Saving") && notes.library.books.size == 4
                }
            } catch (error: AssertionError) { throw AssertionError("Restore state: $restoreState", error) }
            assertFalse(restoreState, notes.failed)
            val restored = notes.library.books.single { it.id != "large" && it.pageCount == 260 }
            assertEquals(260, restored.pageCount)
            assertEquals(page, restored.notebook.pages.last())
            instrumentation.sendStatus(0, Bundle().apply {
                putString("stream", "\nANDROID_PLAIN_EXPORT model=${android.os.Build.MODEL} bytes=${output.length()} pages=260 restored_books=4\n")
            })
        } finally {
            instrumentation.runOnMainSync { stopIndexing(); models.clear() }
            val disk = NoteViewModel::class.java.getDeclaredField("disk").let {
                it.isAccessible = true; it.get(null) as ExecutorService
            }
            disk.submit {}.get(300, TimeUnit.SECONDS)
            val queue = NoteViewModel::class.java.getDeclaredField("recoveryExecutor").let {
                it.isAccessible = true; it.get(null) as ExecutorService
            }
            queue.submit {}.get(120, TimeUnit.SECONDS)
            app.clean(); root.deleteRecursively(); PdfDocuments.initialize(context)
        }
    }

    @Test fun receiveAndRestore288MiBWithoutRetainingTheLibraryInMemory() {
        checkIsolated()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "android-reliability-memory-").toFile()
        val app = PdfImportProcessDeviceTest.TemporaryApplication(context, root)
        val running = AtomicBoolean(false)
        var sample: Thread? = null
        try {
            assertTrue("The generated audit needs temporary disk space", root.usableSpace > 3L * 1024 * 1024 * 1024)
            PdfDocuments.initialize(app)
            val store = LibraryStore(File(root, "source"))
            var source = NotebookLibrary().create("Open", "open")
            val random = Random(20261120)
            repeat(9) { book ->
                val pages = List(8) {
                    val image = Base64.getEncoder().encodeToString(ByteArray(3 * 1024 * 1024).also(random::nextBytes))
                    NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f,
                        InkTool.IMAGE, image = image)), undo = emptyList())
                }
                store.write(source.copy(books = source.books + NamedNotebook("book-$book", "Book $book", Notebook(pages))))
                source = requireNotNull(store.readIndex())
            }
            val remote = File(root, "remote").apply { mkdirs() }
            val ids = AtomicInteger()
            val sender = CloudChunkCache(File(root, "sender")).apply { scope("isolated-reliability") }
            val cloud = CloudChunkTransfer(sender, 4, packPages = true).prepare(source, null, null, { _, _, bytes ->
                "object-${ids.getAndIncrement()}".also { File(remote, it).writeBytes(bytes) }
            })
            val before = collectedHeap()
            val peak = AtomicLong(before)
            running.set(true)
            sample = Thread {
                while (running.get()) { peak.accumulateAndGet(heap(), ::maxOf); SystemClock.sleep(5) }
            }.apply { start() }
            val started = SystemClock.elapsedRealtime()
            val received = CloudChunkTransfer(CloudChunkCache(File(root, "receiver")), 4)
                .receive(cloud, { id, _ -> File(remote, id).readBytes() })
            assertTrue(received.books.all { !it.loaded })
            assertTrue(source.sameCloudContent(received))
            val archive = File(root, "backup.zip")
            archive.outputStream().use { NotebookBackups.write(received, File(root, "videos"), it) }
            archive.inputStream().use { input ->
                NotebookBackups.prepare(input, File(root, "restore-videos")).use { prepared ->
                    assertTrue(prepared.library.books.all { !it.loaded })
                    assertTrue(source.sameCloudContent(prepared.library))
                }
            }
            running.set(false); sample.join()
            val held = collectedHeap()
            assertTrue("Receive and restore must release decoded media", held - before < 64L * 1024 * 1024)
            assertTrue("The audit must stay below the heap limit", peak.get() < Runtime.getRuntime().maxMemory() * 9 / 10)
            instrumentation.sendStatus(0, Bundle().apply {
                putString("stream", "\nANDROID_RELIABILITY model=${android.os.Build.MODEL} encoded_media_mib=288 " +
                    "heap_before=$before heap_peak=${peak.get()} heap_held=$held heap_limit=${Runtime.getRuntime().maxMemory()} " +
                    "receive_backup_restore_ms=${SystemClock.elapsedRealtime() - started}\n")
            })
        } finally {
            running.set(false); sample?.join()
            app.clean(); root.deleteRecursively(); PdfDocuments.initialize(context)
        }
    }

    @Test fun blockedRecoveryDoesNotDelayLocalSavesAndClosedBooksAreReleased() {
        checkIsolated()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "android-reliability-save-").toFile()
        val app = PdfImportProcessDeviceTest.TemporaryApplication(context, root)
        val models = ViewModelStore()
        val queue = NoteViewModel::class.java.getDeclaredField("recoveryExecutor").let {
            it.isAccessible = true; it.get(null) as ExecutorService
        }
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        lateinit var notes: NoteViewModel
        queue.execute { entered.countDown(); release.await(90, TimeUnit.SECONDS) }
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            instrumentation.runOnMainSync { notes = NoteViewModel(app); models.put("reliability", notes) }
            await { notes.ready }
            val started = SystemClock.elapsedRealtime()
            instrumentation.runOnMainSync { notes.createNotebook("First"); notes.createNotebook("Second") }
            await { !notes.status.startsWith("Saving") && !notes.failed }
            val first = notes.library.books.first { it.name == "First" }.id
            val second = notes.library.books.first { it.name == "Second" }.id
            instrumentation.runOnMainSync { notes.openNotebook(first) }
            await { !notes.operationBusy && notes.library.selectedId == first && !notes.status.startsWith("Saving") }
            instrumentation.runOnMainSync {
                notes.add(Ink(objectPoints(.1f, .1f, .2f, .2f), 0, 1f, InkTool.TEXT, text = "Saved while recovery waits"))
                notes.openNotebook(second)
            }
            await { !notes.operationBusy && !notes.status.startsWith("Saving") && notes.library.selectedId == second &&
                notes.library.books.first { it.id == first }.notebook.onDisk != null }
            assertFalse(notes.failed)
            val saved = requireNotNull(LibraryStore(File(root, "library")).read())
            assertEquals("Saved while recovery waits", saved.books.first { it.id == first }.notebook.page.strokes.single().text)
            instrumentation.sendStatus(0, Bundle().apply {
                putString("stream", "\nANDROID_RELIABILITY_SAVE model=${android.os.Build.MODEL} " +
                    "saves_and_switches_ms=${SystemClock.elapsedRealtime() - started} recovery_still_blocked=${release.count == 1L}\n")
            })
        } finally {
            release.countDown()
            queue.submit {}.get(60, TimeUnit.SECONDS)
            instrumentation.runOnMainSync { models.clear() }
            app.clean(); root.deleteRecursively()
        }
    }

    private fun await(timeoutMillis: Long = 30_000, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMillis
        while (SystemClock.elapsedRealtime() < deadline) {
            var done = false
            instrumentation.runOnMainSync { done = condition() }
            if (done) return
            SystemClock.sleep(20)
        }
        fail("Timed out waiting for the isolated library")
    }
}
