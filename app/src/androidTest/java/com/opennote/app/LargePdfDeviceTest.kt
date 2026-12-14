package com.opennote.app

import android.app.Application
import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

/** The user's source is read only; all imported notes and preferences are isolated in cache. */
class LargePdfDeviceTest {
    @Test fun actual417PagePdfSurvivesImportSaveAndReopen() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val directory = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "pdf417-").toFile()
        val source = File(File(context.cacheDir, "shared").also { it.mkdirs() }, "pdf417-test.pdf")
        val prefix = "pdf417-${UUID.randomUUID()}-"
        val preferences = mutableSetOf<String>()
        val application = object : Application() {
            init { attachBaseContext(context) }
            override fun getFilesDir() = directory
            override fun getSharedPreferences(name: String, mode: Int) = context.getSharedPreferences(prefix + name, mode).also {
                preferences += prefix + name
            }
        }
        val models = ViewModelStore()
        lateinit var notes: NoteViewModel
        fun await(message: String, timeout: Long = 600_000, condition: () -> Boolean) {
            val until = SystemClock.elapsedRealtime() + timeout
            var nextReport = 0L
            while (SystemClock.elapsedRealtime() < until) {
                var done = false
                instrumentation.runOnMainSync { done = condition() }
                if (done) return
                if (SystemClock.elapsedRealtime() >= nextReport) {
                    nextReport = SystemClock.elapsedRealtime() + 15_000
                    instrumentation.runOnMainSync {
                        instrumentation.sendStatus(0, android.os.Bundle().apply {
                            putString("stream", "\nPDF test: ${notes.operationMessage}; ${notes.status}\n")
                        })
                    }
                }
                SystemClock.sleep(100)
            }
            fail(message)
        }
        try {
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("cat /sdcard/Download/pdf.pdf")).use { input ->
                source.outputStream().use(input::copyTo)
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", source)
            assertEquals(417, NoteFiles.pdfPageCount(context, uri))
            instrumentation.runOnMainSync { notes = NoteViewModel(application); models.put("notes", notes) }
            await("Initial load failed", 15_000) { notes.ready }
            val published = java.util.concurrent.atomic.AtomicBoolean(false)
            val remote = java.util.concurrent.atomic.AtomicReference<NotebookLibrary?>(null)
            val revision = java.util.concurrent.atomic.AtomicLong(0)
            instrumentation.runOnMainSync {
                notes.cloudStoreFactory = { _, _ -> object : CloudLibraryStore {
                    override fun findLibrary() = remote.get()?.let { CloudFile("isolated-pdf-test", revision.get()) }
                    override fun readLibrary(file: CloudFile) = requireNotNull(remote.get())
                    override fun writeLibrary(expected: CloudFile?, library: NotebookLibrary): CloudFile {
                        if (library.books.any { it.notebook.pages.size == 417 }) {
                            assertTrue("PDF must be durable before publication", File(directory, "library/library.index").isFile)
                            assertEquals(417, File(directory, "library/pages").listFiles()!!.count { it.extension == "onote" })
                            published.set(true)
                        }
                        remote.set(library)
                        return CloudFile("isolated-pdf-test", revision.incrementAndGet())
                    }
                } }
                notes.onCloudAuthorized("isolated-test-token")
            }
            instrumentation.runOnMainSync { notes.importPdf(uri) }
            await("Import did not finish") { !notes.operationBusy }
            instrumentation.runOnMainSync {
                assertEquals("Import failed: ${notes.operationMessage}", 417, notes.notebook.pages.size)
            }
            await("Save did not finish") { !notes.status.startsWith("Saving") }
            instrumentation.runOnMainSync { assertFalse(notes.status, notes.failed) }
            await("Saved PDF was not published", 30_000) { published.get() && !notes.cloudBusy }
            instrumentation.runOnMainSync { models.clear(); notes = NoteViewModel(application); models.put("reopened", notes) }
            await("Reload failed", 30_000) { notes.ready || notes.failed }
            instrumentation.runOnMainSync {
                assertFalse(notes.status, notes.failed)
                assertEquals(417, notes.notebook.pages.size)
                assertTrue(notes.notebook.pages.all { it.strokes.single().image.isNotEmpty() })
            }
            val library = notes.library
            val patch = LocalSyncPatch.between(NotebookLibrary(), library)
            val encoded = LocalSyncMedia().encode(patch)
            val decoded = LocalSyncMedia().decode(encoded)
            assertEquals(417, decoded.next.selected!!.notebook.pages.size)
            assertTrue(decoded.next.sameCloudContent(library))
            instrumentation.sendStatus(0, android.os.Bundle().apply {
                putString("stream", "\n417 pages saved, published after commit, reopened and transferred; Wi-Fi bytes=${encoded.size}\n")
            })
        } finally {
            instrumentation.runOnMainSync { models.clear() }
            preferences.forEach(context::deleteSharedPreferences)
            source.delete(); directory.deleteRecursively()
        }
    }
}
