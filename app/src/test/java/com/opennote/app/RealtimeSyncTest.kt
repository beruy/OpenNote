package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class RealtimeSyncTest {
    private fun ink(text: String)=Ink(objectPoints(.1f,.1f,.3f,.2f),0xFF18243B.toInt(),24f,InkTool.TEXT,text=text)
    private fun library(vararg pages: NoteDocument)=NotebookLibrary(listOf(NamedNotebook("shared","Shared notebook",Notebook(pages.toList()),modified=1)),"shared")
    private fun edit(base: NotebookLibrary,page: Int=0,text: String,time: Long=2)=base.copy(books=base.books.map {
        it.copy(modified=time,notebook=it.notebook.copy(pages=it.notebook.pages.mapIndexed { i,p -> if (i==page) p.add(ink(text)) else p }))
    })
    private fun words(library: NotebookLibrary,page: Int=0)=library.selected!!.notebook.pages[page].strokes.map { it.text }

    @Test fun simultaneousStrokesOnTheSamePageConvergeRegardlessOfClockAndArrivalOrder() {
        val base=library(NoteDocument().add(ink("Original")))
        val a=edit(base,text="Tablet A",time=9000);val b=edit(base,text="Tablet B",time=2)
        val ab=reconcileCloudLibrary(a,b,base);val ba=reconcileCloudLibrary(b,a,base)
        assertEquals(1,ab.books.size)
        assertEquals(listOf("Original"),words(ab).take(1))
        assertEquals(setOf("Original","Tablet A","Tablet B"),words(ab).toSet())
        assertEquals(words(ab),words(ba))
        assertEquals(ab,reconcileCloudLibrary(ab,b,base))
    }
    @Test fun continuingToWriteDuringAnUploadKeepsNewLocalAndRemoteStrokes() {
        val base=library(NoteDocument())
        val snapshot=edit(base,text="Sent stroke")
        val current=edit(snapshot,text="Still writing",time=3)
        val incoming=edit(base,text="Other tablet",time=4)
        val published=reconcileCloudLibrary(snapshot,incoming,base)
        val currentAfterResponse=reconcileCloudLibrary(current,published,snapshot)
        assertEquals(setOf("Sent stroke","Still writing","Other tablet"),words(currentAfterResponse).toSet())
        assertEquals(1,currentAfterResponse.books.size)
    }
    @Test fun anIncomingInsertionBeforeAnInFlightStrokeNeverReordersTheSharedBase() {
        val base=library(NoteDocument(strokes=listOf(ink("In flight")),undo=emptyList()))
        val current=edit(base,text="Still writing",time=3)
        val remote=base.copy(books=base.books.map { it.copy(modified=4,notebook=Notebook(listOf(
            NoteDocument(strokes=listOf(ink("Received before"),ink("In flight")),undo=emptyList())))) })
        val merged=reconcileCloudLibrary(current,remote,base)
        assertEquals(listOf("Received before","In flight","Still writing"),words(merged))
        assertEquals(1,merged.books.size)
        val nextRemote=edit(remote,text="Next incoming",time=5)
        val nextLocal=edit(merged,text="Next local",time=6)
        val next=reconcileCloudLibrary(nextLocal,nextRemote,remote)
        assertEquals(1,next.books.size)
        assertEquals(setOf("Received before","In flight","Still writing","Next incoming","Next local"),words(next).toSet())
    }
    @Test fun concurrentBatchesPreserveTheOrderOfEachDevicesOwnStrokes() {
        val base=library(NoteDocument())
        val local=(0..5).fold(base) { state,i -> edit(state,text="A $i",time=i+2L) }
        val remote=(0..5).fold(base) { state,i -> edit(state,text="B $i",time=i+20L) }
        val merged=reconcileCloudLibrary(local,remote,base)
        assertEquals((0..5).map { "A $it" },words(merged).filter { it.startsWith("A ") })
        assertEquals((0..5).map { "B $it" },words(merged).filter { it.startsWith("B ") })
        assertEquals(words(merged),words(reconcileCloudLibrary(remote,local,base)))
        assertEquals(1,merged.books.size)
    }
    @Test fun repeatedNetworkResponsesDuringContinuousWritingDoNotCreateFalseConflicts() {
        var server=library(NoteDocument())
        var a=server;var b=server;var baselineA=server;var baselineB=server
        repeat(12) { round ->
            a=edit(a,text="A $round",time=round+2L)
            b=edit(b,text="B $round",time=round+20L)
            val snapshot=a
            val published=reconcileCloudLibrary(snapshot,server,baselineA)
            // Another local stroke finishes while the response is in flight.
            a=edit(a,text="A extra $round",time=round+100L)
            a=reconcileCloudLibrary(a,server,baselineA)
            a=reconcileCloudLibrary(a,published,snapshot)
            server=published;baselineA=published
            val snapshotB=b
            val publishedB=reconcileCloudLibrary(snapshotB,server,baselineB)
            b=reconcileCloudLibrary(b,server,baselineB)
            b=reconcileCloudLibrary(b,publishedB,snapshotB)
            server=publishedB;baselineB=publishedB
            assertEquals("Device A round $round",1,a.books.size)
            assertEquals("Device B round $round",1,b.books.size)
            assertEquals("Server round $round",1,server.books.size)
        }
        a=reconcileCloudLibrary(a,server,baselineA)
        assertEquals(36,words(a).size)
    }
    @Test fun independentPageEditsAndNotebookMetadataMerge() {
        val base=library(NoteDocument(),NoteDocument())
        val a=edit(base,0,"Page one").let { it.copy(books=it.books.map { b -> b.copy(name="Renamed") }) }
        val b=edit(base,1,"Page two").let { it.copy(books=it.books.map { b -> b.copy(favorite=true) }) }
        val merged=reconcileCloudLibrary(a,b,base)
        assertEquals(listOf("Page one"),words(merged,0));assertEquals(listOf("Page two"),words(merged,1))
        assertEquals("Renamed",merged.selected!!.name);assertTrue(merged.selected!!.favorite)
        assertEquals(1,merged.books.size)
    }
    @Test fun remoteErasingAndLocalNewInkMergeWithoutRecoveringDeletedInk() {
        val base=library(NoteDocument().add(ink("Original")))
        val a=edit(base,text="New writing")
        val b=base.copy(books=base.books.map { it.copy(modified=3,notebook=Notebook(listOf(it.notebook.page.erase(setOf(0))))) })
        val merged=reconcileCloudLibrary(a,b,base)
        assertEquals(1,merged.books.size)
        assertEquals(listOf("New writing"), words(merged))
        assertTrue(merged.selected!!.notebook.page.undoLast().strokes.isEmpty())
        assertEquals(merged,reconcileCloudLibrary(merged,b,base))
    }
    @Test fun aRemoteUpdateWithUnchangedLocalContentDoesNotCreateConflictCopies() {
        val base=library(NoteDocument().add(ink("Original")))
        val incoming=edit(base,text="New",time=3)
        val local=base.copy(books=base.books.map { it.copy(notebook=it.notebook.copy(pages=it.notebook.pages.map { p -> p.copy(color=12,width=9f) })) })
        val merged=reconcileCloudLibrary(local,incoming,base)
        assertEquals(1,merged.books.size);assertEquals(listOf("Original","New"),words(merged))
        assertEquals(9f,merged.selected!!.notebook.page.width)
    }
    @Test fun deletionRecordsPreventResurrectionAndKeepAnUnpublishedEditSeparately() {
        val base=library(NoteDocument());val a=edit(base,text="Offline")
        val deleted=NotebookLibrary(deletedBookIds=setOf("shared"))
        assertTrue(reconcileCloudLibrary(base,deleted,base).books.isEmpty())
        assertTrue(reconcileCloudLibrary(a,deleted,null).books.isEmpty())
        val merged=reconcileCloudLibrary(a,deleted,base)
        assertTrue("shared" in merged.deletedBookIds);assertTrue(merged.books.none { it.id=="shared" })
        val kept=merged.books.single()
        assertEquals("Shared notebook (recovered)",kept.name);assertEquals(listOf("Offline"),words(merged))
        // Both devices derive the same copy, and it is created once.
        assertEquals(merged.books,reconcileCloudLibrary(deleted,a,base).books)
        assertEquals(merged,reconcileCloudLibrary(merged,deleted,base))
    }
    @Test fun addingPagesConcurrentlyKeepsInkOnTheOriginalPage() {
        val base=library(NoteDocument().add(ink("Original")));val a=edit(base,text="On original page")
        val b=base.copy(books=base.books.map { it.copy(modified=4,notebook=it.notebook.insertPage(0)) })
        val merged = reconcileCloudLibrary(a,b,base)
        assertEquals(1, merged.books.size)
        assertEquals(emptyList<String>(), words(merged, 0))
        assertEquals(listOf("Original", "On original page"), words(merged, 1))
    }

    @Test fun deletingOnePageAndWritingOnAnotherKeepsBothChanges() {
        val base = library(NoteDocument().add(ink("Delete")), NoteDocument().add(ink("Keep")))
        val local = edit(base, 1, "New")
        val remote = base.copy(books = base.books.map { it.copy(modified = 3, notebook = it.notebook.deletePages(setOf(0))) })
        val merged = reconcileCloudLibrary(local, remote, base)
        assertEquals(1, merged.books.size)
        assertEquals(1, merged.selected!!.notebook.pages.size)
        assertEquals(listOf("Keep", "New"), words(merged))
    }

    @Test fun undoAndRedoOfLocalEditsKeepInterleavedRemoteInk() {
        val original = NoteDocument().add(ink("First")).add(ink("Second"))
        val local = original.erase(setOf(0)).add(ink("Local")).undoLast()
        val peerInk = ink("Peer")
        val merged = NoteDocument(strokes = listOf(peerInk) + local.strokes, undo = emptyList()).withLocalInkHistory(local)
        assertEquals(listOf(peerInk, ink("Second"), ink("Local")), merged.redoLast().strokes)
        assertEquals(listOf(peerInk, ink("First"), ink("Second")), merged.undoLast().strokes)
        assertEquals(merged.strokes, merged.undoLast().redoLast().strokes)
    }
    @Test fun theLastServerBaselineSurvivesAnAppRestartWithoutTokens() {
        val base=library(NoteDocument().add(ink("Original")))
        val checkpoint=CloudSyncResult(CloudFile("server-file",17),base)
        val output=java.io.ByteArrayOutputStream().also { CloudBaselineCodec.write(checkpoint,it) }
        val restored=CloudBaselineCodec.read(output.toByteArray().inputStream())
        assertEquals(checkpoint.file,restored.file)
        assertEquals(words(base),words(restored.library))
        val a=edit(base,text="Offline A");val b=edit(base,text="Offline B")
        assertEquals(setOf("Original","Offline A","Offline B"),words(reconcileCloudLibrary(a,b,restored.library)).toSet())
    }
    @Test fun tombstonedConflictCopiesAreNotCreatedAgain() {
        val base=library(NoteDocument().add(ink("Original")))
        val a=edit(base,text="Offline").let { it.copy(books=it.books.map { b -> b.copy(name="Local name") }) }
        val b=base.copy(books=base.books.map { it.copy(name="Other name",modified=4,notebook=Notebook()) })
        val merged=reconcileCloudLibrary(a,b,base)
        val recovery=merged.books.first { it.id != "shared" }
        val deleted=merged.copy(books=merged.books.filter { it.id != recovery.id },deletedBookIds=setOf(recovery.id))
        assertEquals(1,reconcileCloudLibrary(deleted,a,base).books.size)
    }
    @Test fun cloudPayloadLeavesUndoAndRedoOnTheDevice() {
        val local=library(NoteDocument().add(ink("Deleted draft")).add(ink("Keep"))).let { value ->
            value.copy(books=value.books.map { it.copy(notebook=Notebook(listOf(it.notebook.page.erase(setOf(0))))) })
        }
        val before=local.selected!!.notebook.page.undo
        val received=NotebookLibraryCodec.read(cloudLibraryBytes(local).inputStream())
        assertEquals(listOf("Keep"),words(received))
        assertTrue(received.selected!!.notebook.page.undo.isEmpty())
        assertEquals(before,local.selected!!.notebook.page.undo)
    }
}
