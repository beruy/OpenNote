package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.*
import org.junit.Assert.*

class TemplateApplyDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val store = ViewModelStore()
    private lateinit var notes: NoteViewModel
    private lateinit var app: IsolatedApplication
    private lateinit var directory: File
    private lateinit var firstTemplate: NoteDocument

    @Before fun setup() {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_WAKEUP")
        ).use { it.readBytes() }
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "template-scope-").toFile()
        app = IsolatedApplication(instrumentation.targetContext, directory)
        fun template(color: Int): NoteDocument {
            val bitmap = android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888)
            val bytes = java.io.ByteArrayOutputStream()
            try { bitmap.eraseColor(color); bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bytes) }
            finally { bitmap.recycle() }
            return templatePageFromImage(android.util.Base64.encodeToString(bytes.toByteArray(), android.util.Base64.NO_WRAP), PAGE_HEIGHT / PAGE_WIDTH)
        }
        firstTemplate = template(android.graphics.Color.YELLOW)
        CustomTemplateStore(File(directory, "templates")).add("Two-page template", listOf(firstTemplate, template(android.graphics.Color.BLUE)))
        instrumentation.runOnMainSync {
            androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).forEach {
                    it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            notes = NoteViewModel(app); store.put("notes", notes)
        }
        compose.waitUntil(15000) { notes.ready && notes.customTemplates.size == 1 }
        compose.runOnIdle {
            notes.createNotebook("Template scope test")
            repeat(3) { index ->
                if (index > 0) notes.addPage()
                notes.add(Ink(listOf(InkPoint(.2f,.3f), InkPoint(.6f,.5f)), 0xFF123456.toInt() + index, 4f))
            }
            notes.goToPage(1)
        }
    }
    @After fun close() {
        compose.waitUntil(15000) { !notes.operationBusy && !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { store.clear() }
        app.cleanPreferences(); directory.deleteRecursively()
    }
    private fun showTemplates() {
        compose.setContent { var open by remember { mutableStateOf(true) }; MaterialTheme {
            if (open) TemplateDialog(notes) { open = false }
            else TextButton(onClick = { open = true }) { Text("Open template") }
        } }
        compose.waitUntil(15000) {
            runCatching { compose.onAllNodesWithText("Template").fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
        }
    }
    @Test fun templateRulingUsesZeroToHundredWithoutChangingExistingPaperOnOpen() {
        val before = notes.notebook
        showTemplates()
        for (label in listOf("Ruling spacing", "Ruling thickness")) {
            val range = compose.onNodeWithContentDescription(label).assertIsDisplayed().fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo]
            assertEquals(0f..100f, range.range)
        }
        compose.onNodeWithText("Apply to current page").performClick()
        compose.runOnIdle { assertEquals(before, notes.notebook) }
        compose.onNodeWithText("Open template").performClick()
        compose.onNodeWithContentDescription("Ruling spacing").performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(0f) }
        compose.onNodeWithContentDescription("Ruling thickness").performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(100f) }
        compose.onNodeWithText("Ruling spacing: 0%").assertIsDisplayed()
        compose.onNodeWithText("Ruling thickness: 100%").assertIsDisplayed()
        compose.onNodeWithText("Apply to current page").performClick()
        compose.runOnIdle {
            assertEquals(.5f, notes.document.paperStyle.spacing, 0f)
            assertEquals(4f, notes.document.paperStyle.lineWidth, 0f)
            assertEquals(before.pages[0], notes.notebook.pages[0]); assertEquals(before.pages[2], notes.notebook.pages[2])
            assertEquals(before.page.strokes, notes.document.strokes)
            notes.undo(); assertEquals(before, notes.notebook)
        }
    }
    @Test fun paperSettingsUseTheSameScaleAndApplyOppositeEndpoints() {
        val before = notes.notebook
        compose.setContent { var open by remember { mutableStateOf(true) }; MaterialTheme {
            if (open) PaperStyleDialog(notes) { open = false }
        } }
        compose.waitUntil(15000) {
            runCatching { compose.onAllNodesWithText("Paper settings").fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
        }
        val spacing = compose.onNodeWithContentDescription("Ruling spacing").performScrollTo()
        assertEquals(0f..100f, spacing.fetchSemanticsNode().config[
            androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo].range)
        spacing.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(100f) }
        val thickness = compose.onNodeWithContentDescription("Ruling thickness").performScrollTo()
        assertEquals(0f..100f, thickness.fetchSemanticsNode().config[
            androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo].range)
        thickness.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(0f) }
        compose.onNodeWithText("Apply to current page").performClick()
        compose.runOnIdle {
            assertEquals(3f, notes.document.paperStyle.spacing, 0f)
            assertEquals(.25f, notes.document.paperStyle.lineWidth, 0f)
            assertEquals(before.pages[0], notes.notebook.pages[0]); assertEquals(before.pages[2], notes.notebook.pages[2])
            notes.undo(); assertEquals(before, notes.notebook)
        }
    }
    @Test fun allPagesActionIsVisibleAndPreservesInkWithOneUndo() {
        val before = notes.notebook
        showTemplates()
        compose.onNodeWithContentDescription(PageTemplate.LINED.label).performScrollTo().performClick()
        compose.onNodeWithContentDescription("Template apply options").assertIsDisplayed()
        val bitmap = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        try { File(instrumentation.targetContext.cacheDir, "template-all-pages.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        } } finally { bitmap.recycle() }
        compose.onNodeWithContentDescription("Template apply options").performClick()
        compose.onNodeWithText("Apply to all pages").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertTrue(notes.notebook.pages.all { it.template == PageTemplate.LINED })
            assertEquals(before.pages.map { it.strokes }, notes.notebook.pages.map { it.strokes })
            notes.undo(); assertEquals(before, notes.notebook)
        }

        compose.onNodeWithText("Open template").performClick()
        compose.onNodeWithContentDescription(PageTemplate.GRID.label).performScrollTo().performClick()
        compose.onNodeWithText("Apply to all pages").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(notes.notebook.pages.all { it.template == PageTemplate.GRID }) }

        compose.onNodeWithText("Open template").performClick()
        compose.onNodeWithContentDescription(PageTemplate.LINED.label).performScrollTo().performClick()
        compose.onNodeWithContentDescription("Template apply options").performClick()
        compose.onNodeWithText("Apply to current page").performClick()
        compose.runOnIdle {
            assertEquals(listOf(PageTemplate.GRID, PageTemplate.LINED, PageTemplate.GRID), notes.notebook.pages.map { it.template })
        }
        compose.onNodeWithText("Open template").performClick()
        compose.onNodeWithText("Apply to current page").assertIsDisplayed()
    }
    @Test fun primaryButtonStillAppliesOnlyToTheCurrentPage() {
        val before = notes.notebook
        showTemplates()
        compose.onNodeWithContentDescription(PageTemplate.LINED.label).performScrollTo().performClick()
        compose.onNodeWithText("Apply to current page").performClick()
        compose.runOnIdle {
            assertEquals(PageTemplate.LINED, notes.notebook.pages[1].template)
            assertEquals(before.pages[0], notes.notebook.pages[0]); assertEquals(before.pages[2], notes.notebook.pages[2])
        }
    }
    @Test fun multiPageCustomTemplateCanApplyItsFirstPageToWholeNotebookWithoutAddingPages() {
        val before = notes.notebook
        showTemplates()
        compose.onNodeWithText("Custom").performClick()
        compose.onNodeWithContentDescription("Two-page template").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Template apply options").performClick()
        compose.onNodeWithText("Apply to all pages").performClick()
        compose.waitUntil(15000) { !notes.operationBusy }
        compose.runOnIdle {
            assertEquals(before.pages.size, notes.notebook.pages.size)
            assertTrue(notes.notebook.pages.all { it.templateBackground?.image == firstTemplate.templateBackground?.image })
            assertEquals(before.pages.map { it.strokes }, notes.notebook.pages.map { it.strokes.filterNot(Ink::isBackground) })
            notes.undo(); assertEquals(before, notes.notebook)
        }
    }
    private class IsolatedApplication(private val context: Context, private val directory: File) : Application() {
        private val prefix = "template-scope-${UUID.randomUUID()}-"
        private val names = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir(): File = directory
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            names += prefix + name; return context.getSharedPreferences(prefix + name, mode)
        }
        fun cleanPreferences() { names.forEach(context::deleteSharedPreferences) }
    }
}
