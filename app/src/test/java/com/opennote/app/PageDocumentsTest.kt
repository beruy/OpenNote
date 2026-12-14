package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PageDocumentsTest {
    private val page = PageSize()
    private val docx = AttachedFile("Lesson plan.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", 24_500)

    private fun physicalAspect(points: List<InkPoint>): Float {
        val box = selectionBounds(listOf(Ink(points, 0, 1f, InkTool.IMAGE, image = "x")), setOf(0))!!
        return (box.maxX - box.minX) * page.width / ((box.maxY - box.minY) * page.height)
    }

    @Test fun cardTextNamesTheFile() {
        val card = Ink(objectPoints(.1f, .1f, .3f, .2f), 0, 1f, InkTool.IMAGE, image = "card", text = attachedFileText(docx))
        assertEquals(docx, card.attachedFile)
        assertEquals("DOCX", card.attachedFile!!.label)
        // Ordinary pictures, formulas and text boxes are not file cards.
        assertNull(card.copy(text = "").attachedFile)
        assertNull(card.copy(tool = InkTool.TEXT).attachedFile)
    }

    @Test fun officeCardsKeepTheirBytesAndSurviveSaving() {
        val data = Base64.getEncoder().encodeToString(ByteArray(300) { it.toByte() })
        val card = officeFileCard("Y2FyZA==", OFFICE_CARD_ASPECT, data, docx, page, InkPoint(.5f, .5f))
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(NoteDocument(pageSize = page).add(card), it) }.toByteArray()
        val back = NoteCodec.read(ByteArrayInputStream(bytes)).strokes.single()
        assertEquals(docx, back.attachedFile)
        assertEquals(data, back.attachedFileData)
        // Picture edits never replace the card with the file's bytes.
        assertEquals(back, back.originalImage())
        assertEquals(back, back.withImageEdit("other", ImageCrop(0f, 0f, .5f, .5f)))
    }

    @Test fun pdfCardsShowTheFirstPageAndReferToTheStoredPdf() {
        val id = UUID.randomUUID().toString()
        val file = AttachedFile("Notes.pdf", "application/pdf", 2_400_000, 12)
        val card = pdfFileCard(PdfSource(id, 0), file, 0.707f, page, InkPoint(.5f, .5f))
        assertEquals(id, PdfSource.parse(card.image)!!.id)
        assertNull(card.attachedFileData)
        assertTrue(file.isPdf)
        assertEquals(0.707f, physicalAspect(card.points), 1e-3f)
        val box = selectionBounds(listOf(card), setOf(0))!!
        assertEquals(FILE_CARD_MM / page.widthMm, box.maxX - box.minX, 1e-4f)
    }

    @Test fun placedPagesKeepTheirShapeAndStayOnThePage() {
        val landscape = 1.414f
        val placed = placedDocumentPages(listOf("a" to 0.707f, "b" to landscape, "c" to 0.707f), page, InkPoint(.95f, .95f))
        assertEquals(3, placed.size)
        assertEquals(0.707f, physicalAspect(placed[0].points), 1e-3f)
        assertEquals(landscape, physicalAspect(placed[1].points), 1e-3f)
        placed.forEach { ink -> assertTrue(ink.points.all { it.x in 0f..1f && it.y in 0f..1f }) }
        assertTrue(placed.all { it.tool == InkTool.IMAGE && !it.isBackground && it.attachedFile == null })
    }

    @Test fun aTallPageIsLimitedByThePageHeight() {
        val frame = fittedFrame(0.2f, page, InkPoint(.5f, .5f))
        val box = selectionBounds(listOf(Ink(frame, 0, 1f, InkTool.IMAGE, image = "x")), setOf(0))!!
        assertEquals(.8f, box.maxY - box.minY, 1e-4f)
        assertEquals(0.2f, physicalAspect(frame), 1e-3f)
    }

    @Test fun aTapFindsTheTopmostCard() {
        val card = officeFileCard("Y2FyZA==", OFFICE_CARD_ASPECT, "ZGF0YQ==", docx, page, InkPoint(.5f, .5f))
        val doc = NoteDocument(pageSize = page).add(card)
        assertEquals(0, doc.fileCardAt(InkPoint(.5f, .5f)))
        assertNull(doc.fileCardAt(InkPoint(.05f, .05f)))
        // A picture lying over the card covers it.
        val covered = doc.add(Ink(objectPoints(.3f, .3f, .7f, .7f), 0, 1f, InkTool.IMAGE, image = "cGlj"))
        assertNull(covered.fileCardAt(InkPoint(.5f, .5f)))
    }

    @Test fun fileNamesAreSafeForTheCache() {
        assertEquals("a_b_c.pdf", safeFileName("a/b\\c.pdf"))
        assertEquals("document", safeFileName("..."))
        assertEquals("Ders notu.docx", safeFileName("Ders notu.docx"))
    }

    @Test fun sizesReadNaturally() {
        assertEquals("820 B", fileSizeLabel(820))
        assertEquals("25 KB", fileSizeLabel(24_500))
        assertEquals("2.4 MB", fileSizeLabel(2_400_000))
    }

    @Test fun largeOfficeFilesAreRefused() {
        assertEquals(10, readBoundedBytes(ByteArrayInputStream(ByteArray(10)), 20).size)
        assertThrows(IllegalArgumentException::class.java) { readBoundedBytes(ByteArrayInputStream(ByteArray(30)), 20) }
        assertThrows(IllegalArgumentException::class.java) { readBoundedBytes(ByteArrayInputStream(ByteArray(0)), 20) }
    }
}
