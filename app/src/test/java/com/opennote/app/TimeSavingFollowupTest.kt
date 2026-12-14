package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class TimeSavingFollowupTest {
    private fun page(text: String) = NoteDocument(strokes = listOf(Ink(objectPoints(.1f,.1f,.8f,.5f), 0, 24f, InkTool.TEXT, text = text)))
    @Test fun bodyAndIndexedSearchResultsResolveTheirActualPages() {
        val book = NamedNotebook("a", "Lecture", Notebook(listOf(page("Intro"), page("The heart pumps blood"))))
        val hit = notebookSearchHit(book, " heart ")!!
        assertEquals(1, hit.pageIndex); assertEquals("The heart pumps blood", hit.excerpt)
        assertEquals(0, notebookSearchHit(book, "scanned") { if (it === book.notebook.pages[0]) "scanned document" else null }!!.pageIndex)
        assertNull(notebookSearchHit(book, "missing")); assertNull(notebookSearchHit(book, " "))
    }
    @Test fun literalSearchTermsHighlightEveryMatchWithoutChangingText() {
        val highlighted = highlightedSearchText("Heart and HEART [x]", "heart")
        assertEquals("Heart and HEART [x]", highlighted.text)
        assertEquals(listOf(0 to 5, 10 to 15), highlighted.spanStyles.map { it.start to it.end })
        assertEquals(1, highlightedSearchText("Heart and HEART [x]", "[x]").spanStyles.size)
        assertTrue(highlightedSearchText("Heart", "").spanStyles.isEmpty())
    }
    @Test fun audioCatalogKeepsOriginalPageAndStrokeIndices() {
        val audio = Ink(objectPoints(.1f,.1f,.8f,.2f), 0, 24f, InkTool.AUDIO, text = "Lecture audio")
        val book = Notebook(listOf(page("Text").copy(strokes = listOf(page("Text").strokes[0], audio)), NoteDocument(strokes = listOf(audio))))
        assertEquals(listOf("0:1", "1:0"), notebookAudioClips(book).map { it.key })
    }
}
