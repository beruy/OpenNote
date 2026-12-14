package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class TextWordEditingTest {
    private val size = PageSize(1000f, 1000f)
    private val box = Ink(objectPoints(0.1f, 0.1f, 0.6f, 0.4f), 0xFF123456.toInt(), 24f,
        InkTool.TEXT, text = "one two three", textStyle = TextStyleSpec(bold = true, font = TextFont.CAVEAT))
    private fun words(ink: Ink): TextWordLayout = TextWordLayout(textWordSpans(ink.text).mapIndexed { i, span ->
        LaidOutWord(span, listOf(TextBounds(i * 50f, 0f, i * 50f + 30f, 20f)))
    }, emptyList())
    private fun scratch(left: Float, right: Float): List<InkPoint> {
        val frame = requireNotNull(TextBoxFrame.of(box, size))
        return List(49) { i -> frame.normalized(InkPoint(if (i % 2 == 0) left else right, 8f + i * 0.1f)) }
    }

    @Test fun insertAtTheMiddleKeepsWordEdgesAndSingleSpaces() {
        assertEquals("one bright two three", insertWordsAt("one two three", "  bright  ", 4))
        assertEquals("new one two", insertWordsAt("one two", "new", 0))
        assertEquals("one two new", insertWordsAt("one two", "new", 99))
        assertEquals("one bright two", insertWordsAt("one two", "bright", 3))
    }
    @Test fun insertNeverSplitsUnicodeWordsOrSurrogatePairs() {
        val text = "😀 hücre"
        val inserted = insertWordsAt(text, "new", 1)
        assertTrue(inserted.contains("😀")); assertTrue(inserted.contains("hücre"))
        assertEquals("merhaba güzel dünya", insertWordsAt("merhaba dünya", "güzel", 8))
        assertEquals("cell, red blood", insertWordsAt("cell, blood", "red", 6))
    }
    @Test fun blankRecognitionLeavesTheExistingTextExactlyIntact() {
        assertEquals("one ", insertWordsAt("one ", "  ", 0))
        assertEquals("one\ntwo", appendWords("one\n", "two"))
        assertEquals("one two three", appendWords("one  two ", " three "))
    }
    @Test fun nearestBoundaryUsesTheWrittenLineAndVisualPositionIncludingRtl() {
        val layout = TextWordLayout(emptyList(), listOf(WordBoundary(0, 200f, 0f, 20f), WordBoundary(3, 170f, 0f, 20f),
            WordBoundary(4, 0f, 25f, 45f), WordBoundary(7, 30f, 25f, 45f)))
        assertEquals(3, layout.nearestBoundary(InkPoint(176f, 10f)))
        assertEquals(7, layout.nearestBoundary(InkPoint(29f, 30f)))
    }
    @Test fun writingInsideUsesLocalCoordinatesButWritingOutsideAppends() {
        val frame = requireNotNull(TextBoxFrame.of(box, size))
        val pen = Ink(listOf(frame.normalized(InkPoint(60f, 8f)), frame.normalized(InkPoint(80f, 12f))), 0, 3f)
        val anchor = requireNotNull(handwritingAnchor(box, listOf(pen), size))
        assertEquals(70f, anchor.x, 0.001f)
        assertNull(handwritingAnchor(box, listOf(pen.copy(points = listOf(InkPoint(0.9f, 0.9f)))), size))
    }
    @Test fun rotatedAndStretchedFramesRoundTripInPhysicalPageUnits() {
        val rotated = box.copy(points = listOf(InkPoint(0.5f, 0.1f), InkPoint(0.5f, 0.7f),
            InkPoint(0.2f, 0.8f), InkPoint(0.2f, 0.2f)))
        val frame = requireNotNull(TextBoxFrame.of(rotated, PageSize(1200f, 800f)))
        val local = InkPoint(120f, 60f)
        val restored = frame.local(frame.normalized(local))
        assertEquals(local.x, restored.x, 0.001f); assertEquals(local.y, restored.y, 0.001f)
    }
    @Test fun scratchRemovesOnlyTheCrossedWordAndPreservesStyleAndFrame() {
        val page = NoteDocument(pageSize = size).add(box)
        val changes = scribbleChanges(page, scratch(48f, 83f), 1f, ::words)
        assertTrue(changes.remove.isEmpty())
        val edited = changes.applyTo(page)
        assertEquals(box.copy(text = "one three"), edited.strokes.single())
        assertEquals(page.strokes, edited.undoLast().strokes)
        assertEquals(edited.strokes, edited.undoLast().redoLast().strokes)
    }
    @Test fun scratchAcrossEveryWordDeletesTheBoxAsOneUndoStep() {
        val page = NoteDocument(pageSize = size).add(box)
        val edited = scribbleChanges(page, scratch(-1f, 135f), 1f, ::words).applyTo(page)
        assertTrue(edited.strokes.isEmpty())
        assertEquals(page.undo.size + 1, edited.undo.size)
        assertEquals(page.strokes, edited.undoLast().strokes)
    }
    @Test fun wordsAndOrdinaryInkAreErasedInOneExchange() {
        val crossedInk = Ink(listOf(InkPoint(0.155f, 0.110f), InkPoint(0.175f, 0.111f)), 0, 3f)
        val page = NoteDocument(pageSize = size).add(box).add(crossedInk)
        val edit = scribbleChanges(page, scratch(48f, 83f), 1f, ::words)
        assertEquals(setOf(1), edit.remove)
        val next = edit.applyTo(page)
        assertEquals(listOf(box.copy(text = "one three")), next.strokes)
        assertEquals(page.undo.size + 1, next.undo.size)
        assertEquals(page.strokes, next.undoLast().strokes)
    }
    @Test fun lockedAndHiddenTextIsNeverScratchedOut() {
        val sticky = stickyNote(InkPoint(0.35f, 0.25f), size).foldedSticky(size)
        val page = NoteDocument(strokes = listOf(sticky, box, box.copy(locked = true)), pageSize = size)
        assertTrue(1 in hiddenByFoldedStickies(page.strokes))
        assertTrue(scribbleChanges(page, scratch(48f, 83f), 1f, ::words).isEmpty)
    }
    @Test fun aStrokeCrossesTheActualWordRectRatherThanItsBoundingArea() {
        val bounds = TextBounds(10f, 10f, 20f, 20f)
        assertFalse(bounds.crosses(InkPoint(0f, 15f), InkPoint(15f, 0f), 0f))
        assertTrue(bounds.crosses(InkPoint(0f, 15f), InkPoint(30f, 15f), 0f))
        assertFalse(bounds.crosses(InkPoint(0f, 5f), InkPoint(30f, 5f), 0f))
        assertTrue(bounds.crosses(InkPoint(0f, 9f), InkPoint(30f, 9f), 1f))
    }
    @Test fun wrappedWordIsRemovedWhenOneOfItsLineFragmentsIsCrossed() {
        val layout = TextWordLayout(listOf(LaidOutWord(WordSpan(0, 3), listOf(TextBounds(0f, 0f, 20f, 10f),
            TextBounds(0f, 20f, 10f, 30f)))), emptyList())
        val frame = requireNotNull(TextBoxFrame.of(box, size))
        val stroke = listOf(frame.normalized(InkPoint(0f, 25f)), frame.normalized(InkPoint(15f, 25f)))
        val changes = scribbleChanges(NoteDocument(strokes = listOf(box), pageSize = size), stroke, 0f) { layout }
        assertEquals("two three", changes.replace[0]?.text)
    }
    @Test fun removedWordsTidySpacesWithoutFlatteningParagraphs() {
        val text = "one  two\tthree\nfour"
        assertEquals("one three\nfour", removeTextWords(text, setOf(textWordSpans(text)[1])))
    }
    @Test fun editorStartsAreReservedWithOrWithoutTheSystemHandwritingMargin() {
        val bounds = TextBounds(100f, 200f, 400f, 300f)
        assertTrue(startsInTextEditor(InkPoint(150f, 250f), bounds))
        assertFalse(startsInTextEditor(InkPoint(95f, 180f), bounds))
        assertTrue(startsInTextEditor(InkPoint(95f, 180f), bounds, 10f, 40f))
        assertFalse(startsInTextEditor(InkPoint(80f, 180f), bounds, 10f, 40f))
        assertFalse(startsInTextEditor(InkPoint(150f, 250f), null))
    }
}
