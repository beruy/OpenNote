package com.opennote.app

import android.os.Bundle
import android.os.SystemClock
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

/** Generated data in the disposable package only; never reads personal notebooks or contacts Drive. */
class IncrementalRecoveryDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private fun isolated() = check(context.packageName == "com.opennote.pdfimportreview")
    private fun bytes(root: File) = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    @Test fun oneEditWritesOnePageAfterRestartAndOldPointsCanExpireIndependently() {
        isolated()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "incremental-recovery-").toFile()
        try {
            val image = "A".repeat(1024 * 1024)
            val source = NotebookLibrary(listOf(NamedNotebook("book", "Recovery fixture", Notebook(List(18) { index ->
                NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f, InkTool.IMAGE, image = image)),
                    undo = emptyList(), heading = PageHeading("Page $index", 1))
            }))), "book")
            val library = LibraryStore(File(root, "library"))
            val saved = library.write(source, pinSnapshot = true)
            val recovery = File(root, "recovery")
            val firstStore = NotebookVersions(recovery, 32L * 1024 * 1024)
            val initialStarted = SystemClock.elapsedRealtime()
            val first = firstStore.create("book", saved.selected!!.notebook, 1)
            val initialMillis = SystemClock.elapsedRealtime() - initialStarted
            assertEquals(18, firstStore.lastPagesWritten)
            val before = bytes(recovery)
            val changed = source.update(source.selected!!.notebook.copy(pages = source.selected!!.notebook.pages.toMutableList().also {
                it[7] = it[7].copy(bookmarked = true)
            }))
            val second = library.write(changed, pinSnapshot = true)
            assertEquals(1, library.lastPagesWritten)
            val restarted = NotebookVersions(recovery, 32L * 1024 * 1024)
            val editStarted = SystemClock.elapsedRealtime()
            val point = restarted.create("book", second.selected!!.notebook, 2)
            val editMillis = SystemClock.elapsedRealtime() - editStarted
            val growth = bytes(recovery) - before
            assertEquals(1, restarted.lastPagesHashed)
            assertEquals(1, restarted.lastPagesWritten)
            assertTrue(growth in 1024L * 1024..2L * 1024 * 1024)
            assertEquals(source.selected!!.notebook, restarted.read("book", first.fileName))
            assertEquals(changed.selected!!.notebook, restarted.read("book", point.fileName))
            for (time in 3L..24L) {
                restarted.create("book", second.selected!!.notebook, time)
                assertEquals(0, restarted.lastPagesHashed)
                assertEquals(0, restarted.lastPagesWritten)
            }
            assertEquals(20, restarted.list("book").size)
            assertEquals(18, File(recovery, "pages").listFiles()!!.count { it.extension == "onote" })
            assertEquals(changed.selected!!.notebook, restarted.read("book", restarted.list("book").first().fileName))
            instrumentation.sendStatus(0, Bundle().apply {
                putString("stream", "\nRECOVERY_INCREMENTAL model=${android.os.Build.MODEL} pages=18 initial_ms=$initialMillis " +
                    "edit_ms=$editMillis edit_added_bytes=$growth edited_pages_written=1 edited_pages_hashed=1 retained_points=20\n")
            })
        } finally { root.deleteRecursively() }
    }

    @Test fun savePointAndRestoreAsNewNotebookKeepPagesAndUndoRedoHistory() {
        isolated()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "recovery-editor-").toFile()
        val app = PdfImportProcessDeviceTest.TemporaryApplication(context, root)
        val models = ViewModelStore()
        lateinit var notes: NoteViewModel
        try {
            instrumentation.runOnMainSync { notes = NoteViewModel(app); models.put("recovery", notes) }
            await { notes.ready }
            instrumentation.runOnMainSync { stopIndexing(notes) }
            lateinit var expected: Notebook
            instrumentation.runOnMainSync {
                notes.createNotebook("Recovery history")
                notes.add(Ink(listOf(InkPoint(.2f, .3f)), 0, 2f))
                notes.addPage()
                notes.add(Ink(listOf(InkPoint(.4f, .5f)), 0, 2f))
                notes.add(Ink(listOf(InkPoint(.5f, .6f)), 0, 2f))
                notes.undo()
                expected = notes.library.selected!!.notebook
                notes.createVersion()
            }
            await { !notes.operationBusy && notes.versions.isNotEmpty() }
            val original = notes.library.selectedId
            val point = notes.versions.first()
            instrumentation.runOnMainSync {
                notes.add(Ink(listOf(InkPoint(.7f, .8f)), 0, 2f))
                notes.restoreVersion(point)
            }
            await { !notes.operationBusy && notes.library.selectedId != original && !notes.status.startsWith("Saving") }
            assertFalse(notes.failed)
            assertEquals(2, notes.library.books.size)
            assertEquals(expected, notes.library.selected!!.notebook)
            assertFalse(notes.library.selected!!.notebook.page.undo.isEmpty())
            assertFalse(notes.library.selected!!.notebook.page.redo.isEmpty())
            val onDisk = requireNotNull(LibraryStore(File(root, "library")).read())
            assertEquals(expected, onDisk.selected!!.notebook)
        } finally {
            instrumentation.runOnMainSync { stopIndexing(notes); models.clear() }
            val disk = NoteViewModel::class.java.getDeclaredField("disk").let { it.isAccessible = true; it.get(null) as ExecutorService }
            disk.submit {}.get(60, TimeUnit.SECONDS)
            val recovery = NoteViewModel::class.java.getDeclaredField("recoveryExecutor").let { it.isAccessible = true; it.get(null) as ExecutorService }
            recovery.submit {}.get(60, TimeUnit.SECONDS)
            app.clean(); root.deleteRecursively(); PdfDocuments.initialize(context)
        }
    }

    private fun stopIndexing(notes: NoteViewModel) {
        val handler = NoteViewModel::class.java.getDeclaredField("main").let { it.isAccessible = true; it.get(notes) as android.os.Handler }
        val index = NoteViewModel::class.java.getDeclaredField("indexRun").let { it.isAccessible = true; it.get(notes) as Runnable }
        handler.removeCallbacks(index)
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 60_000
        while (SystemClock.elapsedRealtime() < deadline) {
            var done = false
            instrumentation.runOnMainSync { done = condition() }
            if (done) return
            SystemClock.sleep(20)
        }
        fail("Timed out waiting for the isolated recovery operation")
    }
}
