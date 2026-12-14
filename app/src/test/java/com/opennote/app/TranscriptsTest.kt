package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptsTest {
    private val page = NoteDocument(pageSize = PageSize())
    private val sentence = "Bugün manyetik safsızlıkları ve Kondo etkisini konuştuk."

    @Test fun aShortTranscriptGoesRightBelowTheRecording() {
        val card = SelectionBounds(.1f, .2f, .8f, .27f)
        val box = transcriptBox(sentence, page, card, InkPoint(.5f, .5f), 0)!!
        val bounds = selectionBounds(listOf(box), setOf(0))!!
        assertEquals(.28f, bounds.minY, 1e-4f)
        assertEquals(.1f, bounds.minX, 1e-4f)
        assertEquals(.8f, bounds.maxX, 1e-4f)
        assertEquals(InkTool.TEXT, box.tool)
    }

    @Test fun aLongTranscriptDoesNotFitOnThePage() {
        val long = List(200) { sentence }.joinToString(" ")
        assertNull(transcriptBox(long, page, SelectionBounds(.1f, .7f, .8f, .77f), InkPoint(.5f, .5f), 0))
    }

    @Test fun longTranscriptsFillNewPagesWithoutLosingWords() {
        val long = List(200) { "$sentence ($it)" }.joinToString(" ")
        val pages = transcriptPages(long, "Transcript: Lecture", page, 0)
        assertTrue(pages.size > 1)
        val text = pages.joinToString(" ") { it.strokes.single().text }
        assertTrue(text.startsWith("Transcript: Lecture\n\n"))
        assertEquals(long, text.removePrefix("Transcript: Lecture\n\n"))
        pages.forEach { p -> assertTrue(selectionBounds(p.strokes, setOf(0))!!.maxY <= 1f) }
    }

    @Test fun aVeryLongSentenceIsSplitBetweenWords() {
        val words = List(3000) { "kelime$it" }.joinToString(" ")
        val pieces = transcriptPieces(words, PageSize(), .8f, .8f)
        assertTrue(pieces.size > 1)
        assertEquals(words, pieces.joinToString(" "))
        assertTrue(pieces.all { textBoxHeight(it, TRANSCRIPT_TEXT_SIZE, .8f, PageSize()) <= .8f })
    }
}
