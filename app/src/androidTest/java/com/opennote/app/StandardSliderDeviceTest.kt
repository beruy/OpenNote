package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.math.roundToInt
import org.junit.*
import org.junit.Assert.*

class StandardSliderDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val models = ViewModelStore()
    private lateinit var notes: NoteViewModel
    private lateinit var app: IsolatedApplication
    private lateinit var directory: File

    @Before fun setup() {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_WAKEUP")).use { it.readBytes() }
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(),"standard-slider-").toFile()
        app = IsolatedApplication(instrumentation.targetContext,directory)
        instrumentation.runOnMainSync {
            androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(
                androidx.test.runner.lifecycle.Stage.RESUMED).forEach { it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            notes = NoteViewModel(app); models.put("notes",notes)
        }
        compose.waitUntil(15000) { notes.ready }
        compose.runOnIdle { notes.createNotebook("Slider test") }
    }
    @After fun cleanup() {
        compose.waitUntil(15000) { !notes.operationBusy && !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { models.clear() }
        app.clean(); directory.deleteRecursively()
    }
    private fun show(content: @Composable () -> Unit) {
        compose.setContent { MaterialTheme { content(); Text("Slider test host") } }
        compose.waitUntil(15000) { runCatching { compose.onAllNodesWithText("Slider test host").fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false) }
    }
    private fun assertAllRanges() {
        val sliders = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).fetchSemanticsNodes()
        assertTrue("No sliders found",sliders.isNotEmpty())
        sliders.forEach { assertEquals(0f..100f,it.config[SemanticsProperties.ProgressBarRangeInfo].range) }
    }
    private fun progress(label: String, value: Float) = compose.onNodeWithContentDescription(label)
        .performSemanticsAction(SemanticsActions.SetProgress) { it(value) }

    @Test fun nativeUnitsAndSeekTimesAreNormalizedAndZeroDurationIsDisabled() {
        val ranges = listOf(4f..40f,-180f..180f,0f..120000f,.3f.. .91f)
        val values = ranges.map { mutableFloatStateOf((it.start+it.endInclusive)/2) }
        show { Column {
            ranges.forEachIndexed { index, range -> StandardSlider(values[index].floatValue,{values[index].floatValue=it},
                modifier=Modifier.semantics { contentDescription="Control $index" },valueRange=range) }
            StandardSlider(0f,{},Modifier.semantics { contentDescription="Empty media" },valueRange=0f..0f)
        } }
        assertAllRanges()
        ranges.forEachIndexed { index, range ->
            progress("Control $index",0f); compose.runOnIdle { assertEquals(range.start,values[index].floatValue,0f) }
            progress("Control $index",100f); compose.runOnIdle { assertEquals(range.endInclusive,values[index].floatValue,0f) }
        }
        progress("Control 2",75f); compose.runOnIdle { assertEquals(90000f,values[2].floatValue,0f) }
        compose.onNodeWithContentDescription("Empty media").assertIsNotEnabled()
    }

    @Test fun exportScaleShowsZeroToHundredAndKeepsPhysicalOutputAndOriginalPage() {
        var exported: ExportOptions? = null
        val original = notes.notebook
        show { CompositionLocalProvider(LocalFileActions provides FileActions({},{},{},{},{},exportWith={exported=it})) {
            ExportDialog(notes) {}
        } }
        assertAllRanges()
        compose.onNodeWithText("33%").assertExists()
        progress("Page scale",0f)
        compose.onNodeWithText("0%").assertExists()
        compose.onNodeWithText("${(original.page.pageSize.widthMm*.5f).roundToInt()} × ${(original.page.pageSize.heightMm*.5f).roundToInt()} mm").assertExists()
        compose.onAllNodesWithText("Export").onLast().performClick()
        compose.runOnIdle { assertEquals(.5f,exported!!.scale,0f); assertSame(original,notes.notebook) }
        progress("Page scale",100f)
        compose.onNodeWithText("100%").assertExists()
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
            try { File(instrumentation.targetContext.cacheDir,"all-sliders-export.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
            } } finally { bitmap.recycle() }
        }
        compose.onAllNodesWithText("Export").onLast().performClick()
        compose.runOnIdle { assertEquals(2f,exported!!.scale,0f); assertSame(original,notes.notebook) }
    }

    @Test fun eraserAndHighlighterPanelsKeepTheirNativeLimitsWithoutChangingInkOnOpen() {
        var highlighter by mutableStateOf(false)
        val original = notes.document
        show { if (highlighter) HighlighterOptionsDialog(notes) {} else EraserOptionsDialog(notes) {} }
        assertAllRanges(); compose.runOnIdle { assertSame(original,notes.document) }
        val eraser = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).onFirst()
        eraser.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        compose.runOnIdle { assertEquals(4f,notes.eraserSize,0f) }
        eraser.performSemanticsAction(SemanticsActions.SetProgress) { it(100f) }
        compose.runOnIdle { assertEquals(40f,notes.eraserSize,0f); highlighter=true }
        assertAllRanges()
        val thickness = compose.onNodeWithContentDescription("Highlighter thickness")
        thickness.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        compose.runOnIdle {
            assertEquals(1f, notes.highlighterWidthSetting, 0f)
            assertSame(original, notes.document)
        }
        thickness.performSemanticsAction(SemanticsActions.SetProgress) { it(100f) }
        compose.runOnIdle {
            assertEquals(10f, notes.highlighterWidthSetting, 0f)
            assertSame(original, notes.document)
        }
    }

    @Test fun customHueAndOpacityUseNormalizedRangesAndPreserveColorChannels() {
        var applied = 0
        show { CustomInkColorDialog(0xFFFF0000.toInt(),true,{}, {applied=it}) }
        assertAllRanges()
        progress("Hue",25f)
        progress("Opacity",0f)
        compose.onNodeWithText("0%").assertExists()
        compose.onNodeWithText("Apply").performClick()
        compose.runOnIdle { assertEquals(3,applied ushr 24); assertTrue(android.graphics.Color.green(applied)>250) }
        progress("Opacity",100f)
        compose.onNodeWithText("Apply").performClick()
        compose.runOnIdle { assertEquals(255,applied ushr 24) }
    }

    private class IsolatedApplication(private val context: Context,private val directory: File):Application() {
        private val prefix="standard-slider-${UUID.randomUUID()}-"
        private val names=mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir():File=directory
        override fun getNoBackupFilesDir():File=File(directory,"no-backup").apply { mkdirs() }
        override fun getSharedPreferences(name:String,mode:Int):SharedPreferences {
            names+=prefix+name; return context.getSharedPreferences(prefix+name,mode)
        }
        fun clean(){names.forEach(context::deleteSharedPreferences)}
    }
}
