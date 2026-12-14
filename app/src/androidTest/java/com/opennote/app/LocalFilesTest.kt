package com.opennote.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class LocalFilesTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun pdfExportImportAndImageExportUseRealAndroidRenderer() {
        val text = Ink(objectPoints(0.1f, 0.1f, 0.8f, 0.4f), Color.BLUE, 32f, InkTool.TEXT, text = "OpenNote PDF test")
        val original = Notebook(listOf(NoteDocument().add(text), NoteDocument(template = PageTemplate.GRID)))
        val file = File.createTempFile("roundtrip", ".pdf", context.cacheDir)
        try {
            file.outputStream().use { NoteFiles.exportPdf(original, it) }
            assertTrue(file.length() > 500)
            val imported = NoteFiles.pdf(context, Uri.fromFile(file))
            assertEquals(2, imported.pages.size)
            assertTrue(imported.pages.first().strokes.single().locked)
            val output = ByteArrayOutputStream()
            NoteFiles.exportPng(imported.pages.first(), output)
            val bytes = output.toByteArray()
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            assertNotNull(bitmap)
            var colored = 0
            for (y in 150 until 650 step 3) for (x in 100 until 1400 step 3) {
                if (Color.blue(bitmap.getPixel(x,y)) > Color.red(bitmap.getPixel(x,y)) + 30) colored++
            }
            assertTrue("Exported text must be visible", colored > 20)
            bitmap.recycle()
        } finally { file.delete() }
    }
    @Test fun imageImportPersistsAndRendersWithUndo() {
        val image = Bitmap.createBitmap(100, 50, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val file = File.createTempFile("test-image", ".png", context.cacheDir)
        try {
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val ink = NoteFiles.image(context, Uri.fromFile(file))
            val note = NoteDocument().add(ink)
            val encoded = ByteArrayOutputStream().also { NoteCodec.write(note, it) }.toByteArray()
            val reloaded = NoteCodec.read(encoded.inputStream())
            assertEquals(note, reloaded); assertTrue(reloaded.undoLast().strokes.isEmpty())
            val png = ByteArrayOutputStream().also { NoteFiles.exportPng(reloaded, it) }.toByteArray()
            val bitmap = BitmapFactory.decodeByteArray(png, 0, png.size)
            assertEquals(Color.RED, bitmap.getPixel(400, 400)); bitmap.recycle()
        } finally { image.recycle(); file.delete() }
    }
    @Test fun bundledOcrRecognizesTextWithoutNetworkPermission() {
        val ink = Ink(objectPoints(0.1f,0.1f,0.9f,0.4f), Color.BLACK, 48f, InkTool.TEXT, text = "OpenNote offline recognition")
        val text = NoteFiles.recognizeText(NoteDocument().add(ink))
        assertTrue(text.contains("offline", ignoreCase = true))
        assertEquals(android.content.pm.PackageManager.PERMISSION_DENIED,
            context.checkSelfPermission(android.Manifest.permission.INTERNET))
    }
    @Test fun invalidPdfFailsWithoutProducingAnEmptyNotebook() {
        val file = File.createTempFile("bad-pdf", ".pdf", context.cacheDir)
        try {
            file.writeText("This is not a PDF")
            assertThrows(Exception::class.java) { NoteFiles.pdf(context, Uri.fromFile(file)) }
        } finally { file.delete() }
    }
}
