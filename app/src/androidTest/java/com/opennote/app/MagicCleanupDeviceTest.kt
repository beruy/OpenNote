package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.*
import org.junit.Assert.*

class MagicCleanupDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val models = ViewModelStore()
    private lateinit var notes: NoteViewModel
    private lateinit var app: IsolatedApplication
    private lateinit var directory: File
    private val scribble = Ink(listOf(InkPoint(.4f,.4f), InkPoint(.6f,.6f), InkPoint(.4f,.5f)), 0xFF000000.toInt(), 4f)
    private val area = objectPoints(.3f,.3f,.7f,.7f)

    @Before fun setup() {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_WAKEUP")
        ).use { it.readBytes() }
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "magic-cleanup-").toFile()
        app = IsolatedApplication(instrumentation.targetContext, directory)
        instrumentation.runOnMainSync {
            androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).forEach {
                    it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            notes = NoteViewModel(app); models.put("notes", notes)
        }
        compose.waitUntil(15000) { notes.ready }
        compose.runOnIdle { notes.createNotebook("Cleanup test"); notes.add(scribble) }
        compose.setContent { MaterialTheme { MagicSelectionDialog(notes); Text("Cleanup test host") } }
        compose.waitUntil(15000) {
            runCatching { compose.onAllNodesWithText("Cleanup test host").fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
        }
    }

    @After fun cleanup() {
        compose.waitUntil(15000) { !notes.operationBusy && !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { models.clear() }
        app.clean(); directory.deleteRecursively()
    }

    private fun openArea() {
        compose.runOnIdle { notes.startMagicArea(); notes.clipArea(area, 1f) }
        compose.waitUntil(15000) { !notes.operationBusy && notes.magicSelectionImage != null }
        compose.onNodeWithText("Magic select").assertIsDisplayed()
    }
    private fun preview() {
        compose.onNodeWithText("Clean area").performScrollTo().performClick()
        compose.waitUntil(15000) { !notes.operationBusy && notes.magicCleanupImage != null }
        compose.onNodeWithText("Cleanup preview").assertIsDisplayed()
        compose.onNodeWithContentDescription("Cleaned area preview").assertIsDisplayed()
    }

    @Test fun previewAndBackDoNotEditApplyPersistsAndUndoRedoWork() {
        openArea()
        val original = notes.document
        assertFalse(notes.claudeConfigured)
        preview()
        compose.runOnIdle { assertSame(original, notes.document) }
        compose.onNodeWithText("Back").performClick()
        compose.runOnIdle { assertNull(notes.magicCleanupImage); assertSame(original, notes.document) }
        preview()
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
            try { File(instrumentation.targetContext.cacheDir, "magic-cleanup-preview.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            } } finally { bitmap.recycle() }
        }
        compose.onNodeWithText("Apply cleanup").performClick()
        compose.runOnIdle { assertTrue(notes.document.strokes.isEmpty()); assertNull(notes.magicSelectionImage) }
        compose.waitUntil(15000) { !notes.status.startsWith("Saving") }
        assertTrue(LibraryStore(File(directory, "library")).read()!!.selected!!.notebook.page.strokes.isEmpty())
        compose.runOnIdle {
            notes.undo(); assertEquals(original.strokes, notes.document.strokes)
            notes.redo(); assertTrue(notes.document.strokes.isEmpty())
        }
    }

    @Test fun typedCleanupCommandWorksWithoutClaudeAndStillRequiresApply() {
        openArea()
        val original = notes.document
        compose.onNodeWithText("Question").performScrollTo().performTextReplacement("Clean the area, please.")
        compose.onNodeWithText("Send").assertIsEnabled().performClick()
        compose.waitUntil(15000) { !notes.operationBusy && notes.magicCleanupImage != null }
        compose.runOnIdle { assertSame(original, notes.document); assertTrue(notes.magicSelectionAnswer.isEmpty()) }
        compose.onNodeWithText("Close").performClick()
        compose.runOnIdle { assertSame(original, notes.document); assertNull(notes.magicSelectionImage) }
    }

    @Test fun stalePreviewCannotOverwriteLaterEdits() {
        openArea(); preview()
        compose.runOnIdle {
            notes.add(scribble.copy(color = 0xFFFF0000.toInt()))
            val changed = notes.document
            notes.applyMagicCleanup()
            assertSame(changed, notes.document)
            assertEquals(2, notes.document.strokes.size)
            assertNull(notes.magicCleanupImage)
        }
    }

    @Test fun objectSelectionPreservesOverlappingUnselectedAndLockedInk() {
        compose.runOnIdle {
            notes.add(scribble.copy(color = 0xFFFF0000.toInt()))
            notes.add(scribble.copy(locked = true))
            notes.select(setOf(0))
            notes.openMagicSelection()
        }
        compose.waitUntil(15000) { !notes.operationBusy && notes.magicSelectionImage != null }
        val protected = notes.document.strokes.drop(1)
        preview()
        compose.onNodeWithText("Apply cleanup").performClick()
        compose.runOnIdle { assertEquals(protected, notes.document.strokes) }
    }

    @Test fun lockedOnlyAreaExplainsWhyNothingCanBeCleanedWithoutChangingHistory() {
        compose.runOnIdle { notes.undo(); notes.add(scribble.copy(locked = true)) }
        openArea()
        val original = notes.document
        compose.onNodeWithText("Clean area").performScrollTo().performClick()
        compose.waitUntil(15000) { !notes.operationBusy }
        compose.onNodeWithText("No editable pen or highlighter marks here. Images, text and locked objects are preserved.")
            .performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertSame(original, notes.document); assertNull(notes.magicCleanupImage) }
    }

    private fun importMarkedPdf(): Ink {
        val file = File(directory, "marked-grid.pdf")
        val pdf = android.graphics.pdf.PdfDocument()
        try {
            val page = pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(256,256,1).create())
            page.canvas.drawColor(android.graphics.Color.WHITE)
            val paint = android.graphics.Paint().apply { color = 0xFFC0CCD8.toInt(); strokeWidth = 1f }
            for (position in 0..256 step 32) {
                page.canvas.drawLine(position.toFloat(),0f,position.toFloat(),256f,paint)
                page.canvas.drawLine(0f,position.toFloat(),256f,position.toFloat(),paint)
            }
            paint.color = android.graphics.Color.BLACK; paint.strokeWidth = 3f
            page.canvas.drawLine(90f,90f,160f,160f,paint)
            page.canvas.drawLine(160f,160f,100f,140f,paint)
            paint.textSize = 12f; page.canvas.drawText("Keep outside",16f,220f,paint)
            pdf.finishPage(page)
            file.outputStream().use(pdf::writeTo)
        } finally { pdf.close() }
        val background = NoteFiles.pdf(app,android.net.Uri.fromFile(file)).page.strokes.single()
        val tagged = background.copy(text = encodePdfPage(
            listOf(PageLink(.4f,.4f,.6f,.6f,"https://inside.example"),PageLink(.05f,.8f,.2f,.9f,"https://outside.example")),
            listOf(PdfTextBlock("Inside",.4f,.4f,.6f,.6f),PdfTextBlock("Outside",.05f,.8f,.2f,.9f))))
        compose.runOnIdle { notes.undo(); notes.add(tagged) }
        return tagged
    }

    @Test fun importedPdfCleanupRestoresGridKeepsOutsidePixelsAndSurvivesSaveAndUndo() {
        val background = importMarkedPdf()
        compose.runOnIdle { notes.add(scribble) }
        val originalPage = notes.document
        val before = requireNotNull(imageBitmap(background.image))
        openArea(); preview()
        compose.runOnIdle { assertSame(originalPage, notes.document) }
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
            try { File(instrumentation.targetContext.cacheDir,"magic-pdf-cleanup-preview.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
            } } finally { bitmap.recycle() }
        }
        compose.onNodeWithText("Apply cleanup").performClick()
        val cleaned = notes.document.strokes.single()
        val after = requireNotNull(imageBitmap(cleaned.image))
        assertTrue(cleaned.locked && cleaned.isBackground)
        assertEquals(before.width, after.width); assertEquals(before.height, after.height)
        val center = after.getPixel(after.width/2,after.height/2)
        assertTrue("The black scribble must be gone", android.graphics.Color.red(center) >= 150)
        assertTrue("The grid must remain", android.graphics.Color.red(center) < 250)
        for (y in 0 until before.height) for (x in 0 until before.width) {
            if (x.toFloat()/before.width !in .3f.. .7f || y.toFloat()/before.height !in .3f.. .7f)
                assertEquals("Outside pixel $x,$y", before.getPixel(x,y),after.getPixel(x,y))
        }
        assertEquals(listOf("Outside"),cleaned.pdfTextBlocks().map { it.text })
        assertEquals(listOf("https://outside.example"),cleaned.pageLinks().map { it.url })
        compose.waitUntil(15000) { !notes.status.startsWith("Saving") }
        assertEquals(cleaned, LibraryStore(File(directory,"library")).read()!!.selected!!.notebook.page.strokes.single())
        // A newly exported/reimported PDF must contain the edited pixels too.
        val exported = File(directory,"cleaned.pdf")
        exported.outputStream().use { NoteFiles.exportPdf(Notebook(listOf(notes.document)),it) }
        val roundTrip = NoteFiles.pdf(app,android.net.Uri.fromFile(exported)).page.strokes.single()
        assertTrue(android.graphics.Color.red(requireNotNull(imageBitmap(roundTrip.image)).let { it.getPixel(it.width/2,it.height/2) }) >= 150)
        compose.runOnIdle {
            notes.undo(); assertEquals(originalPage.strokes,notes.document.strokes)
            notes.redo(); assertEquals(cleaned,notes.document.strokes.single())
        }
    }

    @Test fun clearPdfAreaRemovesItsGridOnlyAfterApplyAndUndoRestoresOriginal() {
        val background = importMarkedPdf()
        openArea()
        compose.onNodeWithText("Clear PDF area").performScrollTo().performClick()
        compose.waitUntil(15000) { !notes.operationBusy && notes.magicCleanupImage != null }
        compose.runOnIdle { assertEquals(background,notes.document.strokes.single()) }
        compose.onNodeWithText("Apply cleanup").performClick()
        val bitmap = requireNotNull(imageBitmap(notes.document.strokes.single().image))
        assertEquals(android.graphics.Color.WHITE,bitmap.getPixel(bitmap.width/2,bitmap.height/2))
        compose.runOnIdle { notes.undo(); assertEquals(background,notes.document.strokes.single()) }
    }

    @Test fun rotatedPdfCleanupUsesPageCoordinatesAndCannotApplyOnAnotherPage() {
        val original = importMarkedPdf()
        val rotated = original.copy(points = listOf(InkPoint(1f,0f),InkPoint(1f,1f),InkPoint(0f,1f),InkPoint(0f,0f)))
        val document = NoteDocument(strokes = listOf(rotated))
        val result = document.cleanPdfArea(objectPoints(.3f,.3f,.7f,.7f),PdfCleanupMode.CLEAR_AREA)
        assertEquals(rotated.points,result.strokes.single().points)
        val bitmap = requireNotNull(imageBitmap(result.strokes.single().image))
        assertEquals(android.graphics.Color.WHITE,bitmap.getPixel(bitmap.width/2,bitmap.height/2))
        openArea(); preview()
        compose.runOnIdle {
            notes.addPage()
            val page = notes.document
            notes.applyMagicCleanup()
            assertSame(page,notes.document)
        }
    }

    private class IsolatedApplication(private val context: Context, private val directory: File) : Application() {
        private val prefix = "magic-cleanup-${UUID.randomUUID()}-"
        private val names = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir(): File = directory
        override fun getNoBackupFilesDir(): File = File(directory, "no-backup").apply { mkdirs() }
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            names += prefix + name; return context.getSharedPreferences(prefix + name, mode)
        }
        fun clean() { names.forEach(context::deleteSharedPreferences) }
    }
}
