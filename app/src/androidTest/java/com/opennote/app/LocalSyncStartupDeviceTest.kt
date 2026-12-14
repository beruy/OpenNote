package com.opennote.app

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

/** Delays cached setup across token refresh. No real Drive or personal files/preferences are used. */
class LocalSyncStartupDeviceTest {
    @Test fun tokenRefreshDuringCachedSetupRestartsWifiWithoutWaitingForDrive() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "local-startup-").toFile()
        val prefix = "local-startup-${UUID.randomUUID()}-"
        val preferenceNames = mutableSetOf<String>()
        val application = object : Application() {
            init { attachBaseContext(context) }
            override fun getFilesDir() = directory
            override fun getNoBackupFilesDir() = File(directory, "no-backup").apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int) =
                context.getSharedPreferences(prefix + name, mode).also { preferenceNames += prefix + name }
        }
        application.getSharedPreferences("editor_preferences", Context.MODE_PRIVATE).edit()
            .putBoolean("cloud_sync", true).putBoolean("local_sync", true).commit()
        val seed = NotebookLibrary(listOf(NamedNotebook("test", "Startup test", Notebook())), "test")
        LibraryStore(File(directory, "library")).write(seed)
        val credentials = LocalSyncCredentials("test-${UUID.randomUUID()}", ByteArray(32) { 17 })
        File(directory, "cloud-baseline.oncb").outputStream().use {
            CloudBaselineCodec.write(CloudSyncResult(CloudFile(credentials.libraryId, 1), seed), it)
        }
        val setup = NoteViewModel::class.java.getDeclaredField("localSetup").apply { isAccessible = true }
            .get(null) as ExecutorService
        val running = NoteViewModel::class.java.getDeclaredField("localSetupRunning").apply { isAccessible = true }
        val models = ViewModelStore()
        val release = CountDownLatch(1)
        lateinit var notes: NoteViewModel
        instrumentation.runOnMainSync { notes = NoteViewModel(application); models.put("startup", notes) }
        fun waitFor(condition: () -> Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 10_000
            while (true) {
                var done = false
                instrumentation.runOnMainSync { done = condition() }
                if (done) return
                assertTrue("Cached Wi-Fi setup was abandoned after token refresh: ${notes.localSyncStatus}",
                    SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(20)
            }
        }
        try {
            waitFor { notes.ready }
            val blocked = CountDownLatch(1)
            setup.execute { blocked.countDown(); release.await(15, TimeUnit.SECONDS) }
            assertTrue(blocked.await(5, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                notes.onAppForeground()
                assertTrue("Old-session cached setup must already be queued", running.getBoolean(notes))
                notes.cloudStoreFactory = { _, _ -> object : CloudLibraryStore {
                    override fun findLibrary(): CloudFile? = throw IOException("Isolated Drive outage")
                    override fun readLibrary(file: CloudFile): NotebookLibrary = error("No network")
                    override fun writeLibrary(expected: CloudFile?, library: NotebookLibrary): CloudFile = error("No network")
                } }
                notes.onCloudAuthorized("test")
                // Supply credentials only after the new session's immediate prepare has returned.
                // The old setup callback must schedule that new session's next preparation.
                notes.localSyncTestCredentials = credentials
                notes.localSyncTestBase = seed
                notes.localSyncTestWifi = { true }
                assertEquals("Wi-Fi live sync disconnected", notes.localSyncStatus)
            }
            release.countDown()
            waitFor { notes.localSyncStatus.startsWith("Looking for your other tablet") }
            assertEquals(0L, notes.lastCloudSync)
        } finally {
            release.countDown()
            instrumentation.runOnMainSync { notes.disconnectCloud(); notes.onAppBackground(); models.clear() }
            setup.submit {}.get(10, TimeUnit.SECONDS)
            instrumentation.runOnMainSync {}
            preferenceNames.forEach(context::deleteSharedPreferences)
            directory.deleteRecursively()
        }
    }
}
