package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class BeginnerGuideTest {
    private val size = PageSize()
    private val note = stickyNote(InkPoint(.5f, .4f), size)
    private fun pen(vararg xy: Pair<Float, Float>) = Ink(xy.map { InkPoint(it.first, it.second) }, 0xff000000.toInt(), 3f)

    @Test fun stickyWritingIsNeverEligibleForTextConversion() {
        val inside = pen(.45f to .38f, .55f to .42f)
        val outside = pen(.1f to .8f, .2f to .85f)
        val strokes = listOf(note, inside, outside)
        assertEquals(setOf(1), stickyHandwriting(strokes))
        assertEquals(listOf(2), handwritingForTextConversion(strokes, setOf(0, 1, 2)))
        assertTrue(handwritingForTextConversion(strokes, setOf(0, 1)).isEmpty())
        assertEquals(setOf(1), stickyHandwriting(listOf(note.foldedSticky(size), inside, outside)))
    }
    @Test fun crossingOrPartlyOverlappingPenStrokesAreAlsoProtected() {
        val crossing = pen(.1f to .4f, .9f to .4f)
        val partial = pen(.5f to .4f, .95f to .6f)
        assertEquals(setOf(1, 2), stickyHandwriting(listOf(note, crossing, partial)))
        assertTrue(stickyHandwriting(listOf(crossing, note)).isEmpty()) // Ink beneath the paper is separate.
    }
    @Test fun handwritingSurvivesStickyMovementFoldingAndSavingAsPenInk() {
        val inside = pen(.45f to .38f, .55f to .42f)
        val page = NoteDocument(strokes = listOf(note.foldedSticky(size), inside))
            .transform(setOf(0, 1), -.05f, .03f, 1f)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(page, it) }.toByteArray()
        val loaded = NoteCodec.read(ByteArrayInputStream(bytes))
        assertEquals(InkTool.PEN, loaded.strokes[1].tool)
        assertEquals("", loaded.strokes[1].text)
        assertEquals(setOf(1), stickyHandwriting(loaded.strokes))
        assertEquals(setOf(1), hiddenByFoldedStickies(loaded.strokes))
    }
    @Test fun tapeToggleIsUndoableAndPreservesUnderlyingWriting() {
        val writing = pen(.2f to .5f, .8f to .5f)
        val tape = studyTape(writing.points, 0x44ffff00, 40f)
        assertEquals(255, tape.color ushr 24)
        val page = NoteDocument(strokes = listOf(writing, tape))
        val revealed = page.replace(mapOf(1 to tape.toggledStudyTape()))
        assertTrue(revealed.strokes[1].studyTapeRevealed)
        assertEquals(writing, revealed.strokes[0])
        assertEquals(page.strokes, revealed.undoLast().strokes)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(revealed, it) }.toByteArray()
        assertTrue(NoteCodec.read(ByteArrayInputStream(bytes)).strokes[1].studyTapeRevealed)
        assertEquals(tape, tape.toggledStudyTape().toggledStudyTape())
        assertEquals(tape.copy(locked = true), tape.copy(locked = true).toggledStudyTape())
    }
}
