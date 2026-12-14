package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.SystemClock
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Started on two tablets with the same test_session and different test_role arguments. */
class CloudTwoDeviceTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext
    private fun token(): String {
        val result=Tasks.await(Identity.getAuthorizationClient(context).authorize(AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file"))).build()),30,TimeUnit.SECONDS)
        assumeFalse("Use existing authorization only",result.hasResolution())
        return requireNotNull(result.accessToken)
    }
    private fun waitFor(timeout: Long, condition: () -> Boolean) {
        val limit=SystemClock.elapsedRealtime()+timeout
        while (!condition()) { assertTrue("Timed out waiting for the other tablet",SystemClock.elapsedRealtime()<limit);SystemClock.sleep(50) }
    }
    @Test fun exchangeStrokesAcrossPhysicalDevices() {
        val args=InstrumentationRegistry.getArguments()
        val session=args.getString("test_session").orEmpty();val role=args.getString("test_role").orEmpty()
        assumeTrue(session.matches(Regex("[0-9a-f-]{36}")) && role in listOf("A","B"))
        val access=token();val name="OpenNote-device-test-$session.onlb"
        val drive=DriveClient(access,libraryName=name)
        val seed=NotebookLibrary(listOf(NamedNotebook("isolated-physical-test","Physical sync test",Notebook(),modified=1)),"isolated-physical-test")
        if (role=="A" && drive.findLibrary()==null) drive.writeLibrary(null,seed)
        waitFor(30000) { drive.findLibrary()!=null }
        val directory=Files.createTempDirectory(context.cacheDir.toPath(),"physical-sync-").toFile()
        val application=IsolatedApplication(context,directory)
        LibraryStore(File(directory,"library")).write(seed)
        val models=ViewModelStore()
        lateinit var notes: NoteViewModel
        instrumentation.runOnMainSync { notes=NoteViewModel(application);models.put("sync",notes) }
        fun words(): Set<String> {
            var result=emptySet<String>()
            instrumentation.runOnMainSync { result=notes.document.strokes.map { it.text }.toSet() }
            return result
        }
        fun add(text: String) { instrumentation.runOnMainSync {
            notes.add(Ink(objectPoints(.1f,.1f,.3f,.2f),0xFF111111.toInt(),24f,InkTool.TEXT,text=text))
        } }
        try {
            waitFor(15000) { var ready=false;instrumentation.runOnMainSync { ready=notes.ready };ready }
            instrumentation.runOnMainSync {
                notes.cloudStoreFactory={ token,_ ->
                    val client=DriveClient(token,libraryName=name)
                    object : CloudLibraryStore {
                        override fun findLibrary()=client.findLibrary()
                        override fun readLibrary(file: CloudFile)=client.readLibrary(file)
                        override fun writeLibrary(expected: CloudFile?,library: NotebookLibrary)=client.writeLibrary(expected,library)
                    }
                }
                notes.onCloudAuthorized(access);notes.onAppForeground()
            }
            add("Ready $role")
            waitFor(45000) { words().containsAll(listOf("Ready A","Ready B")) }
            val other=if (role=="A") "B" else "A"
            val beforeWriting=words()
            val began=SystemClock.elapsedRealtime()
            var firstRemote=0L
            repeat(24) { index ->
                add("$role $index")
                SystemClock.sleep(400)
                if (firstRemote==0L && words().any { it.startsWith("$other ") && it !in beforeWriting }) firstRemote=SystemClock.elapsedRealtime()-began
            }
            val writingEnded=SystemClock.elapsedRealtime()-began
            waitFor(60000) { val received=words();(0 until 24).all { "A $it" in received && "B $it" in received } }
            // An intermediate receive may finish before our own upload. Keep the peer running
            // until every stroke is confirmed on Drive; disconnecting earlier would cancel it.
            waitFor(60000) {
                val file=drive.findLibrary()
                val confirmed=file?.let(drive::readLibrary)?.selected?.notebook?.page?.strokes?.map { it.text }?.toSet().orEmpty()
                (0 until 24).all { "A $it" in confirmed && "B $it" in confirmed }
            }
            var count=0
            instrumentation.runOnMainSync { count=notes.library.books.size }
            assertEquals("Concurrent additions must stay in one notebook",1,count)
            assertEquals(50,words().size)
            instrumentation.runOnMainSync { assertEquals("No duplicate strokes",50,notes.document.strokes.size) }
            instrumentation.sendStatus(0,Bundle().apply {
                putString("stream","\nDevice $role: 24 local + 24 remote strokes, first remote during writing=${firstRemote>0L}, delay_ms=$firstRemote, writing_ms=$writingEnded\n")
            })
        } catch (error: Throwable) {
            var debug=""
            instrumentation.runOnMainSync { debug="${notes.cloudStatus}; books="+notes.library.books.joinToString {
                "${it.name}: ${it.notebook.page.strokes.size} strokes"
            } }
            instrumentation.sendStatus(0,Bundle().apply { putString("stream","\nDevice $role failure: $debug\n") })
            throw error
        } finally {
            instrumentation.runOnMainSync { notes.disconnectCloud();notes.onAppBackground() }
            waitFor(15000) { var saving=false;instrumentation.runOnMainSync { saving=notes.status.startsWith("Saving") };!saving }
            instrumentation.runOnMainSync { models.clear() }
            application.clean();directory.deleteRecursively()
        }
    }
    @Test fun removeSharedTestFile() {
        val session=InstrumentationRegistry.getArguments().getString("test_session").orEmpty()
        assumeTrue(session.matches(Regex("[0-9a-f-]{36}")))
        val drive=DriveClient(token(),libraryName="OpenNote-device-test-$session.onlb")
        while (true) {
            val file=drive.findLibrary() ?: break
            val library=drive.readLibrary(file)
            instrumentation.sendStatus(0,Bundle().apply { putString("stream","\nTemporary test file: "+library.books.joinToString {
                "${it.name}: ${it.notebook.page.strokes.size} strokes"
            }+"\n") })
            drive.trashFile(file.id)
        }
    }
    private class IsolatedApplication(private val context: Context,private val directory: File): Application() {
        private val prefix="physical-sync-${UUID.randomUUID()}-"
        private val preferences=mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir()=directory
        override fun getSharedPreferences(name: String,mode: Int): SharedPreferences {
            preferences+=prefix+name;return context.getSharedPreferences(prefix+name,mode)
        }
        fun clean() { preferences.forEach(context::deleteSharedPreferences) }
    }
}
