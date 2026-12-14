package com.opennote.app

import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ExternalContentDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun uri(file: java.io.File) = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    private fun fixture(name: String): java.io.File = java.io.File(context.cacheDir, "shared").also { it.mkdirs() }.let { java.io.File(it, name) }

    @Test fun pdfAndImagesUseDifferentDecodersAndImageBatchesPreserveOrder() {
        val pdfFile = fixture("external-fixture.pdf")
        val pdf = PdfDocument()
        try {
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(400, 600, 1).create())
            page.canvas.drawText("Shared PDF", 40f, 100f, Paint().apply { textSize = 24f })
            pdf.finishPage(page); pdfFile.outputStream().use(pdf::writeTo)
        } finally { pdf.close() }
        val red = fixture("external-red.png"); val blue = fixture("external-blue.png")
        try {
            for ((file, color) in listOf(red to Color.RED, blue to Color.BLUE)) {
                val bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(color); file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }; bitmap.recycle()
            }
            val decodedPdf = readExternalContent(context, IncomingExternalContent(listOf(uri(pdfFile)), mime = "application/pdf"), false, PageSize())
            assertTrue(decodedPdf is DecodedExternalContent.Pages)
            assertTrue((decodedPdf as DecodedExternalContent.Pages).notebook.page.strokes.single().isBackground)
            val incoming = IncomingExternalContent(listOf(uri(red), uri(blue)), mime = "image/png")
            val images = readExternalContent(context, incoming, false, PageSize()) as DecodedExternalContent.Images
            assertEquals(2, images.images.size)
            val first = imageBitmap(images.images[0].image)!!; val second = imageBitmap(images.images[1].image)!!
            assertEquals(Color.RED, first.getPixel(50, 50)); assertEquals(Color.BLUE, second.getPixel(50, 50))
            val pages = readExternalContent(context, incoming, true, PageSize()) as DecodedExternalContent.Pages
            assertEquals(2, pages.notebook.pages.size)
            assertTrue(pages.notebook.pages.all { it.strokes.single().locked })
            val original = NoteDocument()
            assertTrue(original.addAll(images.images).undoLast().strokes.isEmpty())
        } finally { pdfFile.delete(); red.delete(); blue.delete() }
    }

    @Test fun sendViewAndDragPayloadsPreserveUrisAndDoNotFetchWebLinks() {
        val file = fixture("intent-image.png")
        file.writeBytes(byteArrayOf(1))
        try {
            val uri = uri(file)
            val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
            assertEquals(listOf(uri), externalIntent(send)!!.uris)
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/png")
            assertEquals(listOf(uri), externalIntent(view)!!.uris)
            val multiple = Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/png").putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(uri, uri))
            assertEquals(1, externalIntent(multiple)!!.uris.size)
            val web = ClipData.newRawUri("web", Uri.parse("https://example.com/figure.png"))
            assertEquals("https://example.com/figure.png", externalClip(web, "image/png")!!.text)
            assertThrows(IllegalArgumentException::class.java) { externalClip(ClipData.newRawUri("private", Uri.parse("file:///data/private"))) }
            assertNull(externalIntent(Intent(Intent.ACTION_MAIN)))
        } finally { file.delete() }
    }

    @Test fun manifestOffersOpenNoteForPdfImageAndTextSharing() {
        for (mime in listOf("application/pdf", "image/png", "text/plain")) {
            val intent = Intent(Intent.ACTION_SEND).setType(mime).setPackage(context.packageName)
            @Suppress("DEPRECATION")
            val matches = context.packageManager.queryIntentActivities(intent, 0)
            assertTrue(mime, matches.any { it.activityInfo.name == MainActivity::class.java.name })
        }
    }

    @Test fun incomingDialogLetsTheUserChooseCurrentNotebookBeforeImporting() {
        var imported: Boolean? = null
        compose.setContent { MaterialTheme { IncomingContentDialog(IncomingExternalContent(listOf(Uri.parse("content://example/lecture")), mime = "application/pdf"), true, true, { imported = it }, {}) } }
        compose.onNodeWithText("Current notebook").performClick()
        compose.onNodeWithText("PDF pages are inserted after the current page.").assertExists()
        val bitmap = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        java.io.File(context.filesDir, "external-content-preview.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        compose.onNodeWithText("Import").performClick()
        compose.runOnIdle { assertEquals(false, imported) }
    }
}
