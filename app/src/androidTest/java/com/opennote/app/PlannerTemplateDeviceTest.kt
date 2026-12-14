package com.opennote.app

import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class PlannerTemplateDeviceTest {
    @Test fun plannerPagesRenderInPortraitLandscapeAndPdfWithoutAddingTextObjects() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val paper = TEMPLATE_PAPERS.first { it.first == "Peach" }.second
        val templates = listOf(PageTemplate.MONTHLY_PLANNER, PageTemplate.WEEKLY_PLANNER, PageTemplate.DAILY_PLANNER,
            PageTemplate.HABIT_TRACKER, PageTemplate.MEAL_PLANNER)
        val pages = templates.flatMap { template -> listOf(PageSize(), PageSize().landscape()).map { size ->
            val page = NoteDocument(template = template, pageSize = size, paperStyle = paper)
            val png = ByteArrayOutputStream(); NoteFiles.exportPng(page, png)
            val bytes = png.toByteArray()
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            try {
                var marks = 0
                for (y in bitmap.height / 5 until bitmap.height * 9 / 10 step 8)
                    for (x in bitmap.width / 20 until bitmap.width * 19 / 20 step 8)
                        if (bitmap.getPixel(x, y) != paper.color) marks++
                assertTrue("$template has visible planning sections", marks > 100)
                assertTrue(page.strokes.isEmpty())
                val orientation = if (size.width > size.height) "landscape" else "portrait"
                File(app.getExternalFilesDir(null), "planner-qa-${template.name}-$orientation.png").writeBytes(bytes)
            } finally { bitmap.recycle() }
            page
        } }
        val file = File(app.cacheDir, "planner-qa.pdf")
        try {
            file.outputStream().use { NoteFiles.exportPdf(Notebook(pages), it) }
            PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { renderer ->
                assertEquals(templates.size * 2, renderer.pageCount)
                renderer.openPage(0).use { assertTrue(it.height > it.width) }
                renderer.openPage(1).use { assertTrue(it.width > it.height) }
            }
        } finally { file.delete() }
    }
}
