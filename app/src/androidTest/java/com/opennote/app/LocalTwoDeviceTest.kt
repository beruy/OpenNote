package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.SystemClock
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Before
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

/** No internet/cloud requests. Two actual tablets exchange only an isolated dummy notebook over Wi-Fi. */
class LocalTwoDeviceTest {
    @get:Rule val compose=createComposeRule()
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    @Before fun keepTestScreenOn() {
        instrumentation.runOnMainSync { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).forEach {
            it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } }
    }
    private fun waitFor(timeout: Long,condition: ()->Boolean) {
        val deadline=SystemClock.elapsedRealtime()+timeout
        while(!condition()) { assertTrue("Timed out waiting for local Wi-Fi peer",SystemClock.elapsedRealtime()<deadline);SystemClock.sleep(25) }
    }
    private fun testPeer(): Pair<String, String> {
        val args = InstrumentationRegistry.getArguments()
        val session = args.getString("test_session").orEmpty()
        // A single connected Gradle task gives both tablets the same instrumentation arguments.
        // Explicit roles still take precedence when launching instrumentation separately.
        val role = args.getString("test_role") ?: when (android.os.Build.MODEL) {
            args.getString("test_role_a_model") -> "A"
            args.getString("test_role_b_model") -> "B"
            else -> ""
        }
        assumeTrue(session.matches(Regex("[0-9a-f-]{36}")) && role in listOf("A","B"))
        return session to role
    }

    @Test fun encryptedWifiSyncArrivesWhileBothTabletsKeepWriting() {
        val (session, role) = testPeer()
        val args = InstrumentationRegistry.getArguments()
        val context=instrumentation.targetContext
        val slowDisk = args.getString("test_slow_disk") == "true"
        // Queue real disk work behind a controlled delay, without changing production save code.
        val disk = if (slowDisk) NoteViewModel::class.java.getDeclaredField("disk").apply {
            isAccessible = true
        }.get(null) as java.util.concurrent.ExecutorService else null
        val directory=Files.createTempDirectory(context.cacheDir.toPath(),"local-sync-").toFile()
        val application=IsolatedApplication(context,directory)
        val realSize=args.getString("test_real_library")=="true"
        val largeNotebook=if(realSize) requireNotNull(LibraryStore(File(context.filesDir,"library")).read()).books.maxBy { it.notebook.pages.size }.notebook.let { notebook ->
            notebook.copy(current=0,pages=notebook.pages.map { page -> page.withSettingsOf(NoteDocument()).copy(
                strokes=page.strokes.filter { it.tool==InkTool.IMAGE },undo=emptyList(),redo=emptyList()) })
        } else Notebook()
        val seed=NotebookLibrary(listOf(NamedNotebook("isolated-local-test","Local sync test",largeNotebook,
            folder="isolated-folder",modified=1)),"isolated-local-test",listOf("isolated-folder"),
            listOf(FolderInfo("isolated-folder","Original folder",modified=1)))
        LibraryStore(File(directory,"library")).write(seed)
        // A configured peer has already completed Drive setup and saved its common ancestor.
        // Without this checkpoint, reconnecting to the fake Drive correctly retains its stale
        // notebook as a conflict copy, which would test first setup instead of outage recovery.
        val initialCloudFile = CloudFile("test-$session", 1)
        File(directory, "cloud-baseline.oncb").outputStream().use {
            CloudBaselineCodec.write(CloudSyncResult(initialCloudFile, seed), it)
        }
        val credentials=LocalSyncCredentials("test-$session",java.security.MessageDigest.getInstance("SHA-256").digest(session.toByteArray()))
        val tape = studyTape(framedTapeOutline(ShapeKind.ELLIPSE, InkPoint(.2f, .3f), InkPoint(.6f, .5f), PageSize()),
            DEFAULT_TAPE_COLOR, 40f, StudyTapePattern.DIAGONAL, StudyTapeShape.ELLIPSE).toggledStudyTape()
        val models=ViewModelStore()
        lateinit var notes: NoteViewModel
        val finished = "Finished $role"
        val finalAcknowledged = java.util.concurrent.atomic.AtomicBoolean()
        val readyAcknowledged = java.util.concurrent.atomic.AtomicBoolean()
        val wifiAvailable = java.util.concurrent.atomic.AtomicBoolean(true)
        val cloudAvailable = java.util.concurrent.atomic.AtomicBoolean(false)
        instrumentation.runOnMainSync { notes=NoteViewModel(application);models.put("local-sync",notes) }
        fun words(): Set<String> { var value=emptySet<String>();instrumentation.runOnMainSync { value=notes.document.strokes.map { it.text }.toSet() };return value }
        fun peers(): Int { var count = 0; instrumentation.runOnMainSync { count = notes.localSyncPeers }; return count }
        fun add(text: String) { instrumentation.runOnMainSync { notes.add(Ink(objectPoints(.1f,.1f,.3f,.2f),0xFF111111.toInt(),24f,InkTool.TEXT,text=text)) } }
        val fakeCloud=object : CloudLibraryStore {
            var copy=seed;var revision=initialCloudFile
            override fun findLibrary(): CloudFile {
                if (!cloudAvailable.get()) throw java.io.IOException("Isolated Drive outage")
                return revision
            }
            override fun readLibrary(file: CloudFile)=copy
            override fun writeLibrary(expected: CloudFile?,library: NotebookLibrary): CloudFile {
                // A slow cloud upload must never stall the independent local channel.
                Thread.sleep(3000)
                assertEquals(revision,expected);copy=library;revision=revision.copy(version=revision.version+1);return revision
            }
        }
        try {
            waitFor(10000) { var ready=false;instrumentation.runOnMainSync { ready=notes.ready };ready }
            instrumentation.runOnMainSync {
                notes.cloudStoreFactory={ _,_->fakeCloud }
                notes.localSyncTestCredentials=credentials;notes.localSyncTestBase=seed
                notes.localSyncTestWifi = wifiAvailable::get
                notes.localSyncTestAcknowledged = { snapshot ->
                    val ink = snapshot.selected?.notebook?.page?.strokes.orEmpty()
                    if (ink.any { it.text == "Ready $role" }) readyAcknowledged.set(true)
                    if (ink.any { it.text == finished }) finalAcknowledged.set(true)
                }
                notes.onCloudAuthorized("isolated-local-test");notes.onAppForeground()
            }
            waitFor(25000) { peers() > 0 }
            if (role == "A") instrumentation.runOnMainSync { notes.add(tape) }
            add("Ready $role")
            waitFor(if(realSize) 45000 else 10000) {
                readyAcknowledged.get() && words().containsAll(listOf("Ready A", "Ready B"))
            }
            // Only B loses Wi-Fi. Both peers must reconnect while Drive is still unavailable.
            if (role == "B") {
                wifiAvailable.set(false)
                waitFor(12_000) {
                    var waiting = false
                    instrumentation.runOnMainSync { waiting = notes.localSyncStatus == "Connect both tablets to the same Wi-Fi" }
                    waiting
                }
            } else waitFor(12_000) { peers() == 0 }
            add("Offline $role")
            instrumentation.runOnMainSync {
                if (role == "A") notes.renameFolder("isolated-folder", "Renamed offline")
                else notes.colorFolder("isolated-folder", 0xFF5B9CF5.toInt())
            }
            wifiAvailable.set(true)
            waitFor(25_000) { peers() > 0 && words().containsAll(listOf("Offline A", "Offline B")) }
            cloudAvailable.set(true)
            val other=if(role=="A") "B" else "A"
            val before=words();val began=SystemClock.elapsedRealtime()
            var receivedDuring=0L;var maxRoundTrip=0L
            repeat(24) { index ->
                disk?.execute { SystemClock.sleep(180) }
                add("$role $index");SystemClock.sleep(100)
                if(receivedDuring==0L && words().any { it.startsWith("$other ") && it !in before }) receivedDuring=SystemClock.elapsedRealtime()-began
                instrumentation.runOnMainSync { maxRoundTrip=maxOf(maxRoundTrip,notes.localSyncRoundTripMs) }
            }
            waitFor(10000) { val value=words();(0 until 24).all { "A $it" in value && "B $it" in value } }
            assertTrue("Remote ink must arrive while this tablet is still writing",receivedDuring>0L)
            if(!realSize && !slowDisk) assertTrue("Local round trip should stay below 1.5 seconds",maxRoundTrip in 1..1499)
            // B answers only after receiving A's marker, then closes after its reply is acknowledged.
            // A keeps its connection open to deliver that acknowledgement.
            if (role == "B") waitFor(10000) { "Finished A" in words() }
            add(finished)
            waitFor(10000) { finalAcknowledged.get() }
            if (role == "A") {
                waitFor(10000) { "Finished B" in words() }
                waitFor(10000) { peers() == 0 }
            }
            instrumentation.runOnMainSync {
                assertEquals(1, notes.library.books.size)
                assertEquals(seed.selected!!.notebook.page.strokes.size + 55, notes.document.strokes.size)
                val transferred = notes.document.strokes.single { it.isStudyTape }
                assertEquals(tape.text, transferred.text)
                assertEquals(tape.points, transferred.points)
                assertEquals(tape.color, transferred.color)
                assertEquals(tape.width, transferred.width, 0f)
                assertEquals(StudyTapeShape.ELLIPSE, transferred.studyTapeShape)
                assertEquals(StudyTapePattern.DIAGONAL, transferred.studyTapePattern)
                assertTrue(transferred.studyTapeRevealed)
                assertEquals("Renamed offline", notes.library.folderInfo("isolated-folder")!!.name)
                assertEquals(0xFF5B9CF5.toInt(), notes.library.folderInfo("isolated-folder")!!.color)
                assertEquals("isolated-folder", notes.library.selected!!.folder)
            }
            instrumentation.sendStatus(0,Bundle().apply { putString("stream",
                "\nWi-Fi device $role: reconnected without Drive, kept independent folder rename/color and notebook membership, exchanged both offline edits and 48 live strokes; slow_disk=$slowDisk; first_remote_ms=$receivedDuring; max_round_trip_ms=$maxRoundTrip\n") })
        } catch(error: Throwable) {
            var debug=""
            instrumentation.runOnMainSync { debug="${notes.localSyncStatus}; peers=${notes.localSyncPeers}; "+notes.library.books.joinToString { "${it.name}:${it.notebook.page.strokes.size}" }+
                "; missing="+(0 until 24).flatMap { listOf("A $it","B $it") }.filter { it !in notes.document.strokes.map { ink -> ink.text } } }
            instrumentation.sendStatus(0,Bundle().apply { putString("stream","\nLocal device $role: $debug\n") });throw error
        } finally {
            instrumentation.runOnMainSync { notes.disconnectCloud();notes.onAppBackground() }
            waitFor(10000) { var saving=false;instrumentation.runOnMainSync { saving=notes.status.startsWith("Saving") };!saving }
            instrumentation.runOnMainSync { models.clear() };application.clean();directory.deleteRecursively()
        }
    }

    @Test fun wifiPullTransfersMoreThan64MiBAndAcknowledgesAfterSaving() {
        val (session, role) = testPeer()
        val context = instrumentation.targetContext
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "wifi-large-").toFile()
        val application = IsolatedApplication(context, directory)
        val credentials = LocalSyncCredentials("large-$session",
            java.security.MessageDigest.getInstance("SHA-256").digest("large-$session".toByteArray()))
        val book = NamedNotebook("large", "Large Wi-Fi transfer", Notebook(), modified = 1)
        val baseline = NotebookLibrary(listOf(book), book.id)
        val random = java.util.Random(41)
        val source = if (role == "A") {
            val pages = List(18) {
                val image = java.util.Base64.getEncoder().encodeToString(ByteArray(3 * 1024 * 1024).also(random::nextBytes))
                NoteDocument(strokes = listOf(Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f,
                    InkTool.IMAGE, image = image)), undo = emptyList())
            }
            baseline.metadata(book.id) { it.copy(notebook = Notebook(pages), modified = 2) }
        } else baseline
        val store = LibraryStore(File(directory, "library"))
        store.write(source)
        val saved = java.util.concurrent.atomic.AtomicReference(source)
        val acknowledged = java.util.concurrent.atomic.AtomicBoolean()
        val finished = java.util.concurrent.atomic.AtomicBoolean()
        val transferMillis = java.util.concurrent.atomic.AtomicLong()
        val progressSeen = java.util.concurrent.atomic.AtomicBoolean()
        val failure = java.util.concurrent.atomic.AtomicReference<Throwable>()
        val id = if (role == "A") "a".repeat(32) else "b".repeat(32)
        lateinit var service: LocalNetworkSync
        service = LocalNetworkSync(application, credentials, id, baseline, source, onPatch = { patch, done ->
            runCatching {
                val before = saved.get()
                val next = patch.applyTo(before)
                if (next !== before) {
                    store.write(next)
                    saved.set(next)
                    service.update(next)
                }
                done(true)
                if (role == "B" && next.selected!!.name == "Large Wi-Fi transfer confirmed") finished.set(true)
            }.onFailure { failure.set(it); done(false) }
        }, onPeers = {}, onError = { failure.set(AssertionError(it)) }, onAcknowledged = { snapshot, millis ->
            if (snapshot.selected!!.notebook.pages.size == 18) {
                transferMillis.compareAndSet(0L, millis)
                acknowledged.set(true)
            }
            if (snapshot.selected!!.name == "Large Wi-Fi transfer confirmed") finished.set(true)
        }, onTransferStatus = { status ->
            if (status?.startsWith(if (role == "A") "Sending over Wi-Fi" else "Receiving over Wi-Fi") == true)
                progressSeen.set(true)
        })
        try {
            service.start()
            fun waitForTransfer(condition: () -> Boolean) = waitFor(150_000) {
                failure.get()?.let { throw AssertionError("Large Wi-Fi transfer failed on $role", it) }
                condition()
            }
            if (role == "A") {
                waitForTransfer(acknowledged::get)
                val confirmed = source.metadata(book.id) { it.copy(name = "Large Wi-Fi transfer confirmed", modified = 3) }
                service.update(confirmed)
            }
            waitForTransfer(finished::get)
            assertTrue("A large automatic transfer must show progress", progressSeen.get())
            instrumentation.sendStatus(0, Bundle().apply {
                putString("stream", "\nLarge Wi-Fi device $role: transfer_ack_ms=${transferMillis.get()}; progress_visible=true\n")
            })
            if (role == "B") {
                val restored = requireNotNull(LibraryStore(File(directory, "library")).read())
                assertEquals("Large Wi-Fi transfer confirmed", restored.selected!!.name)
                val pages = restored.selected!!.notebook.pages
                assertEquals(18, pages.size)
                for (page in pages) {
                    val expected = java.util.Base64.getEncoder().encodeToString(ByteArray(3 * 1024 * 1024).also(random::nextBytes))
                    assertEquals(expected, page.strokes.single().image)
                }
                // Leave the connection alive until the sender receives the final acknowledgement.
                SystemClock.sleep(3000)
            }
        } finally {
            service.close()
            application.clean()
            directory.deleteRecursively()
        }
    }
    /** Uses the real account/settings but performs no notebook edits and deletes no user files. */
    @Test fun productionSettingsAutomaticallyConnectTheTwoAuthorizedTablets() {
        val context=instrumentation.targetContext
        val application=context.applicationContext as Application
        val models=ViewModelStore()
        lateinit var notes: NoteViewModel
        instrumentation.runOnMainSync { notes=NoteViewModel(application);models.put("production-local",notes) }
        try {
            instrumentation.runOnMainSync { notes.onAppForeground() }
            compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme {
                CloudAuthorizationHost(notes)
                CloudDialog(notes,{})
            } }
            waitFor(45000) {
                var connected=false
                instrumentation.runOnMainSync { connected=notes.localSyncPeers>0 && notes.cloudStatus=="Synced with Google Drive" }
                connected
            }
            compose.onNodeWithText("Live on Wi-Fi",substring=true).performScrollTo().assertIsDisplayed()
            instrumentation.sendStatus(0,Bundle().apply { putString("stream","\nProduction Wi-Fi settings: automatically connected to the other authorized tablet\n") })
            // Leave time for the other tablet's UI assertion before disconnecting this peer.
            SystemClock.sleep(5000)
        } catch(error: Throwable) {
            var debug=""
            instrumentation.runOnMainSync { debug="${notes.cloudStatus}; ${notes.localSyncStatus}; peers=${notes.localSyncPeers}; authorizing=${notes.cloudAuthorizationInProgress}" }
            instrumentation.sendStatus(0,Bundle().apply { putString("stream","\nProduction settings status: $debug\n") });throw error
        } finally { instrumentation.runOnMainSync { notes.onAppBackground();models.clear() } }
    }
    private class IsolatedApplication(private val context: Context,private val directory: File): Application() {
        private val prefix="local-sync-${UUID.randomUUID()}-";private val names=mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir()=directory
        override fun getCacheDir() = File(directory, "cache").apply { mkdirs() }
        override fun getSharedPreferences(name: String,mode: Int): SharedPreferences {
            names+=prefix+name;return context.getSharedPreferences(prefix+name,mode)
        }
        fun clean() { names.forEach(context::deleteSharedPreferences) }
    }
}
