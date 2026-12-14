package com.opennote.app

import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class NotebookVersionsTest {
    private fun <T> temporary(work: (File) -> T): T {
        val root = Files.createTempDirectory("incremental-recovery").toFile()
        try { return work(root) } finally { root.deleteRecursively() }
    }
    private fun page(label: String) = NoteDocument(heading = PageHeading(label, 1))
    private fun image(value: Char, size: Int = 200_000) = NoteDocument(strokes = listOf(
        Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f, InkTool.IMAGE, image = value.toString().repeat(size))), undo = emptyList())
    private fun objects(root: File) = File(root, "pages").listFiles()?.filter { it.extension == "onote" }.orEmpty()
    private fun bytes(root: File) = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    private fun rejects(work: () -> Unit) {
        try { work(); fail("Expected a rejected recovery operation") } catch (_: IllegalArgumentException) {}
    }
    private fun legacy(root: File, book: String, notebook: Notebook, now: Long): File {
        root.mkdirs()
        val prefix = MessageDigest.getInstance("SHA-256").digest(book.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(root, "$prefix-$now-${UUID.randomUUID()}.onbk").also { file ->
            file.outputStream().use { NotebookCodec.write(notebook, it) }
        }
    }

    @Test fun editsWriteOnlyChangedPagesAndReorderingPreservesContentHistoryAndSelection() = temporary { root ->
        val store = NotebookVersions(root)
        val ink = Ink(listOf(InkPoint(.2f, .3f)), 0, 2f)
        val first = Notebook(listOf(page("A"), page("B").add(ink).undoLast(), page("C")), 1)
        val initial = store.create("book", first, 1)
        assertEquals(3, store.lastPagesWritten)
        val edited = first.copy(pages = first.pages.toMutableList().also { it[2] = it[2].copy(bookmarked = true) })
        val next = store.create("book", edited, 2)
        assertEquals(1, store.lastPagesWritten)
        val reordered = Notebook(listOf(edited.pages[2], edited.pages[0], edited.pages[1], edited.pages[0]), 2)
        val final = store.create("book", reordered, 3)
        assertEquals(0, store.lastPagesWritten)
        assertEquals(4, objects(root).size)
        assertEquals(first, store.read("book", initial.fileName))
        assertEquals(edited, store.read("book", next.fileName))
        assertEquals(reordered, store.read("book", final.fileName))
        assertFalse(store.read("book", initial.fileName).pages[1].redo.isEmpty())
        val smaller = Notebook(listOf(edited.pages[0]))
        val deleted = store.create("book", smaller, 4)
        assertEquals(0, store.lastPagesWritten)
        assertEquals(smaller, store.read("book", deleted.fileName))
        assertEquals(first, store.read("book", initial.fileName))
    }

    @Test fun immutableSavedFilesAvoidRehashingUnchangedPagesAfterRestart() = temporary { root ->
        val library = LibraryStore(File(root, "library"))
        val recovery = File(root, "recovery")
        val source = NotebookLibrary(listOf(NamedNotebook("book", "Book",
            Notebook(listOf(page("A"), page("B"), page("C"))))), "book")
        val first = library.write(source, pinSnapshot = true)
        val initial = NotebookVersions(recovery).create("book", first.selected!!.notebook, 1)
        val changed = source.update(source.selected!!.notebook.copy(pages = listOf(page("A"), page("Changed"), page("C"))))
        // Preserve immutable page identities in the ordinary save, as an editor does.
        val edited = source.update(source.selected!!.notebook.copy(pages = listOf(
            source.selected!!.notebook.pages[0], changed.selected!!.notebook.pages[1], source.selected!!.notebook.pages[2])))
        val second = library.write(edited, pinSnapshot = true)
        val restarted = NotebookVersions(recovery)
        val point = restarted.create("book", second.selected!!.notebook, 2)
        assertEquals(1, restarted.lastPagesHashed)
        assertEquals(1, restarted.lastPagesWritten)
        assertEquals(4, objects(recovery).size)
        assertEquals(source.selected!!.notebook, restarted.read("book", initial.fileName))
        assertEquals(edited.selected!!.notebook, restarted.read("book", point.fileName))
        restarted.create("book", second.selected!!.notebook, 3)
        assertEquals(0, restarted.lastPagesHashed)
        assertEquals(0, restarted.lastPagesWritten)
    }

    @Test fun equalPageCopiesAndDifferentNotebooksShareOneObject() = temporary { root ->
        val store = NotebookVersions(root)
        val original = image('A')
        val first = store.create("a", Notebook(List(4) { original.copy() }), 1)
        val before = bytes(root)
        val second = NotebookVersions(root).create("b", Notebook(listOf(original.copy())), 2)
        assertEquals(1, objects(root).size)
        assertTrue(bytes(root) - before < 4096)
        assertEquals(Notebook(List(4) { original }), store.read("a", first.fileName))
        assertEquals(Notebook(listOf(original)), store.read("b", second.fileName))
    }

    @Test fun retentionKeepsTwentyIndependentPointsAndCollectsOnlyUnusedPages() = temporary { root ->
        val store = NotebookVersions(root)
        val shared = page("Shared")
        val points = (1L..24).map { time -> store.create("book", Notebook(listOf(shared, page("Version $time")), 1), time) }
        val retained = store.list("book")
        assertEquals((24L downTo 5).toList(), retained.map { it.created })
        assertEquals(21, objects(root).size)
        retained.forEach { point -> assertEquals(Notebook(listOf(shared, page("Version ${point.created}")), 1), store.read("book", point.fileName)) }
        rejects { store.read("book", points.first().fileName) }
    }

    @Test fun sharedQuotaCountsEachObjectOnceRatherThanEachPointContentSize() = temporary { root ->
        val store = NotebookVersions(root, 2L * 1024 * 1024)
        val shared = image('A', 1024 * 1024)
        repeat(24) { index -> store.create("book", Notebook(listOf(shared, page("Version $index"))), index.toLong()) }
        assertEquals(20, store.list("book").size)
        assertTrue(bytes(root) < 2L * 1024 * 1024)
        assertTrue(store.list("book").sumOf { it.bytes } > 20L * 1024 * 1024)
    }

    @Test fun quotaAcrossNotebooksRemovesExpiredObjectsWithoutBreakingSurvivorsOrReaders() = temporary { root ->
        val store = NotebookVersions(root, 450_000)
        val first = store.create("a", Notebook(listOf(image('A'))), 1)
        val loaded = store.read("a", first.fileName)
        val second = store.create("b", Notebook(listOf(image('B'))), 2)
        val third = store.create("c", Notebook(listOf(image('C'))), 3)
        assertTrue(store.list("a").isEmpty())
        assertEquals(2, objects(root).size)
        assertTrue(bytes(root) <= 450_000)
        assertEquals(Notebook(listOf(image('A'))), loaded)
        assertEquals(Notebook(listOf(image('B'))), store.read("b", second.fileName))
        assertEquals(Notebook(listOf(image('C'))), store.read("c", third.fileName))
    }

    @Test fun oversizedPointLeavesExistingPointsAndObjectsUntouched() = temporary { root ->
        val store = NotebookVersions(root, 150_000)
        val first = store.create("book", Notebook(listOf(page("Safe"))), 1)
        val before = root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(root).path to it.readBytes().toList() }
        rejects { store.create("book", Notebook(listOf(image('A', 100_000), image('B', 100_000))), 2) }
        assertEquals(before, root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(root).path to it.readBytes().toList() })
        assertEquals(listOf(first), store.list("book"))
        assertEquals(Notebook(listOf(page("Safe"))), store.read("book", first.fileName))
    }

    @Test fun invalidLaterPageDoesNotLeavePartialPointOrNewPageObjects() = temporary { root ->
        val store = NotebookVersions(root)
        val first = store.create("book", Notebook(listOf(page("Safe"))), 1)
        rejects { store.create("book", Notebook(listOf(page("New"), NoteDocument(width = 0f))), 2) }
        assertEquals(1, objects(root).size)
        assertEquals(listOf(first), store.list("book"))
        assertTrue(root.walkTopDown().none { it.extension == "tmp" })
        assertEquals(Notebook(listOf(page("Safe"))), store.read("book", first.fileName))
    }

    @Test fun existingFullNotebookRecoveryPointsRemainReadableAlongsideNewPoints() = temporary { root ->
        val original = Notebook(listOf(page("Old"), page("History").add(Ink(listOf(InkPoint(.2f, .3f)), 0, 2f))), 1)
        val old = legacy(root, "book", original, 1)
        val store = NotebookVersions(root)
        assertEquals(original, store.read("book", old.name))
        val next = store.create("book", original.withPage(page("New")), 2)
        assertEquals(2, store.list("book").size)
        assertEquals(original, store.read("book", old.name))
        assertEquals(original.withPage(page("New")), store.read("book", next.fileName))
        rejects { store.read("another", next.fileName) }
        rejects { store.read("book", "../${old.name}") }
        for (time in 3L..22L) store.create("book", original, time)
        assertEquals(20, store.list("book").size)
        assertFalse(old.exists())
        store.list("book").forEach { assertEquals(original, store.read("book", it.fileName)) }
    }

    @Test fun damagedSharedPagesAreRejectedEvenWhenTheirLengthHasNotChanged() = temporary { root ->
        val store = NotebookVersions(root)
        val point = store.create("book", Notebook(listOf(page("Valid"))), 1)
        val objectFile = objects(root).single()
        val data = objectFile.readBytes()
        // A valid but different note exercises the digest, rather than only the page decoder.
        val replacement = java.io.ByteArrayOutputStream().also { NoteCodec.write(page("Other"), it) }.toByteArray()
        assertEquals(data.size, replacement.size)
        objectFile.writeBytes(replacement)
        rejects { store.read("book", point.fileName) }
    }

    @Test fun malformedManifestCannotReferenceFilesOutsideTheObjectDirectory() = temporary { root ->
        val store = NotebookVersions(root)
        val point = store.create("book", Notebook(listOf(page("Safe"))), 1)
        DataOutputStream(File(root, point.fileName).outputStream()).use {
            it.writeInt(0x4F4E5250); it.writeInt(1); it.writeInt(1); it.writeInt(0)
            it.writeUTF("../outside"); it.writeLong(10); it.writeUTF("")
        }
        rejects { store.read("book", point.fileName) }
        val before = objects(root).map { it.name }
        rejects { store.create("book", Notebook(listOf(page("New"))), 2) }
        assertEquals(before, objects(root).map { it.name })
    }

    @Test fun aBackwardClockCannotImmediatelyPruneThePointJustCreated() = temporary { root ->
        val store = NotebookVersions(root, 250_000)
        store.create("book", Notebook(listOf(image('A'))), 10)
        val point = store.create("book", Notebook(listOf(image('B'))), 1)
        assertEquals(listOf(point), store.list("book"))
        assertEquals(Notebook(listOf(image('B'))), store.read("book", point.fileName))
    }
    @Test fun aSuccessfulPointCollectsOrphansLeftByAnInterruptedProcess() = temporary { root ->
        val pages = File(root, "pages").apply { mkdirs() }
        val orphan = File(pages, "${"a".repeat(64)}.onote").apply { writeBytes(byteArrayOf(1)) }
        val pendingPage = File(pages, "${UUID.randomUUID()}.tmp").apply { writeBytes(byteArrayOf(2)) }
        val old = legacy(root, "book", Notebook(listOf(page("Old"))), 1)
        val pendingPoint = File(root, "${old.name}.tmp").apply { writeBytes(byteArrayOf(3)) }
        val unrelated = File(root, "unrelated.txt").apply { writeText("Keep") }
        val store = NotebookVersions(root)
        val point = store.create("book", Notebook(listOf(page("New"))), 2)
        assertFalse(orphan.exists()); assertFalse(pendingPage.exists()); assertFalse(pendingPoint.exists())
        assertEquals("Keep", unrelated.readText())
        assertEquals(Notebook(listOf(page("Old"))), store.read("book", old.name))
        assertEquals(Notebook(listOf(page("New"))), store.read("book", point.fileName))
    }

}
