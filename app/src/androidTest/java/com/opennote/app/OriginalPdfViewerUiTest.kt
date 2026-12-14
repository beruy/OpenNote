package com.opennote.app

import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class OriginalPdfViewerUiTest {
    @get:Rule val compose = createComposeRule()
    @Test fun sourceTilesAppearUnderVectorInkAndRemainVisibleAtFourHundredPercent() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val folder = Files.createTempDirectory(context.cacheDir.toPath(),"pdf-viewer-ui-").toFile()
        val app = PdfImportProcessDeviceTest.TemporaryApplication(context,folder)
        val models = ViewModelStore()
        try {
            val file = File(folder,"source.pdf")
            val pdf = PdfDocument()
            try {
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(400,600,1).create())
                page.canvas.drawRect(100f,150f,300f,450f,Paint().apply { color = Color.RED })
                pdf.finishPage(page)
                file.outputStream().use(pdf::writeTo)
            } finally { pdf.close() }
            val note = PdfDocumentImport.read(app,Uri.fromFile(file),null,"Viewer").notebook
            val line = Ink(listOf(InkPoint(.4f,.5f),InkPoint(.6f,.5f)),Color.BLUE,8f,InkTool.SHAPE)
            val book = note.withPage(note.page.add(line))
            LibraryStore(File(folder,"library")).write(NotebookLibrary(listOf(NamedNotebook("viewer","Viewer",book)),"viewer"))
            val notes = compose.runOnUiThread { NoteViewModel(app).also { models.put("notes",it) } }
            compose.setContent { MaterialTheme {
                WithFileActions(notes) { NoteCanvas(notes,EditorTool.PEN,true,3f,{}) }
            } }
            compose.waitUntil(20_000) { notes.ready }
            compose.waitForIdle()
            fun colors(): Pair<Int,Int> {
                val image = compose.onRoot().captureToImage().asAndroidBitmap()
                var red = 0; var blue = 0
                for (y in 0 until image.height step 4) for (x in 0 until image.width step 4) {
                    val pixel = image.getPixel(x,y)
                    if (Color.red(pixel) > 180 && Color.green(pixel) < 70 && Color.blue(pixel) < 70) red++
                    if (Color.blue(pixel) > 180 && Color.red(pixel) < 70 && Color.green(pixel) < 70) blue++
                }
                return red to blue
            }
            try { compose.waitUntil(20_000) { val (red,blue) = colors(); red > 100 && blue > 10 } }
            catch (error: Throwable) {
                val image = compose.onRoot().captureToImage().asAndroidBitmap()
                File(context.cacheDir,"original-pdf-ui-failure.png").outputStream().use {
                    image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
                }
                throw AssertionError("PDF viewer colors were ${colors()}",error)
            }
            compose.runOnIdle { notes.selectZoomLevel(4f) }
            compose.waitUntil(20_000) { notes.zoomRequest == null }
            compose.waitUntil(20_000) { val (red,blue) = colors(); red > 100 && blue > 10 }
            compose.runOnIdle { assertEquals(book.pages,notes.notebook.pages) }
        } finally {
            compose.runOnUiThread { models.clear() }
            app.clean(); folder.deleteRecursively()
        }
    }
}
