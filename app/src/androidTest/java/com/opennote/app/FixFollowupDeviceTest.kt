package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.*
import org.junit.Assert.*

/** Only a disposable library and isolated preferences are used; no Drive authorization is supplied. */
class FixFollowupDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val models = ViewModelStore()
    private lateinit var app: IsolatedApplication
    private lateinit var directory: File
    private lateinit var notes: NoteViewModel

    @Before fun setup() {
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "fix-followup-").toFile()
        app = IsolatedApplication(instrumentation.targetContext, directory)
        val pages = List(91) { NoteDocument(strokes = listOf(Ink(
            listOf(InkPoint(.7f,.1f), InkPoint(.95f,.1f)), 0xFF123456.toInt(), 10f))) }
        LibraryStore(File(directory, "library")).write(NotebookLibrary(
            listOf(NamedNotebook("test", "Overview regression", Notebook(pages, 89))), "test"))
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).forEach {
                it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                it.requestedOrientation = if (InstrumentationRegistry.getArguments().getString("orientation") == "landscape")
                    ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            notes = NoteViewModel(app); models.put("notes", notes)
        }
        compose.waitUntil(15000) { notes.ready }
    }

    @After fun cleanup() {
        compose.waitUntil(15000) { !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { models.clear() }
        app.clean(); directory.deleteRecursively()
    }

    private fun show(content: @Composable () -> Unit) {
        compose.setContent { MaterialTheme { content() } }
        compose.waitForIdle()
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        // Platform dialog window animations run outside Compose's test clock.
        Thread.sleep(300)
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
            try { File(instrumentation.targetContext.cacheDir, "fix-followup-$name.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            } } finally { bitmap.recycle() }
        }
    }

    @Test fun lastRowAndBookmarkActionsStayInsideTheOverview() {
        show { WithFileActions(notes) { PageOverviewScreen(notes) } }
        compose.onNodeWithContentDescription("Page 90 thumbnail").assertIsDisplayed()
        compose.onNodeWithContentDescription("Page 90 actions").assertIsDisplayed()
        compose.onNodeWithContentDescription("Page 91 actions").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(90)
        val panel = compose.onNodeWithContentDescription("Page overview").getUnclippedBoundsInRoot()
        for (number in 90..91) {
            val thumbnail = compose.onNodeWithContentDescription("Page $number thumbnail").getUnclippedBoundsInRoot()
            val bookmark = compose.onNodeWithContentDescription("Bookmark page $number")
            val bounds = bookmark.getUnclippedBoundsInRoot()
            assertTrue(bounds.top >= thumbnail.bottom)
            assertTrue("Bookmark bounds: $bounds", bounds.right - bounds.left >= 48.dp && bounds.bottom - bounds.top >= 48.dp)
            // Window coordinates converted to dp can differ by a floating-point rounding error.
            assertTrue("Bottom content padding: ${panel.bottom - bounds.bottom}", bounds.bottom <= panel.bottom - 12.dp + .01.dp)
        }
        compose.onNodeWithContentDescription("Bookmark page 90").performClick()
        compose.onNodeWithContentDescription("Remove bookmark from page 90").assertIsDisplayed().assertIsSelected().performClick()
        compose.onNodeWithContentDescription("Bookmark page 90").assertIsDisplayed()
        screenshot("overview")
        compose.onNodeWithContentDescription("Select pages").performClick()
        compose.onNodeWithContentDescription("Bookmark page 90").assertDoesNotExist()
        compose.runOnIdle { assertFalse(notes.notebook.pages[89].bookmarked) }
    }

    @Test fun highlighterPreviewChangesDuringDragAndSavesOnlyOnRelease() {
        show { HighlighterOptionsDialog(notes) {} }
        val original = notes.highlighterWidthSetting
        val prefs = app.getSharedPreferences("editor_preferences", Context.MODE_PRIVATE)
        var writes = 0
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == "highlighter_width") writes++ }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        try {
            val slider = compose.onNodeWithContentDescription("Highlighter thickness").performScrollTo()
            slider.performTouchInput {
                down(Offset(width * .3f, height / 2f))
                moveTo(Offset(width * .6f, height / 2f), 100)
                moveTo(Offset(width * .95f, height / 2f), 100)
            }
            compose.runOnIdle { assertEquals(original, notes.highlighterWidthSetting, 0f); assertEquals(0, writes) }
            compose.onNodeWithText("Thickness: 100%").assertExists()
            slider.performTouchInput { up() }
            compose.runOnIdle { assertEquals(10f, notes.highlighterWidthSetting, 0f); assertEquals(1, writes) }
            compose.onNodeWithContentDescription("Decrease").performClick()
            compose.runOnIdle { assertEquals(9f, notes.highlighterWidthSetting, 0f); assertEquals(2, writes) }
            compose.onNodeWithContentDescription("Increase").performClick()
            compose.runOnIdle { assertEquals(10f, notes.highlighterWidthSetting, 0f); assertEquals(3, writes) }
        } finally { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    @Test fun otherFractionalHeightDialogsKeepTheirBottomControlsVisible() {
        var fonts by mutableStateOf(true)
        show { if (fonts) FontPicker(TextFont.entries.first(), {}, {}) else WithFileActions(notes) { TemplateDialog(notes) {} } }
        compose.onNodeWithContentDescription("Close fonts").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("Choose font ${TextFont.entries.last().label}"))
        compose.onNodeWithContentDescription("Choose font ${TextFont.entries.last().label}").assertIsDisplayed()
        screenshot("fonts")
        compose.runOnIdle { fonts = false }
        compose.onNodeWithText("Apply to current page").assertIsDisplayed()
        screenshot("templates")
    }

    private class IsolatedApplication(private val context: Context, private val directory: File) : Application() {
        private val prefix = "fix-followup-${UUID.randomUUID()}-"
        private val names = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir(): File = directory
        override fun getNoBackupFilesDir(): File = File(directory, "no-backup").apply { mkdirs() }
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            names += prefix + name
            return context.getSharedPreferences(prefix + name, mode)
        }
        fun clean() { names.forEach(context::deleteSharedPreferences) }
    }
}
