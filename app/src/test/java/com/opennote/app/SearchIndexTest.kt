package com.opennote.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchIndexTest {
    @Test fun damagedEntryDoesNotHideLaterPages() {
        val file = File.createTempFile("index-damaged", ".txt")
        try {
            file.writeText("OpenNoteSearchIndex:2\nfirst\tZmlyc3Q=\nbroken\t%%%\nlast\tbGFzdA==")
            val index = SearchIndex(file).apply { load() }
            assertEquals("first", index["first"])
            assertNull(index["broken"])
            assertEquals("last", index["last"])
        } finally { file.delete() }
    }

    @Test fun specialCharactersSurviveSaveAndLegacyFilesStillLoad() {
        val file = File.createTempFile("index-encoding", ".txt")
        try {
            file.writeText("legacy\tfirst\\nsecond")
            val index = SearchIndex(file).apply { load() }
            assertEquals("first\nsecond", index["legacy"])
            val value = "literal \\n and \\t\tactual tab\nTürkçe 日本語\r\n"
            index["new"] = value
            index.save()
            val reloaded = SearchIndex(file).apply { load() }
            assertEquals(value, reloaded["new"])
            assertEquals("first\nsecond", reloaded["legacy"])
        } finally { file.delete() }
    }

    private fun stroke(x: Float, y: Float, h: Float = 0.02f) = Ink(listOf(InkPoint(x, y), InkPoint(x + 0.02f, y + h)), 0, 3f)

    @Test fun handwritingIsReadLineByLine() {
        val page = NoteDocument()
            .add(stroke(0.1f, 0.30f)).add(stroke(0.2f, 0.305f))   // first line
            .add(stroke(0.1f, 0.40f)).add(stroke(0.2f, 0.398f))   // second line
        val lines = handwritingLines(page)
        assertEquals(2, lines.size)
        assertEquals(listOf(page.strokes[0], page.strokes[1]), lines[0])
    }

    @Test fun theFingerprintChangesOnlyWhenWritingChanges() {
        val page = NoteDocument().add(stroke(0.1f, 0.3f))
        val withText = page.add(Ink(objectPoints(0.5f, 0.5f, 0.7f, 0.6f), 0, 20f, InkTool.TEXT, text = "typed"))
        assertEquals(pageFingerprint(page), pageFingerprint(withText))
        assertNotEquals(pageFingerprint(page), pageFingerprint(page.add(stroke(0.3f, 0.3f))))
        assertNull(pageFingerprint(NoteDocument()))
    }

    @Test fun readWordsAreFoundAndSaved() {
        val file = File.createTempFile("index", ".txt").apply { deleteOnExit() }
        val page = NoteDocument().add(stroke(0.1f, 0.3f))
        val index = SearchIndex(file)
        index[pageFingerprint(page)!!] = "Red blood cell\nis called RBC"
        index.save()
        val again = SearchIndex(file).apply { load() }
        assertEquals("Red blood cell\nis called RBC", again.textOf(page))
        val results = Notebook(listOf(page)).searchText("rbc") { again.textOf(it) }
        assertEquals(1, results.size)
        assertTrue(results.single().excerpt.startsWith("✍"))
    }
    @Test fun failedSaveCanBeRetriedWithoutLosingPendingWords() {
        val directory = java.nio.file.Files.createTempDirectory("search-index-test").toFile()
        try {
            val target = File(directory, "index.txt").apply { mkdir() }
            val blocker = File(target, "blocker").apply { writeText("occupied") }
            val index = SearchIndex(target)
            index["page"] = "Pending words"
            assertTrue(runCatching { index.save() }.isFailure)
            blocker.delete()
            target.delete()
            index.save()
            assertEquals("Pending words", SearchIndex(target).apply { load() }["page"])
            index["page"] = "Updated words"
            index.save()
            assertEquals("Updated words", SearchIndex(target).apply { load() }["page"])
        } finally {
            directory.deleteRecursively()
        }
    }
}
