package com.opennote.app

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Reads the real library and Drive copy. Does not apply, upload, delete or rename anything. */
class SyncRecoveryAuditDeviceTest {
    @Test fun localLibraryCanBeComparedWithSavedCloudBaselineWithoutNetwork() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val index=File(context.filesDir,"library/library.index")
        val before=index.readBytes()
        val local=requireNotNull(LibraryStore(File(context.filesDir,"library")).read())
        val baseline=File(context.filesDir,"cloud-baseline.oncb").inputStream().buffered().use(CloudBaselineCodec::read)
        val theirs=baseline.library.books.associateBy { it.id }
        val changed=local.books.filter { mine -> theirs[mine.id]?.let(mine::sameCloudContent) != true }
        val modifiedOnly=changed.count { mine -> theirs[mine.id]?.let { mine.copy(modified=it.modified).sameCloudContent(it) } == true }
        val changedStrokePages=local.books.sumOf { mine ->
            val old=theirs[mine.id]?.notebook?.pages.orEmpty()
            mine.notebook.pages.withIndex().count { (index,page) -> old.getOrNull(index)?.strokes != page.strokes }
        }
        val changedPageCounts=local.books.count { theirs[it.id]?.notebook?.pages?.size != it.notebook.pages.size }
        assertTrue("Temporary fixtures must never enter the personal library",local.books.none {
            it.id in setOf("isolated-local-test","large") || it.name in setOf("Fix regression","Large Wi-Fi transfer","Large Wi-Fi transfer confirmed")
        })
        val navigationOnly=local.books.count { mine -> theirs[mine.id]?.let {
            mine.sameCloudContent(it) && mine.notebook.current != it.notebook.current
        } == true }
        assertArrayEquals("This audit never writes the personal library",before,index.readBytes())
        instrumentation.sendStatus(0,Bundle().apply {
            putString("stream","\nLocal checkpoint audit: local=${local.books.size}, baseline=${baseline.library.books.size}, " +
                "matches_baseline=${local.sameCloudContent(baseline.library)}, changed_books=${changed.size}, " +
                "modified_only_books=$modifiedOnly, changed_stroke_pages=$changedStrokePages, changed_page_counts=$changedPageCounts, " +
                "navigation_only_books=$navigationOnly, selection_differs=${local.selectedId != baseline.library.selectedId}, " +
                "baseline_version=${baseline.file.version}\n")
        })
    }

    @Test fun currentLibraryAndDriveCanBeComparedWithoutChangingNotes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val store = LibraryStore(File(context.filesDir, "library"))
        val local = requireNotNull(store.read())
        val baseline = runCatching {
            File(context.filesDir, "cloud-baseline.oncb").inputStream().buffered().use(CloudBaselineCodec::read)
        }.getOrNull()
        val authorization = Tasks.await(Identity.getAuthorizationClient(context).authorize(AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file"))).build()), 30, TimeUnit.SECONDS)
        assumeFalse("Existing authorization is required for this read-only audit", authorization.hasResolution())
        val drive = DriveClient(requireNotNull(authorization.accessToken))
        var snapshot: CloudSyncResult? = null
        repeat(4) { attempt ->
            if (snapshot == null) try {
                val file = requireNotNull(drive.findLibrary())
                snapshot = CloudSyncResult(file, drive.readLibrary(file))
            } catch (changed: CloudVersionChanged) {
                if (attempt == 3) throw changed
                android.os.SystemClock.sleep(500)
            }
        }
        val remote = requireNotNull(snapshot)
        val merged = reconcileCloudLibrary(local, remote.library,
            baseline?.takeIf { it.file.id == remote.file.id }?.library)
        assertTrue("The audit must leave the local library unchanged", local.sameCloudContent(requireNotNull(store.read())))
        instrumentation.sendStatus(0, Bundle().apply {
            putString("stream", "\nRead-only sync audit: local=${local.books.size}, Drive=${remote.library.books.size}, " +
                "merged=${merged.books.size}, matches_drive=${local.sameCloudContent(remote.library)}, " +
                "Drive_version=${remote.file.version}\n")
        })
    }

    @Test fun existingFizik11SurvivesReconciliationWithTheActualDriveLibrary() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val local=requireNotNull(LibraryStore(File(context.filesDir,"library")).read())
        val folder=requireNotNull(local.folderTree().singleOrNull { it.name=="Fizik11" })
        val localBooks=local.books.filter { it.folder==folder.id && !local.isNotebookTrashed(it) }
        val publishRecovery=InstrumentationRegistry.getArguments().getString("publish_recovery")=="true"
        if (publishRecovery) assertEquals(5,localBooks.size)
        val baseline=File(context.filesDir,"cloud-baseline.oncb").inputStream().buffered().use(CloudBaselineCodec::read)
        val authorization=Tasks.await(Identity.getAuthorizationClient(context).authorize(AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file"))).build()),30,TimeUnit.SECONDS)
        assumeFalse("Existing authorization is required; this audit never opens consent",authorization.hasResolution())
        val drive=DriveClient(requireNotNull(authorization.accessToken))
        val file=requireNotNull(drive.findLibrary())
        val remote=drive.readLibrary(file)
        File(context.cacheDir,"sync-recovery-remote.onlb").outputStream().buffered().use { NotebookLibraryCodec.write(remote,it) }
        val base=baseline.takeIf { it.file.id==file.id }?.library
        val merged=reconcileCloudLibrary(local,remote,base)
        fun activeInFolder(library: NotebookLibrary) = library.books.filter {
            it.folder==folder.id && !library.isNotebookTrashed(it)
        }
        fun state(library: NotebookLibrary, id: String): String {
            val book=library.books.firstOrNull { it.id==id }
                ?: return if (id in library.deletedBookIds) "permanently deleted" else "absent"
            return when {
                library.isNotebookTrashed(book) -> "in Trash"
                book.folder!=folder.id -> "in another folder"
                else -> "active in Fizik11"
            }
        }
        val compared=listOfNotNull(base,local,remote)
        val folderDifferences=compared.flatMap(::activeInFolder).distinctBy { it.id }.mapNotNull { book ->
            val states=compared.map { state(it,book.id) }
            if (states.distinct().size==1) null
            else "${book.name}: local=${state(local,book.id)}, Drive=${state(remote,book.id)}, " +
                "baseline=${base?.let { state(it,book.id) } ?: "unavailable"}"
        }
        instrumentation.sendStatus(0,Bundle().apply {
            putString("stream","\nFizik11 active notebooks: local=${localBooks.size}, Drive=${activeInFolder(remote).size}, " +
                "baseline=${base?.let { activeInFolder(it).size }}, merged=${activeInFolder(merged).size}; " +
                "library matches Drive=${local.sameCloudContent(remote)}\n${folderDifferences.joinToString("\n")}\n")
        })
        File(context.cacheDir,"sync-recovery-merged.onlb").outputStream().buffered().use { NotebookLibraryCodec.write(merged,it) }
        assertNotNull(merged.folderTree().firstOrNull { it.id==folder.id && it.name=="Fizik11" })
        assertTrue(localBooks.all { book -> merged.books.any { it.id==book.id && !merged.isNotebookTrashed(it) } })
        assertTrue(local.books.filterNot(local::isNotebookTrashed).all { book ->
            merged.books.any { it.id==book.id && !merged.isNotebookTrashed(it) }
        })
        val images=local.books.flatMap { it.notebook.pages }.flatMap { it.strokes }.map { it.image }.filter { it.isNotEmpty() }.associateBy { it }
        val remoteImages=remote.books.flatMap { it.notebook.pages }.flatMap { it.strokes }.map { it.image }.filter { it.isNotEmpty() }
        var shared=0
        remoteImages.forEach { image -> images[image]?.let { assertSame(it,image);shared++ } }
        instrumentation.sendStatus(0,Bundle().apply {
            putString("stream","\nRead-only audit: Fizik11 preserved; local=${local.books.size}, remote=${remote.books.size}, merged=${merged.books.size}, shared media=$shared; Drive version=${file.version}\n")
        })
        if (publishRecovery) {
            val updated=drive.writeLibrary(file,merged)
            val confirmed=drive.readLibrary(updated)
            assertTrue("Drive readback must match the staged recovery",confirmed.sameCloudContent(merged))
            LibraryStore(File(context.filesDir,"library")).write(merged)
            val atomic=android.util.AtomicFile(File(context.filesDir,"cloud-baseline.oncb"))
            val output=atomic.startWrite()
            try { CloudBaselineCodec.write(CloudSyncResult(updated,confirmed),output);atomic.finishWrite(output) }
            catch (error: Throwable) { atomic.failWrite(output);throw error }
            instrumentation.sendStatus(0,Bundle().apply {
                putString("stream","\nRecovery published and read back: ${merged.books.size} notebooks; Fizik11 and all active local notes retained; Drive version=${updated.version}\n")
            })
        }
    }
}
