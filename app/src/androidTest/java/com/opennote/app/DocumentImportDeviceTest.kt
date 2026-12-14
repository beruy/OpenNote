package com.opennote.app

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class DocumentImportDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun fixture(name: String) = File(File(context.cacheDir, "shared").also { it.mkdirs() }, name)
    private fun uri(file: File) = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    @Test fun sourcePdfOverOneHundredMegabytesImportsWithoutCacheCopy() {
        val file = fixture("large-source.pdf")
        try {
            // A valid unused stream makes a sparse 101 MB PDF without allocating a huge bitmap.
            RandomAccessFile(file, "rw").use { out ->
                out.setLength(0)
                fun write(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
                val offsets = mutableListOf<Long>()
                write("%PDF-1.4\n")
                offsets += out.filePointer
                val padding = 101L * 1024 * 1024
                write("1 0 obj\n<< /Length $padding >>\nstream\n")
                out.seek(out.filePointer + padding); write("\nendstream\nendobj\n")
                for ((id, body) in listOf(
                    2 to "<< /Type /Catalog /Pages 3 0 R >>", 3 to "<< /Type /Pages /Count 1 /Kids [4 0 R] >>",
                    4 to "<< /Type /Page /Parent 3 0 R /MediaBox [0 0 400 600] /Resources << >> /Contents 5 0 R >>")) {
                    offsets += out.filePointer; write("$id 0 obj\n$body\nendobj\n")
                }
                val drawing = "0.8 0.2 0.2 rg 20 20 80 60 re f\n"
                offsets += out.filePointer
                write("5 0 obj\n<< /Length ${drawing.length} >>\nstream\n${drawing}endstream\nendobj\n")
                val xref = out.filePointer
                write("xref\n0 6\n0000000000 65535 f \n")
                offsets.forEach { write("%010d 00000 n \n".format(java.util.Locale.US, it)) }
                write("trailer\n<< /Size 6 /Root 2 0 R >>\nstartxref\n$xref\n%%EOF\n")
            }
            assertTrue(file.length() > 100L * 1024 * 1024)
            assertEquals(1, NoteFiles.pdfPageCount(context, uri(file)))
            val imported = NoteFiles.pdf(context, uri(file))
            assertEquals(1, imported.pages.size)
            assertTrue(imported.page.strokes.single().image.isNotEmpty())
        } finally { file.delete() }
    }

    @Test fun moreThanTwoHundredPdfPagesImportAndPersist() {
        val file = fixture("many-pages.pdf")
        val directory = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "many-pages-store-").toFile()
        try {
            val pdf = PdfDocument()
            try {
                repeat(201) { index ->
                    val page = pdf.startPage(PdfDocument.PageInfo.Builder(100, 150, index + 1).create())
                    page.canvas.drawColor(if (index == 200) Color.BLUE else Color.WHITE)
                    pdf.finishPage(page)
                }
                file.outputStream().use(pdf::writeTo)
            } finally { pdf.close() }
            var progress = 0
            val imported = NoteFiles.pdf(context, uri(file), onProgress = { done, _ -> progress = done + 1 })
            assertEquals(201, imported.pages.size); assertEquals(201, progress)
            val library = NotebookLibrary(listOf(NamedNotebook("large", "Large", imported)), "large")
            LibraryStore(directory).write(library)
            val restored = LibraryStore(directory).read()!!
            assertEquals(201, restored.selected!!.notebook.pages.size)
            assertEquals(imported.pages.last().strokes, restored.selected!!.notebook.pages.last().strokes)
        } finally { file.delete(); directory.deleteRecursively() }
    }

    @Test fun longWordDocumentBecomesEditablePagesWithoutLosingText() {
        val file = fixture("long-word.docx")
        val text = (1..700).joinToString("\n") { "Bölüm $it: Hücre, anatomi ve çalışma notları." }
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("word/document.xml"))
                zip.write(("<document>" + text.lines().joinToString("") { "<p><t>$it</t></p>" } + "</document>").toByteArray())
                zip.closeEntry()
            }
            val imported = importOfficeNotebook(context, uri(file))
            assertTrue(imported.pages.size > 1)
            assertEquals(text, imported.pages.joinToString("") { it.strokes.single().text })
            assertTrue(imported.pages.all { it.strokes.single().tool == InkTool.TEXT && !it.strokes.single().locked })
            for (page in imported.pages) {
                val ink = page.strokes.single()
                assertTrue(textBoxLayout(ink, (page.pageSize.width * .88f).toInt()).height <= page.pageSize.height * .88f + 1)
            }
        } finally { file.delete() }
    }

    @Test fun noisyPdfPageEncodingHonorsPerPageBudget() {
        val bitmap = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888)
        try {
            val random = java.util.Random(7)
            val row = IntArray(1024)
            repeat(1024) { y -> row.indices.forEach { row[it] = random.nextInt() or Color.BLACK }; bitmap.setPixels(row, 0, 1024, 0, y, 1024, 1) }
            val encoded = encodePdfBitmap(bitmap, 8192)
            assertTrue(android.util.Base64.decode(encoded, android.util.Base64.NO_WRAP).size <= 8192)
        } finally { bitmap.recycle() }
    }

    @Test fun destinationPickerChoosesAnyLiveNotebookBeforeImporting() {
        val library = NotebookLibrary(listOf(NamedNotebook("a", "Biology", Notebook()), NamedNotebook("b", "Anatomy", Notebook())), "a")
        var called = false; var destination: String? = null
        compose.activityRule.scenario.onActivity {
            it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (android.os.Build.VERSION.SDK_INT >= 27) it.setTurnScreenOn(true)
        }
        compose.setContent { MaterialTheme {
            DocumentImportDestination("Lecture.docx", ExternalContentKind.OFFICE, library, null, {}) { book, _ -> called = true; destination = book }
        } }
        compose.onNodeWithText("Lecture.docx").assertIsDisplayed()
        val bitmap = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        try { File(context.cacheDir, "document-import-preview.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        } } finally { bitmap.recycle() }
        compose.onNodeWithText("Add to a notebook").performClick()
        compose.onNodeWithText("Anatomy").performScrollTo().performClick()
        compose.runOnIdle { assertFalse(called) }
        compose.onNodeWithText("Import here").performClick()
        compose.runOnIdle { assertTrue(called); assertEquals("b", destination) }
    }
}
