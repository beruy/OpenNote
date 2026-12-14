package com.opennote.app

import android.net.Uri
import android.os.Bundle
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.ViewModelStore
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.*
import org.junit.Test

class LazyLibraryDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val directory get() = File(context.filesDir, "lazy-library-benchmark")

    @Test fun prepareRasterLibrary() {
        check(context.packageName == "com.opennote.pdfimportreview")
        val source = File(directory.apply { mkdirs() }, "source.pdf")
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
            "cat /data/local/tmp/opennote-import-fixtures/lazy-library.pdf")).use { input ->
            source.outputStream().use(input::copyTo)
        }
        try {
            val raster = List(3) { index ->
                val pages = (index * 70 until (index + 1) * 70).toList()
                NamedNotebook("pdf-$index", "Legacy PDF ${index + 1}",
                    PdfImportClient.read(context, Uri.fromFile(source), pages).notebook)
            }
            val pen = Ink(listOf(InkPoint(.1f,.2f), InkPoint(.3f,.5f)), 0xFF183155.toInt(), 4f)
            val ordinary = List(4) { index ->
                NamedNotebook("notes-$index", "Notes ${index + 1}", Notebook(List(12) { NoteDocument().add(pen) }))
            }
            LibraryStore(directory).write(NotebookLibrary(ordinary + raster, ordinary.first().id))
        } finally { source.delete() }
    }

    @Test fun measureStartup() {
        val mode = InstrumentationRegistry.getArguments().getString("mode", "parallel")
        val store = LibraryStore(directory, if (mode == "serial") Int.MAX_VALUE else 16)
        val runtime = Runtime.getRuntime()
        val running = AtomicBoolean(true)
        val javaPeak = AtomicLong()
        val nativePeak = AtomicLong()
        val sample = Thread {
            while (running.get()) {
                javaPeak.accumulateAndGet(runtime.totalMemory() - runtime.freeMemory(), ::maxOf)
                nativePeak.accumulateAndGet(Debug.getNativeHeapAllocatedSize(), ::maxOf)
                SystemClock.sleep(5)
            }
        }.apply { start() }
        val start = SystemClock.elapsedRealtime()
        val library = try { requireNotNull(if (mode == "lazy") store.readSelected() else store.read()) }
        finally { running.set(false); sample.join() }
        val elapsed = SystemClock.elapsedRealtime() - start
        assertEquals(7, library.books.size)
        val pages = library.books.sumOf { it.notebook.pages.size }
        val bytes = File(directory, "pages").listFiles().orEmpty().sumOf { it.length() }
        val decoded = library.books.filter { it.loaded }
        val media = decoded.sumOf { book -> book.notebook.pages.sumOf { page ->
            page.savedInk().flatMap(Ink::embeddedMedia).distinct().sumOf { it.length.toLong() }
        } }
        instrumentation.sendStatus(0, Bundle().apply { putString("stream",
            "LIBRARY_BENCH mode=$mode readMs=$elapsed books=${library.books.size} pages=$pages decodedPages=${decoded.sumOf { it.pageCount }} pageBytes=$bytes mediaBytes=$media javaPeak=${javaPeak.get()} nativePeak=${nativePeak.get()} javaLimit=${runtime.maxMemory()}\n") })
    }

    @Test fun reopensEditsAndKeepsUnopenedNotes() {
        val folder = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "lazy-reopen-").toFile()
        val storeDirectory = File(folder, "library")
        val pen = Ink(listOf(InkPoint(.1f,.2f), InkPoint(.3f,.5f)), 0xFF183155.toInt(), 4f)
        val initial = NotebookLibrary(List(4) { index ->
            NamedNotebook("book-$index", "Notebook $index", Notebook(List(18) { NoteDocument().add(pen) }))
        }, "book-0")
        LibraryStore(storeDirectory).write(initial)
        val app = PdfImportProcessDeviceTest.TemporaryApplication(context, folder)
        val models = ViewModelStore()
        lateinit var notes: NoteViewModel
        try {
            instrumentation.runOnMainSync { notes = NoteViewModel(app).also { models.put("notes", it) } }
            await { notes.ready }
            instrumentation.runOnMainSync {
                assertEquals(listOf(true, false, false, false), notes.library.books.map { it.loaded })
                notes.add(pen.copy(color = 1))
                notes.openNotebook("book-1")
            }
            await { !notes.operationBusy && notes.library.selectedId == "book-1" }
            instrumentation.runOnMainSync {
                notes.add(pen.copy(color = 2))
                notes.openSplit("book-2")
            }
            await { notes.splitBook?.id == "book-2" && !notes.operationBusy && !notes.status.startsWith("Saving") }
            instrumentation.runOnMainSync {
                assertFalse(notes.library.books.last().loaded)
                models.clear()
                notes = NoteViewModel(app).also { models.put("notes", it) }
            }
            await { notes.ready }
            instrumentation.runOnMainSync {
                assertEquals(listOf(false, true, false, false), notes.library.books.map { it.loaded })
                assertEquals(2, notes.document.strokes.last().color)
                notes.openNotebook("book-0")
            }
            await { !notes.operationBusy && notes.library.selectedId == "book-0" && !notes.status.startsWith("Saving") }
            instrumentation.runOnMainSync { assertEquals(1, notes.document.strokes.last().color) }
            assertEquals(initial.books.last(), LibraryStore(storeDirectory).read()!!.books.last())
        } finally {
            instrumentation.runOnMainSync { models.clear() }
            app.clean()
            folder.deleteRecursively()
        }
    }

    @Test fun measureReadyAndOpeningAnUnloadedPdf() {
        check(context.packageName == "com.opennote.pdfimportreview")
        val folder = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "lazy-ready-").toFile()
        val storeDirectory = File(folder, "library")
        check(directory.renameTo(storeDirectory))
        val app = PdfImportProcessDeviceTest.TemporaryApplication(context, folder)
        val models = ViewModelStore()
        lateinit var notes: NoteViewModel
        var started = 0L
        try {
            instrumentation.runOnMainSync {
                started = SystemClock.elapsedRealtime()
                notes = NoteViewModel(app).also { models.put("notes", it) }
            }
            await { notes.ready && notes.status.isEmpty() }
            val ready = SystemClock.elapsedRealtime()
            var opening = 0L
            instrumentation.runOnMainSync {
                assertEquals(1, notes.library.books.count { it.loaded })
                opening = SystemClock.elapsedRealtime()
                notes.openNotebook("pdf-0")
            }
            await { !notes.operationBusy && notes.library.selectedId == "pdf-0" }
            val opened = SystemClock.elapsedRealtime()
            await { !notes.status.startsWith("Saving") }
            instrumentation.runOnMainSync {
                assertEquals(70, notes.notebook.pages.size)
                assertTrue(notes.document.strokes.any { it.isBackground })
            }
            instrumentation.sendStatus(0, Bundle().apply { putString("stream",
                "LIBRARY_BENCH mode=ready readyMs=${ready-started} open70Ms=${opened-opening}\n") })
        } finally {
            instrumentation.runOnMainSync { models.clear() }
            check(storeDirectory.renameTo(directory))
            app.clean()
            folder.deleteRecursively()
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 20_000
        while (true) {
            var completed = false
            instrumentation.runOnMainSync { completed = condition() }
            if (completed) return
            assertTrue("Timed out waiting for the notebook", SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(15)
        }
    }
}
