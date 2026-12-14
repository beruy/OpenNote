package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.nio.file.Files

class LocalFeaturesTest {
    private val line = Ink(listOf(InkPoint(0.1f, 0.4f), InkPoint(0.9f, 0.4f)), 0xFF18243B.toInt(), 3f)
    private val corners = listOf(InkPoint(0.1f, 0.1f), InkPoint(0.8f, 0.1f), InkPoint(0.8f, 0.5f), InkPoint(0.1f, 0.5f))
    private fun reload(note: NoteDocument): NoteDocument = ByteArrayOutputStream().let { out ->
        NoteCodec.write(note, out); NoteCodec.read(out.toByteArray().inputStream())
    }
    @Test fun textAndImageHistoryAndBookmarkSurviveReload() {
        val text = Ink(corners, 123, 28f, InkTool.TEXT, text = "Turkish: \u0131\u015f\u011f\u00fc\u00f6\u00e7\nsecond line")
        val image = Ink(corners, 0, 1f, InkTool.IMAGE, image = "cG5n", locked = true, isBackground = true)
        val note = NoteDocument(bookmarked = true).add(image).add(text).undoLast()
        assertEquals(note, reload(note))
        assertEquals(text, reload(note).redoLast().strokes.last())
    }
    @Test fun repeatedImagePayloadIsWrittenOnce() {
        val payload = "a".repeat(100000)
        val ink = Ink(corners, 0, 1f, InkTool.IMAGE, image = payload)
        val note = NoteDocument().add(ink).transform(setOf(0), 0.01f, 0.01f, 1f)
        val out = ByteArrayOutputStream(); NoteCodec.write(note, out)
        assertTrue(out.size() < 102000)
        assertEquals(note, reload(note))
    }
    @Test fun oversizeTextIsRejectedBeforeWrite() {
        assertThrows(IllegalArgumentException::class.java) {
            reload(NoteDocument().add(Ink(corners, 0, 20f, InkTool.TEXT, text = "x".repeat(16001))))
        }
    }
    @Test fun legacyVersionSixPageStillLoads() {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(0x4F4E4F54); writeInt(6); writeInt(123); writeFloat(3f)
            writeInt(DEFAULT_HIGHLIGHTER_COLOR); writeByte(0)
            writeInt(0); writeInt(0); writeInt(0)
        }
        val restored = NoteCodec.read(out.toByteArray().inputStream())
        assertEquals(123, restored.color); assertFalse(restored.bookmarked)
    }
    @Test fun metadataPersistsThroughBothStores() {
        val library = NotebookLibrary().addFolder("School").create("Math", "math")
            .metadata("math") { it.copy(folder = "School", favorite = true, trashed = true, tags = "algebra, exam", modified = 1000) }
        val out = ByteArrayOutputStream(); NotebookLibraryCodec.write(library, out)
        assertEquals(library, NotebookLibraryCodec.read(out.toByteArray().inputStream()))
        val dir = Files.createTempDirectory("opennote-metadata").toFile()
        try { LibraryStore(dir).write(library); assertEquals(library, LibraryStore(dir).read()) }
        finally { dir.deleteRecursively() }
    }
    @Test fun legacyLibraryBackupRemainsReadable() {
        val notebook = ByteArrayOutputStream().also { NotebookCodec.write(Notebook(), it) }.toByteArray()
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(0x4F4E4C42); writeInt(1); writeInt(1); writeUTF("old")
            writeUTF("old"); writeUTF("Old notebook"); writeInt(notebook.size); write(notebook)
        }
        val restored = NotebookLibraryCodec.read(out.toByteArray().inputStream())
        assertEquals("old", restored.selectedId); assertTrue(restored.folders.isEmpty())
        assertFalse(restored.selected!!.trashed)
    }
    @Test fun restoreMergePreservesExistingAndAllocatesNewIdentities() {
        val current = NotebookLibrary().create("Existing", "same")
        val backup = NotebookLibrary().create("Recovered", "same")
        val merged = current.merge(backup)
        assertEquals(2, merged.books.size); assertEquals(current.selected, merged.selected)
        assertNotEquals("same", merged.books.last().id)
        assertEquals("Recovered", merged.books.last().name)
    }
    @Test fun removingFolderKeepsNotebookAndInk() {
        val library = NotebookLibrary().addFolder("Course").create("Notes", "n")
            .update(Notebook(listOf(NoteDocument().add(line)))).metadata("n") { it.copy(folder = "Course") }
        val removed = library.removeFolder("Course")
        assertEquals(library.selected!!.notebook, removed.selected!!.notebook)
        assertEquals("", removed.selected!!.folder); assertTrue(removed.folders.isEmpty())
    }
    @Test fun trashAndRestorePreserveAllContent() {
        val library = NotebookLibrary().create("Notes", "n").update(Notebook(listOf(NoteDocument().add(line))))
        assertEquals(library, library.metadata("n") { it.copy(trashed = true) }.metadata("n") { it.copy(trashed = false) })
    }
    @Test fun partialEraserSplitsStrokeAndSingleUndoRestoresIt() {
        val fragments = line.eraseSegment(InkPoint(500f, 500f), InkPoint(500f, 650f), 20f)
        assertEquals(2, fragments.size)
        assertTrue(fragments.first().points.last().x < 0.5f)
        assertTrue(fragments.last().points.first().x > 0.5f)
        val original = NoteDocument().add(line)
        val edited = original.replaceFragments(mapOf(0 to fragments))
        assertEquals(original.strokes, edited.undoLast().strokes)
        assertEquals(edited, reload(edited))
    }
    @Test fun multipleFragmentReplacementsPreserveLayerIndices() {
        val a = line.copy(color = 1); val b = line.copy(color = 2); val c = line.copy(color = 3)
        val note = NoteDocument().addAll(listOf(a, b, c))
        val edited = note.replaceFragments(mapOf(0 to emptyList(), 2 to listOf(c, c)))
        assertEquals(listOf(b,c,c), edited.strokes); assertEquals(note.strokes, edited.undoLast().strokes)
    }
    @Test fun lockedPdfBackgroundCannotBeErasedOrLassoSelected() {
        val background = Ink(corners, 0, 1f, InkTool.IMAGE, image = "cG5n", locked = true, isBackground = true)
        assertFalse(background.hitByEraser(InkPoint(200f,200f), InkPoint(400f,400f), PAGE_WIDTH, PAGE_HEIGHT, 50f))
        assertTrue(selectByLasso(listOf(background), listOf(InkPoint(0f,0f),InkPoint(1f,0f),InkPoint(1f,1f),InkPoint(0f,1f))).isEmpty())
    }
    @Test fun textHitTestIncludesInteriorAndResizePreservesPayload() {
        val text = Ink(corners, 0, 28f, InkTool.TEXT, text = "Hello")
        assertTrue(text.hitByEraser(InkPoint(400f,300f), InkPoint(400f,300f), PAGE_WIDTH, PAGE_HEIGHT, 1f))
        val scaled = text.transformed(selectionBounds(listOf(text), setOf(0))!!, 0.5f, 0f, 0f)
        assertEquals("Hello", scaled.text); assertEquals(14f, scaled.width)
    }
    @Test fun layerOrderingIsUndoableAndLeavesPdfBehindObjects() {
        val background = Ink(corners, 0, 1f, InkTool.IMAGE, image = "cG5n", locked = true, isBackground = true)
        val a = line.copy(color = 1); val b = line.copy(color = 2)
        val original = NoteDocument().addAll(listOf(background, a, b))
        val moved = original.arrange(setOf(2), false)
        assertEquals(listOf(background,b,a), moved.strokes)
        assertEquals(original.strokes, moved.undoLast().strokes)
    }
}
