package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class LowLatencyInkTest {
    @Test fun optionalImmediateDispatchNeverCapturesOtherToolsOrFingerInput() {
        for (tool in EditorTool.entries) {
            assertFalse(shouldRequestImmediateInk(28, true, true, tool, true))
            assertFalse(shouldRequestImmediateInk(35, false, true, tool, true))
            assertFalse(shouldRequestImmediateInk(35, true, false, tool, true))
            assertFalse(shouldRequestImmediateInk(35, true, true, tool, false))
            assertEquals(tool in setOf(EditorTool.PEN, EditorTool.HIGHLIGHTER), shouldRequestImmediateInk(29, true, true, tool, true))
        }
    }

    @Test fun pageCacheInvalidatesOnContentPaperViewportAndSizeButNotUndoMetadata() {
        val page = NoteDocument().add(Ink(listOf(InkPoint(0.2f, 0.2f)), 0, 4f))
        val view = PageViewport(800f, 1200f)
        fun key(p: NoteDocument = page, v: PageViewport = view) = CommittedPageKey(p.strokes, p.template, p.paperStyle, v, 800, 1200)
        val first = key()
        assertTrue(first.matches(key(page.copy(color = 123, width = 12f, undo = emptyList()))))
        assertFalse(first.matches(key(page.add(Ink(listOf(InkPoint(0.4f, 0.4f)), 0, 4f)))))
        assertFalse(first.matches(key(page.copy(paperStyle = PaperStyle(123)))))
        assertFalse(first.matches(key(page.copy(template = PageTemplate.GRID))))
        assertFalse(first.matches(key(v = view.copy(zoom = 2f))))
        assertFalse(first.matches(key(v = view.copy(panX = 12f))))
        assertFalse(first.matches(first.copy(width = 900)))
        assertFalse(first.matches(key(v = view.copy(pageSize = PageSize(500f, 700f)))))
    }

    @Test fun appendCacheCannotReuseErasedMovedOrReorderedContent() {
        val a = Ink(listOf(InkPoint(0.2f, 0.2f)), 0, 4f)
        val b = a.copy(points = listOf(InkPoint(0.4f, 0.4f)))
        val key = CommittedPageKey(listOf(a), PageTemplate.GRID, PaperStyle(), PageViewport(800f, 1200f), 800, 1200)
        assertTrue(key.canAppend(key.copy(strokes = listOf(a, b))))
        assertTrue(key.canAppend(key.copy(strokes = listOf(a, b.copy(tool = InkTool.HIGHLIGHTER)))))
        assertFalse(key.canAppend(key.copy(strokes = listOf(a.copy(color = 123), b))))
        assertFalse(key.canAppend(key.copy(strokes = listOf(b, a))))
        assertFalse(key.canAppend(key.copy(strokes = emptyList())))
        assertFalse(key.canAppend(key.copy(strokes = listOf(a, b.copy(tool = InkTool.STICKY)))))
        assertFalse(key.canAppend(key.copy(strokes = listOf(a, b), view = key.view.copy(zoom = 2f))))
    }
}
