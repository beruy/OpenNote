package com.opennote.app

import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Base64
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.*
import org.junit.Test

/** Local fake storage only. The personal package is never a test target and no Google request is made. */
class LargeLibraryMemoryDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    private fun collectedHeap(): Long {
        repeat(3) { System.gc(); System.runFinalization(); SystemClock.sleep(60) }
        return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
    }

    private fun prepareFixture(directory: File): NotebookLibrary {
        val store = LibraryStore(directory)
        var library = NotebookLibrary().create("Open notebook", "open")
        val random = Random(1801)
        repeat(6) { book ->
            val pages = List(8) {
                val image = Base64.getEncoder().encodeToString(ByteArray(3 * 1024 * 1024).also(random::nextBytes))
                NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f,
                    InkTool.IMAGE, image = image)), undo = emptyList())
            }
            store.write(library.copy(books = library.books + NamedNotebook("raster-$book", "Raster $book", Notebook(pages))))
            library = requireNotNull(store.readIndex())
        }
        return library
    }

    @Test fun auditPrepareAndDumpTheHeldIndex() {
        check(context.packageName == "com.opennote.pdfimportreview")
        val arguments = InstrumentationRegistry.getArguments()
        val phase = arguments.getString("memory_phase", "before").also { require(it in listOf("before", "after")) }
        val fixture = arguments.getString("memory_fixture", "generated").also { require(it in listOf("generated", "personal-copy")) }
        val root = File(context.filesDir, "memory-sync-$fixture").apply { mkdirs() }
        val application = PdfImportProcessDeviceTest.TemporaryApplication(context, root)
        PdfDocuments.initialize(application)
        val libraryDirectory = File(root, "library")
        val source = if (fixture == "generated") prepareFixture(libraryDirectory)
            else requireNotNull(LibraryStore(libraryDirectory).readIndex())
        assertTrue(source.books.all { !it.loaded })
        val cacheDirectory = java.nio.file.Files.createTempDirectory(root.toPath(), "cloud-cache-$phase-").toFile()
        val cache = CloudChunkCache(cacheDirectory).apply { scope("isolated-memory-fixture") }
        var prepareMetrics: CloudPrepareMetrics? = null
        cache.onPrepareMetrics = { prepareMetrics = it }
        val before = collectedHeap()
        val runtime = Runtime.getRuntime()
        val peak = AtomicLong(before)
        val running = AtomicBoolean(true)
        val sample = Thread {
            while (running.get()) {
                peak.accumulateAndGet(runtime.totalMemory() - runtime.freeMemory(), ::maxOf)
                SystemClock.sleep(5)
            }
        }.apply { start() }
        var objectCount = 0
        var uploaded = 0L
        val started = SystemClock.elapsedRealtime()
        try {
            val prepared = CloudChunkTransfer(cache).prepare(source, null, null, { _, _, bytes ->
                uploaded += bytes.size
                "fake-${objectCount++}"
            })
            running.set(false); sample.join()
            val elapsed = SystemClock.elapsedRealtime() - started
            val held = collectedHeap()
            val dump = File(context.cacheDir, "memory-$fixture-$phase.hprof")
            Debug.dumpHprofData(dump.absolutePath)
            assertEquals(prepared.pages.size, cache.uploadedPages.size)
            assertEquals(prepared.media.size, cache.uploadedMedia.size)
            if (fixture == "generated") {
                assertEquals(49, prepared.pages.size)
                assertEquals(48, prepared.media.size)
                assertTrue(uploaded > 192L * 1024 * 1024)
                if (phase == "after") {
                    assertTrue("Completed scan must release the 192 MiB fixture", held - before < 32L * 1024 * 1024)
                    assertTrue("Preparation must not decode the whole fixture at once", peak.get() - before < 160L * 1024 * 1024)
                }
            }
            instrumentation.sendStatus(0, Bundle().apply {
                putString("stream", "\nMEMORY_AUDIT model=${android.os.Build.MODEL} phase=$phase fixture=$fixture " +
                    "books=${source.books.size} pages=${source.books.sumOf { it.pageCount }} " +
                    "heap_before=$before heap_peak=${peak.get()} heap_held=$held heap_limit=${runtime.maxMemory()} " +
                    "page_objects=${prepared.pages.size} media_objects=${prepared.media.size} " +
                    "payload_bytes=$uploaded prepare_ms=$elapsed dump=${dump.name}\n")
            })
            instrumentation.sendStatus(0, Bundle().apply { putString("stream", "PREPARE_METRICS $prepareMetrics\n") })
        } finally {
            running.set(false); sample.join()
            application.clean(); PdfDocuments.initialize(context)
        }
    }
}
