package com.opennote.app

import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class PageExportTest {
    @Test fun mixedPageSizesSurvivePdfExportImportAndPngKeepsLandscapeAspect() {
        val landscape = PageSize.millimeters(297f,210f)
        val circle = ShapeSpec(ShapeKind.ELLIPSE,listOf(InkPoint(0.3f,0.25f),InkPoint(0.6f,0.6742857f)))
        val ink = Ink(circle.outline(4f,landscape),Color.BLUE,4f,InkTool.SHAPE,shape = circle)
        val page = NoteDocument(pageSize = landscape,paperStyle = PaperStyle(Color.YELLOW)).add(ink)
        val book = Notebook(listOf(NoteDocument(),page,NoteDocument(pageSize = PageSize.millimeters(150f,150f))))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("page-dimensions-",".pdf",context.cacheDir)
        try {
            file.outputStream().use { NoteFiles.exportPdf(book,it) }
            PdfRenderer(ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
                assertEquals(3,pdf.pageCount)
                pdf.openPage(0).use { assertTrue(it.height > it.width) }
                pdf.openPage(1).use {
                    assertEquals(842,it.width);assertEquals(595,it.height)
                }
                pdf.openPage(2).use { assertEquals(it.width,it.height) }
            }
            val imported = NoteFiles.pdf(context,Uri.fromFile(file))
            assertTrue(imported.pages[1].pageSize.width > imported.pages[1].pageSize.height)
            assertEquals(297f,imported.pages[1].pageSize.widthMm,0.3f)
            assertTrue(imported.pages.all { it.strokes.single().isBackground && it.strokes.single().locked })
            assertEquals(objectPoints(0f,0f,1f,1f),imported.pages[1].strokes.single().points)
            val png = ByteArrayOutputStream().also { NoteFiles.exportPng(page,it) }.toByteArray()
            val bitmap = BitmapFactory.decodeByteArray(png,0,png.size)
            try {
                assertEquals(2262,bitmap.width)
                assertTrue(bitmap.width > bitmap.height)
                assertEquals(Color.YELLOW,bitmap.getPixel(20,20))
                var minX = bitmap.width;var maxX = 0;var minY = bitmap.height;var maxY = 0
                for (y in 0 until bitmap.height step 2) for (x in 0 until bitmap.width step 2) {
                    val color = bitmap.getPixel(x,y)
                    if (Color.blue(color) > Color.red(color)+50) {
                        minX = minOf(minX,x);maxX = maxOf(maxX,x);minY = minOf(minY,y);maxY = maxOf(maxY,y)
                    }
                }
                assertTrue(maxX > minX)
                assertEquals((maxX-minX).toFloat(),(maxY-minY).toFloat(),6f)
            } finally { bitmap.recycle() }
        } finally { file.delete() }
    }
}
