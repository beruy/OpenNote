package com.opennote.app

import android.os.Bundle
import android.util.AtomicFile
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Test

class ConflictDeletionDeviceTest {
    @Test fun deletionSurvivesRestartAndPeerTransfer() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val mode=InstrumentationRegistry.getArguments().getString("repair_mode")
        if (mode!=null) { repair(mode);return }
        val source=NamedNotebook("source","pdf",Notebook(listOf(NoteDocument().add(
            Ink(objectPoints(.1f,.1f,.5f,.3f),0,24f,InkTool.TEXT,text="Retain these notes")))),modified=1)
        val copy=source.copy(id=conflictRecoveryId(source),name="pdf (sync conflict)",conflictSourceId=source.id)
        val original=NotebookLibrary(listOf(source,copy),source.id)
        val deleted=original.metadata(source.id) { it.copy(trashed=true,modified=2) }
        val directory=java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(),"conflict-delete-").toFile()
        try {
            LibraryStore(directory).write(deleted)
            val restarted=LibraryStore(directory).read()!!
            val encoded=LocalSyncMedia().encode(LocalSyncPatch.between(original,restarted))
            val received=LocalSyncMedia().decode(encoded).applyTo(original)
            assertTrue(received.books.all { it.trashed })
            assertEquals("Retain these notes",received.books.last().notebook.page.strokes.single().text)
            assertTrue(reconcileCloudLibrary(received,original,null).books.all { it.trashed })
        } finally { directory.deleteRecursively() }
    }

    /** Personal repair modes are invoked explicitly; preparing never changes the library or Drive. */
    private fun repair(mode: String) {
        require(mode in setOf("prepare","apply","receive"))
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val localStore=LibraryStore(File(context.filesDir,"library"))
        val local=localStore.read()!!
        val target=local.books.single { it.name=="pdf (sync conflict)" && it.folder.isEmpty() }
        val source=local.books.single { it.name=="pdf" && it.folder.isEmpty() && it.trashed }
        val protected=local.books.filter { !local.isNotebookTrashed(it) && !it.name.endsWith(" (sync conflict)") }
        val backup=File(context.filesDir,"conflict-delete-before.onlb")
        if (mode=="prepare" || !backup.exists()) backup.outputStream().buffered().use { NotebookLibraryCodec.write(local,it) }
        if (mode=="prepare") File(context.filesDir,"conflict-delete-affected.onlb").outputStream().buffered().use {
            NotebookLibraryCodec.write(NotebookLibrary(listOf(target),target.id),it)
        }
        val baseline=File(context.filesDir,"cloud-baseline.oncb").inputStream().buffered().use(CloudBaselineCodec::read)
        val authorization=Tasks.await(Identity.getAuthorizationClient(context).authorize(AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file"))).build()),30,TimeUnit.SECONDS)
        assumeFalse("Existing authorization required",authorization.hasResolution())
        val drive=DriveClient(requireNotNull(authorization.accessToken))
        val file=requireNotNull(drive.findLibrary())
        val remote=drive.readLibrary(file)
        val repaired=reconcileCloudLibrary(local,remote,baseline.takeIf { it.file.id==file.id }?.library)
        val repairedTarget=repaired.books.single { it.id==target.id }
        assertTrue("The exact legacy PDF copy must follow its deleted source into Trash",repairedTarget.trashed)
        assertEquals(source.id,repairedTarget.conflictSourceId)
        assertTrue(repaired.books.single { it.id==source.id }.trashed)
        assertTrue(protected.all { before -> repaired.books.any { it.id==before.id && !repaired.isNotebookTrashed(it) } })
        assertTrue("Repair must preserve the content of every other notebook",local.books.filter { it.id!=target.id }.all { before ->
            repaired.books.firstOrNull { it.id==before.id }?.sameCloudContent(before)==true
        })
        assertTrue(repaired.books.any { it.name=="pdf" && it.folder=="Lise Fizik" && !it.trashed && it.notebook.pages.size==417 })
        File(context.filesDir,"conflict-delete-prepared.onlb").outputStream().buffered().use { NotebookLibraryCodec.write(repaired,it) }
        instrumentation.sendStatus(0,Bundle().apply { putString("stream","\nRepair $mode prepared: ${local.books.size} -> ${repaired.books.size} records; newly trashed=${repaired.books.filter { b -> b.trashed && local.books.any { it.id==b.id && !it.trashed } }.map { it.name }}; Fizik11 PDF retained; backup=${backup.length()} bytes\n") })
        if (mode=="prepare") return
        val confirmed=if (mode=="apply") {
            val updated=drive.writeLibrary(file,repaired)
            val readback=drive.readLibrary(updated)
            assertTrue(readback.sameCloudContent(repaired))
            CloudSyncResult(updated,readback)
        } else {
            assertTrue("The peer must converge with the repaired Drive state",remote.sameCloudContent(repaired))
            CloudSyncResult(file,remote)
        }
        localStore.write(repaired)
        assertEquals("Only notebook metadata should change",0,localStore.lastPagesWritten)
        val atomic=AtomicFile(File(context.filesDir,"cloud-baseline.oncb"))
        val output=atomic.startWrite()
        try { CloudBaselineCodec.write(confirmed,output);atomic.finishWrite(output) }
        catch (error: Throwable) { atomic.failWrite(output);throw error }
        val restarted=LibraryStore(File(context.filesDir,"library")).read()!!
        assertTrue(restarted.books.single { it.id==target.id }.trashed)
        assertTrue(protected.all { before -> restarted.books.any { it.id==before.id && !restarted.isNotebookTrashed(it) } })
        if (mode=="receive" && InstrumentationRegistry.getArguments().getString("enable_drive")=="true") {
            assertTrue(context.getSharedPreferences("editor_preferences",android.content.Context.MODE_PRIVATE).edit().putBoolean("cloud_sync",true).commit())
        }
        instrumentation.sendStatus(0,Bundle().apply { putString("stream","\nRepair $mode verified after restart; Drive version=${confirmed.file.version}; all content retained, obsolete PDF copy in Trash\n") })
    }
}
