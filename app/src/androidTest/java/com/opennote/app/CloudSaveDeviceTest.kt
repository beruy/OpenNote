package com.opennote.app

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

class CloudSaveDeviceTest {
    @Test fun fullDriveStopsAutomaticRetriesAndPreservesPendingNotes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "cloud-quota-").toFile()
        val preferenceName = "cloud-quota-${UUID.randomUUID()}"
        val application = object : Application() {
            init { attachBaseContext(context) }
            override fun getFilesDir() = directory
            override fun getSharedPreferences(name: String, mode: Int) = context.getSharedPreferences(preferenceName, mode)
        }
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        val storageFull = java.util.concurrent.atomic.AtomicBoolean(true)
        val uploaded = java.util.concurrent.atomic.AtomicReference<NotebookLibrary?>()
        val file = CloudFile("quota-test", 1)
        val cloud = object : CloudLibraryStore {
            override fun findLibrary() = file.takeIf { uploaded.get() != null }
            override fun readLibrary(file: CloudFile) = requireNotNull(uploaded.get())
            override fun writeLibrary(expected: CloudFile?, library: NotebookLibrary): CloudFile {
                attempts.incrementAndGet()
                if (storageFull.get()) throw DriveStorageFull()
                uploaded.set(library)
                return file
            }
        }
        val models = ViewModelStore()
        lateinit var notes: NoteViewModel
        try {
            instrumentation.runOnMainSync {
                notes = NoteViewModel(application)
                models.put("cloud-quota", notes)
                notes.cloudStoreFactory = { _, _ -> cloud }
                notes.onAppForeground()
            }
            waitFor { notes.ready }
            instrumentation.runOnMainSync {
                notes.createNotebook("First local note")
                notes.onCloudAuthorized("test")
            }
            waitFor { notes.cloudStatus.startsWith("Google Drive storage is full") }
            instrumentation.runOnMainSync { notes.createNotebook("Second local note") }
            waitFor { !notes.status.startsWith("Saving") }
            SystemClock.sleep(2300) // Give both the usual automatic retry and a foreground poll time to run.
            assertEquals(1, attempts.get())
            assertNull(uploaded.get())
            storageFull.set(false)
            instrumentation.runOnMainSync { notes.syncNow() }
            waitFor { notes.lastCloudSync > 0 && !notes.cloudBusy }
            assertEquals(setOf("First local note", "Second local note"), uploaded.get()?.books?.map { it.name }?.toSet())
        } finally {
            instrumentation.runOnMainSync { models.clear() }
            context.deleteSharedPreferences(preferenceName)
            directory.deleteRecursively()
        }
    }

    private fun waitFor(condition: () -> Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val deadline = SystemClock.elapsedRealtime() + 10_000
        do {
            var done = false
            instrumentation.runOnMainSync { done = condition() }
            if (done) return
            SystemClock.sleep(20)
        } while (SystemClock.elapsedRealtime() < deadline)
        fail("Timed out waiting for cloud or disk state")
    }

    @Test fun downloadedChangesMustBeSavedBeforeSyncCompletes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "cloud-save-").toFile()
        val preferenceName = "cloud-save-${UUID.randomUUID()}"
        val application = object : Application() {
            init { attachBaseContext(context) }
            override fun getFilesDir() = directory
            override fun getSharedPreferences(name: String, mode: Int) = context.getSharedPreferences(preferenceName, mode)
        }
        val original = NamedNotebook("test", "Sync test", Notebook(), modified = 1)
        val updated = original.copy(modified = 2, notebook = Notebook(listOf(original.notebook.page.add(
            Ink(objectPoints(.1f, .1f, .3f, .2f), 0, 24f, InkTool.TEXT, text = "Downloaded change")))))
        val local = NotebookLibrary(listOf(original), original.id)
        val remote = NotebookLibrary(listOf(updated), updated.id)
        val oldFile = CloudFile("test-drive", 1)
        val newFile = oldFile.copy(version = 2)
        val baseline = File(directory, "cloud-baseline.oncb")
        val store = LibraryStore(File(directory, "library"))
        val pages = File(directory, "library/pages")
        val savedPages = File(directory, "saved-pages")
        val cloud = object : CloudLibraryStore {
            override fun findLibrary() = newFile
            override fun readLibrary(file: CloudFile) = remote
            override fun writeLibrary(expected: CloudFile?, library: NotebookLibrary): CloudFile =
                throw AssertionError("A pull must not write back to Drive")
        }
        val models = ViewModelStore()
        lateinit var notes: NoteViewModel
        try {
            store.write(local)
            baseline.outputStream().use { CloudBaselineCodec.write(CloudSyncResult(oldFile, local), it) }
            instrumentation.runOnMainSync {
                notes = NoteViewModel(application)
                models.put("cloud-save", notes)
                notes.cloudStoreFactory = { _, _ -> cloud }
            }
            waitFor { notes.ready }
            assertTrue(pages.renameTo(savedPages))
            assertTrue(pages.createNewFile()) // Forces the incoming page write to fail.
            instrumentation.runOnMainSync { notes.onCloudAuthorized("test") }
            waitFor { notes.failed && !notes.cloudBusy }
            instrumentation.runOnMainSync {
                assertEquals(0L, notes.lastCloudSync)
                assertEquals("Sync paused: local notes could not be saved.", notes.cloudStatus)
            }
            assertEquals(oldFile, baseline.inputStream().use(CloudBaselineCodec::read).file)

            assertTrue(pages.delete())
            assertTrue(savedPages.renameTo(pages))
            instrumentation.runOnMainSync { notes.syncNow() }
            waitFor { notes.lastCloudSync > 0 && !notes.cloudBusy }
            assertTrue(requireNotNull(store.read()).sameCloudContent(remote))
            waitFor { runCatching { baseline.inputStream().use(CloudBaselineCodec::read).file == newFile }.getOrDefault(false) }
        } finally {
            instrumentation.runOnMainSync { models.clear() }
            context.deleteSharedPreferences(preferenceName)
            directory.deleteRecursively()
        }
    }
}
