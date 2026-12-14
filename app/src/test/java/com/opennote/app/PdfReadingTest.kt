package com.opennote.app

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class PdfReadingTest {
    private val blocks = listOf(PdfTextBlock("Hücre\tbiology\nα", .1f, .1f, .4f, .2f), PdfTextBlock("Second block", .6f, .6f, .9f, .8f))
    private val link = PageLink(.1f, .8f, .3f, .9f, "https://example.com")
    private fun background(text: String = encodePdfPage(listOf(link), blocks)) = Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f, InkTool.IMAGE,
        image = "image", locked = true, isBackground = true, text = text)
    private fun page() = NoteDocument(strokes = listOf(background()))

    @Test fun metadataKeepsLinksUnicodeAndBlockBoundsAfterReload() {
        val page = page()
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(page, it) }.toByteArray()
        val loaded = NoteCodec.read(bytes.inputStream())
        assertEquals(blocks, loaded.strokes.single().pdfTextBlocks())
        assertEquals(listOf(link), loaded.strokes.single().pageLinks())
        assertEquals(link.url, loaded.linkAt(InkPoint(.2f, .85f)))
        assertTrue(background(encodePageLinks(listOf(link))).pdfTextBlocks().isEmpty())
    }

    @Test fun nativeTextIsSearchableWithoutOcrAndAvailableAsStudySource() {
        val results = Notebook(listOf(page())).searchText("biology")
        assertEquals(1, results.size)
        assertEquals(-1, results.single().objectIndex)
        assertTrue(results.single().excerpt.startsWith("PDF"))
        assertTrue(studyText(listOf(page())).contains("Hücre"))
    }

    @Test fun selectionUsesTextBlockCentresAndFollowsTheBackgroundFrame() {
        assertEquals(listOf(blocks[0]), page().pdfTextIn(objectPoints(.05f, .05f, .5f, .3f)))
        val framed = NoteDocument(strokes = listOf(background().copy(points = objectPoints(.2f, .3f, .7f, .8f))))
        val first = framed.pdfTextBlocks().first()
        assertEquals(.25f, first.left, .00001f); assertEquals(.35f, first.top, .00001f)
        val rotated = page().rotatedQuarter(true)
        assertEquals(blocks[0].text, rotated.pdfTextBlocks().first().text)
        assertTrue(rotated.pdfTextBlocks().all { it.valid })
    }

    @Test fun highlightsAreEditableAndUndoDoesNotModifyLockedPdfBackground() {
        val original = page()
        val highlights = pdfTextHighlights(listOf(blocks[0]), original.pageSize, DEFAULT_HIGHLIGHTER_COLOR)
        val changed = original.addAll(highlights)
        assertEquals(original.strokes, changed.undoLast().strokes)
        assertEquals(original.strokes.first(), changed.strokes.first())
        assertEquals(0x60, highlights.single().fillColor!! ushr 24)
        assertFalse(highlights.single().locked)
    }

    @Test fun invalidOrOversizedMetadataDoesNotBreakReading() {
        val malformed = background(PDF_TEXT_PREFIX + "NaN,0,1,1\tQQ==\n0,0,1,1\tnot base64!\n")
        assertTrue(malformed.pdfTextBlocks().isEmpty())
        val encoded = encodePdfPage(listOf(link), List(1000) { blocks[0].copy(text = "x".repeat(100)) })
        assertTrue(encoded.length <= 15000)
        assertEquals(listOf(link), background(encoded).pageLinks())
    }
}
