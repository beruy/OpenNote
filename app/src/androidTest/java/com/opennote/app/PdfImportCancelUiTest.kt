package com.opennote.app

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PdfImportCancelUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun cancelWhileLoadingPagesIntoAnExistingNotebook() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "pdf-cancel-ui-").toFile()
        val app = PdfImportProcessDeviceTest.TemporaryApplication(context, directory)
        val models = ViewModelStore()
        val pipe = android.os.ParcelFileDescriptor.createPipe()
        val release = java.util.concurrent.CountDownLatch(1)
        val writer = Thread {
            runCatching { android.os.ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use {
                it.write("%PDF-".toByteArray()); release.await(); it.write(ByteArray(1024))
            } }
        }.apply { start() }
        try {
            val source = File(directory, "test.pdf")
            val pdf = PdfDocument()
            try {
                repeat(40) { index ->
                    val page = pdf.startPage(PdfDocument.PageInfo.Builder(300, 420, index + 1).create())
                    page.canvas.drawText("Page ${index + 1}", 20f, 50f, Paint())
                    pdf.finishPage(page)
                }
                source.outputStream().use(pdf::writeTo)
            } finally { pdf.close() }
            val saved = LibraryStore(File(directory, "library"))
            val original = NotebookLibrary(listOf(NamedNotebook("test", "Existing", Notebook())), "test")
            saved.write(original)
            val notes = compose.runOnUiThread { NoteViewModel(app).also { models.put("notes", it) } }
            compose.setContent { MaterialTheme { WithFileActions(notes) {} } }
            compose.waitUntil(20_000) { notes.ready }
            compose.runOnIdle { notes.inspectPdf(Uri.fromFile(File("/proc/self/fd/${pipe[0].fd}")), "test", 1) }
            compose.waitUntil(20_000) { notes.canCancelImport }
            compose.waitForIdle()
            compose.onNodeWithText("Cancel").assertIsDisplayed().assertIsEnabled().performClick()
            release.countDown()
            compose.waitUntil(20_000) { File(directory,"documents").listFiles().orEmpty().none { it.extension == "pdf" } }
            compose.waitUntil(20_000) { File(context.cacheDir, "pdf-import").listFiles().orEmpty().isEmpty() }
            compose.onNodeWithText("Cancel").assertDoesNotExist()
            compose.runOnIdle {
                assertFalse(notes.operationBusy)
                assertNull(notes.operationMessage)
                assertEquals(original.selected!!.notebook.pages, notes.notebook.pages)
            }
            assertEquals(original.selected!!.notebook.pages, saved.read()!!.selected!!.notebook.pages)
        } finally {
            release.countDown(); pipe[0].close(); writer.join(5000)
            compose.runOnUiThread { models.clear() }
            app.clean()
            directory.deleteRecursively()
        }
    }
}
