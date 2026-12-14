package com.opennote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfLinkTest {
    @Test fun linkEndingInTheNativeTextMarkerDoesNotTruncateMetadata() {
        val url = "https://example.org/pdftext:v1"
        val address = pdfPageLink("59c29439-3c09-4643-ac13-c111d72ce54a")
        val links = listOf(PageLink(.1f, .1f, .4f, .2f, url), PageLink(.1f, .3f, .4f, .5f, address))
        val blocks = listOf(PdfTextBlock("Chapter heading", .1f, .6f, .4f, .8f))
        val pdf = background(encodePdfPage(links, blocks))
        assertEquals(links, pdf.pageLinks())
        assertEquals(blocks, pdf.pdfTextBlocks())
    }

    @Test fun linksFollowQuarterTurnsAndFlips() {
        val url = "https://example.org/rotated"
        val pdf = background(encodePageLinks(listOf(PageLink(.1f, .2f, .3f, .4f, url))))
        val page = NoteDocument(strokes = listOf(pdf))
        assertEquals(url, page.rotatedQuarter(true).linkAt(InkPoint(.7f, .2f)))
        assertNull(page.rotatedQuarter(true).linkAt(InkPoint(.2f, .3f)))
        assertEquals(url, page.rotatedQuarter(false).linkAt(InkPoint(.3f, .8f)))
        val flipped = pdf.copy(points = pdf.points.map { it.copy(x = 1f - it.x) })
        assertEquals(url, NoteDocument(strokes = listOf(flipped)).linkAt(InkPoint(.8f, .3f)))
    }

    @Test fun malformedRectanglesAreSkippedWithoutLosingValidLinks() {
        val url = "https://example.org"
        val text = "links:v1\nNaN,0,1,1\t$url\n0,bad,0,1,1\t$url\n0,0,Infinity,1\t$url\n.7,0,.2,1\t$url\n0,0,1,1\t$url\n"
        assertEquals(1, background(text).pageLinks().size)
        assertEquals("", encodePageLinks(listOf(PageLink(0f, 0f, Float.NaN, 1f, url))))
    }

    @Test fun uppermostPdfLinkWinsAndDegenerateFramesAreIgnored() {
        fun pdf(url: String) = background(encodePageLinks(listOf(PageLink(0f, 0f, 1f, 1f, url))))
        val lower = pdf("https://example.org/lower")
        val upper = pdf("https://example.org/upper")
        val page = NoteDocument(strokes = listOf(lower, upper))
        assertEquals("https://example.org/upper", page.linkAt(InkPoint(.5f, .5f)))
        assertEquals("https://example.org/lower", page.copy(strokes = listOf(lower,
            upper.copy(points = objectPoints(.5f, .5f, .5f, .5f)))).linkAt(InkPoint(.5f, .5f)))
        assertNull(page.linkAt(InkPoint(Float.NaN, .5f)))
    }

    @Test fun librarySearchUsesNativePdfTextWithoutRecognition() {
        val pdf = background(encodePdfPage(emptyList(), listOf(PdfTextBlock("Cardiology lecture", .1f, .1f, .8f, .2f))))
        val book = NamedNotebook(id = "pdf-search", name = "Lecture", notebook = Notebook(listOf(NoteDocument(), NoteDocument(strokes = listOf(pdf)))))
        val hit = requireNotNull(notebookSearchHit(book, "cardiology"))
        assertEquals(1, hit.pageIndex)
        assertTrue(hit.excerpt.contains("Cardiology"))
        assertNull(notebookSearchHit(book, "pdftext:v1"))
    }

    private fun background(text: String) = Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f, InkTool.IMAGE, image = "aW1n",
        locked = true, isBackground = true, text = text)

    @Test fun linksRoundTripAndAreFoundByTap() {
        val text = encodePageLinks(listOf(PageLink(0.1f, 0.2f, 0.4f, 0.25f, "https://www.ncbi.nlm.nih.gov/books/NBK27421/")))
        val page = NoteDocument().add(background(text))
        assertEquals("https://www.ncbi.nlm.nih.gov/books/NBK27421/", page.linkAt(InkPoint(0.2f, 0.22f)))
        assertNull(page.linkAt(InkPoint(0.6f, 0.6f)))
    }

    @Test fun unsafeAddressesAreDropped() {
        assertEquals("", encodePageLinks(listOf(PageLink(0f, 0f, 1f, 1f, "javascript:alert(1)"), PageLink(0f, 0f, 1f, 1f, "file:///sdcard/x"))))
        assertTrue(background("plain words").pageLinks().isEmpty())
    }

    @Test fun linksFollowAResizedBackground() {
        val text = encodePageLinks(listOf(PageLink(0.5f, 0.5f, 1f, 1f, "https://example.org")))
        val shrunk = background(text).copy(points = objectPoints(0f, 0f, 0.5f, 0.5f))
        val page = NoteDocument().add(shrunk)
        assertEquals("https://example.org", page.linkAt(InkPoint(0.4f, 0.4f)))
        assertNull(page.linkAt(InkPoint(0.8f, 0.8f)))
    }

    @Test fun linkTextSurvivesSaving() {
        val text = encodePageLinks(listOf(PageLink(0.1f, 0.1f, 0.2f, 0.2f, "https://example.org/a")))
        val note = NoteDocument().add(background(text))
        val bytes = java.io.ByteArrayOutputStream().also { NoteCodec.write(note, it) }.toByteArray()
        assertEquals("https://example.org/a", NoteCodec.read(bytes.inputStream()).linkAt(InkPoint(0.15f, 0.15f)))
    }

    @Test fun canvasLinkMovesWithItsImageAndSurvivesSaveUndoAndLibraryReuse() {
        val image = background("").copy(points = objectPoints(.2f, .2f, .4f, .4f), locked = false, isBackground = false)
        val address = "https://example.org/watch?a=1&b=2"
        val initial = NoteDocument().add(image)
        val linked = initial.replace(mapOf(0 to image.copy(linkUrl = address)))
        val moved = linked.transform(setOf(0), .25f, .1f, 1f)
        val bytes = java.io.ByteArrayOutputStream().also { NoteCodec.write(moved, it) }.toByteArray()
        val restored = NoteCodec.read(bytes.inputStream())
        assertEquals(address, restored.readingLinkAt(InkPoint(.55f, .4f)))
        assertNull(restored.readingLinkAt(InkPoint(.3f, .3f)))
        assertEquals(address, restored.undoLast().readingLinkAt(InkPoint(.3f, .3f)))
        assertNull(restored.undoLast().undoLast().readingLinkAt(InkPoint(.3f, .3f)))
        val item = requireNotNull(elementFromSelection("Video", restored, setOf(0)))
        assertEquals(address, item.placedOn(PageSize(), InkPoint(.5f, .5f)).single().linkUrl)
    }

    @Test fun readingLinksRespectLayerOrderAndStillOpenImportedPdfLinks() {
        val pdf = background(encodePageLinks(listOf(PageLink(.1f, .1f, .7f, .7f, "https://example.org/pdf"))))
        val point = InkPoint(.3f, .3f)
        val image = pdf.copy(points = objectPoints(.2f, .2f, .4f, .4f), isBackground = false, text = "", linkUrl = "https://example.org/image")
        val page = NoteDocument(strokes = listOf(pdf, image))
        assertEquals(image.linkUrl, page.readingLinkAt(point))
        assertEquals("https://example.org/pdf", page.readingLinkAt(InkPoint(.6f, .6f)))
        assertNull(page.add(image.copy(linkUrl = null)).readingLinkAt(point))
    }

    @Test fun canvasLinkValidationRejectsAppIntentsAndIncompleteAddresses() {
        assertEquals("https://example.org/a", canvasLinkAddress(" HTTPS://example.org/a "))
        listOf("https://", "https:///example.org", "https://example.org:99999", "https://user@example.org", "javascript:alert(1)",
            "intent://example.org", "file:///sdcard/note", "https://example.org/a\nb").forEach { assertNull(canvasLinkAddress(it)) }
    }
}
