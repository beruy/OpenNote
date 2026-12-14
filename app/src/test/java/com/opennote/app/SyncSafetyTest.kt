package com.opennote.app

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class SyncSafetyTest {
    private fun stroke(vararg xy: Float) = Ink(xy.toList().chunked(2).map { (x, y) -> InkPoint(x, y) }, 0xFF18243B.toInt(), 3f)
    private val original = stroke(.1f, .1f, .2f, .2f, .3f, .25f)
    private fun Ink.moved(dx: Float) = copy(points = points.map { it.copy(x = it.x + dx, y = it.y + dx / 2) })
    private fun library(vararg strokes: Ink, time: Long = 1) = NotebookLibrary(listOf(NamedNotebook("n", "Note",
        Notebook(listOf(NoteDocument(strokes = strokes.toList(), undo = emptyList()))), modified = time)), "n")
    private fun strokes(library: NotebookLibrary) = library.books.single().notebook.page.strokes

    @Test fun movingTheSamePenStrokeOnBothTabletsKeepsBothVersionsInsteadOfDrawingItTwice() {
        val base = library(original)
        val a = library(original.moved(.1f), time = 2);val b = library(original.moved(.2f), time = 3)
        for ((local, remote) in listOf(a to b, b to a)) {
            val merged = reconcileCloudLibrary(local, remote, base)
            assertEquals(2, merged.books.size)
            assertTrue(merged.books.all { it.notebook.page.strokes.size == 1 })
        }
        fun shape(library: NotebookLibrary) = library.books.map { it.id to it.notebook.page.strokes }.toSet()
        assertEquals(shape(reconcileCloudLibrary(a, b, base)), shape(reconcileCloudLibrary(b, a, base)))
    }

    @Test fun erasingAStrokeTheOtherTabletMovedIsAConflictNotASilentResurrection() {
        val base = library(original)
        val erased = library(time = 2);val moved = library(original.moved(.1f), time = 3)
        assertEquals(2, reconcileCloudLibrary(erased, moved, base).books.size)
        assertEquals(2, reconcileCloudLibrary(moved, erased, base).books.size)
    }

    @Test fun aMoveOnOneTabletAndNewInkOnTheOtherStillMerge() {
        val base = library(original)
        val added = stroke(.6f, .6f, .7f, .7f)
        val merged = reconcileCloudLibrary(library(original.moved(.1f), time = 2), library(original, added, time = 3), base)
        assertEquals(1, merged.books.size)
        assertEquals(setOf(original.moved(.1f), added), strokes(merged).toSet())
        assertEquals(2, strokes(merged).size)
    }

    @Test fun erasingOnBothTabletsAndWritingSomethingNewIsNotAConflict() {
        val base = library(original)
        val p = stroke(.5f, .5f, .6f, .6f);val q = stroke(.7f, .1f, .8f, .2f)
        val merged = reconcileCloudLibrary(library(p, time = 2), library(q, time = 3), base)
        assertEquals(1, merged.books.size)
        assertEquals(setOf(p, q), strokes(merged).toSet())
    }

    @Test fun anUnchangedNotebookDeletedElsewhereIsNotKept() {
        val base = library(original)
        val deleted = NotebookLibrary(deletedBookIds = setOf("n"))
        assertTrue(reconcileCloudLibrary(base, deleted, base).books.isEmpty())
        assertTrue(reconcileCloudLibrary(deleted, base, base).books.isEmpty())
    }

    @Test fun restoringFromTheTrashWhileTheOtherTabletDeletesKeepsTheNotebook() {
        val trashed = library(original).let { it.copy(books = it.books.map { book -> book.copy(trashed = true) }) }
        val restored = library(original, time = 5)
        val deleted = NotebookLibrary(deletedBookIds = setOf("n"))
        val merged = reconcileCloudLibrary(restored, deleted, trashed)
        val kept = merged.books.single()
        assertNotEquals("n", kept.id);assertFalse(kept.trashed)
        assertEquals("Note (recovered)", kept.name);assertEquals(listOf(original), kept.notebook.page.strokes)
        assertTrue("n" in merged.deletedBookIds)
    }

    @Test fun staleUnpublishedUploadsAreNotReusedAfterTwoDays() {
        val directory = Files.createTempDirectory("journal-age").toFile()
        try {
            val hash = "a".repeat(64)
            val cache = CloudChunkCache(directory).apply { scope("library");remember(hash, false, "object-1");persistUploads() }
            val now = System.currentTimeMillis()
            cache.expireJournal(now)
            assertEquals("object-1", cache.uploadedPages[hash])
            val reopened = CloudChunkCache(directory).apply { scope("library") }
            assertEquals("object-1", reopened.uploadedPages[hash])
            reopened.expireJournal(now + CloudChunkCache.JOURNAL_MAX_AGE_MS + 60_000)
            assertTrue(reopened.uploadedPages.isEmpty())
            assertTrue(CloudChunkCache(directory).apply { scope("library") }.uploadedPages.isEmpty())
            assertTrue(CloudChunkCache.JOURNAL_MAX_AGE_MS < CLOUD_OBJECT_GRACE_MS)
        } finally { directory.deleteRecursively() }
    }
}
