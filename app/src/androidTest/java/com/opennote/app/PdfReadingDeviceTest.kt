package com.opennote.app

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.material3.MaterialTheme
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PdfReadingDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun realPdfImportsNativeTextInSelectedPageOrderAndKeepsAnnotationsEditable() {
        if (android.os.Build.VERSION.SDK_INT < 35) return
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = java.io.File(context.cacheDir, "pdf-reading-fixture.pdf")
        val pdf = PdfDocument()
        try {
            for ((index, label) in listOf("FIRST native phrase", "SECOND native phrase").withIndex()) {
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(600, 800, index + 1).create())
                page.canvas.drawColor(android.graphics.Color.WHITE)
                page.canvas.drawText(label, 60f, 100f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 24f; color = android.graphics.Color.BLACK })
                pdf.finishPage(page)
            }
            file.outputStream().use(pdf::writeTo)
        } finally { pdf.close() }
        try {
            val book = NoteFiles.pdf(context, Uri.fromFile(file), listOf(1, 0))
            val raw = android.graphics.pdf.PdfRenderer(android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)).use { renderer ->
                renderer.openPage(1).use { p -> p.textContents.joinToString { "${it.text}:${it.bounds}" } }
            }
            assertTrue("raw=$raw metadata=${book.pages[0].strokes.single().text}", book.pages[0].nativePdfText().contains("SECOND"))
            assertTrue(book.pages[1].nativePdfText().contains("FIRST"))
            assertEquals(0, book.searchText("SECOND").first().pageIndex)
            val libraryBook = NamedNotebook("pdf-reading-search", "Imported", book)
            assertEquals(0, notebookSearchHit(libraryBook, "SECOND")?.pageIndex)
            assertEquals(1, notebookSearchHit(libraryBook, "FIRST")?.pageIndex)
            val original = book.pages[0]
            val blocks = original.pdfTextIn(objectPoints(0f, 0f, 1f, .4f))
            assertTrue(blocks.isNotEmpty())
            val marked = original.addAll(pdfTextHighlights(blocks, original.pageSize, DEFAULT_HIGHLIGHTER_COLOR))
            assertEquals(original.strokes, marked.undoLast().strokes)
            val encoded = ByteArrayOutputStream().also { NoteCodec.write(marked, it) }.toByteArray()
            assertEquals(marked, NoteCodec.read(encoded.inputStream()))
            val exported = ByteArrayOutputStream().also { NoteFiles.exportPdf(Notebook(listOf(marked)), it) }.toByteArray()
            assertTrue(exported.size > 1000)
            assertTrue(original.strokes.single().locked)
        } finally { file.delete() }
    }

    @Test fun rotatedPdfLinksKeepTheirTapTargetsAfterSaving() {
        val address = "https://example.org/chapter"
        val background = Ink(objectPoints(0f, 0f, 1f, 1f), 0, 1f, InkTool.IMAGE,
            image = "aW1n", locked = true, isBackground = true,
            text = encodePageLinks(listOf(PageLink(.1f, .2f, .3f, .4f, address))))
        var page = NoteDocument(strokes = listOf(background))
        var point = InkPoint(.2f, .3f)
        repeat(4) {
            page = page.rotatedQuarter(true)
            point = InkPoint(1f - point.y, point.x)
            val encoded = ByteArrayOutputStream().also { NoteCodec.write(page, it) }.toByteArray()
            page = NoteCodec.read(encoded.inputStream())
            assertEquals(address, page.readingLinkAt(point))
        }
    }

    @Test fun pdfTextDialogCanCopyInsertAndHighlightSelectedBlocks() {
        val block = PdfTextBlock("Native PDF text for study", .1f, .1f, .6f, .2f)
        val capture = PdfTextCapture(block.text, listOf(block), NoteDocument(), null, 2)
        var inserted = false; var highlighted = false
        var copied = ""
        compose.setContent { MaterialTheme {
            PdfTextCaptureDialog(capture, {}, { inserted = true }, { highlighted = true }, { copied = it })
        } }
        compose.onNodeWithText("Native PDF text blocks · Page 3").assertExists()
        compose.onNodeWithText("Copy").performClick()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.runOnIdle { assertEquals(block.text, copied) }
        compose.onNodeWithText("Add to note").performClick()
        compose.onNodeWithText("Highlight selected blocks").performClick()
        compose.runOnIdle { assertTrue(inserted); assertTrue(highlighted) }
        val bitmap = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        java.io.File(context.filesDir, "pdf-reading-preview.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
