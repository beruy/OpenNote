package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.geometry.Offset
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

class ScreenshotClipboardDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val store = ViewModelStore()
    private lateinit var notes: NoteViewModel
    private lateinit var directory: File
    private lateinit var app: IsolatedApplication
    private var oldClip: ClipData? = null
    private val manager get() = instrumentation.targetContext.getSystemService(ClipboardManager::class.java)

    @Before fun setup() {
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "screenshot-clipboard-").toFile()
        app = IsolatedApplication(instrumentation.targetContext, directory)
        instrumentation.runOnMainSync {
            oldClip = manager.primaryClip
            notes = NoteViewModel(app); store.put("notes", notes)
        }
        compose.waitUntil(15000) { notes.ready }
        compose.runOnIdle {
            notes.createNotebook("Screenshot test")
            notes.add(Ink(listOf(InkPoint(.4f,.4f), InkPoint(.6f,.6f)), 0x44123456, 4f))
            notes.select(setOf(0))
        }
    }
    @After fun close() {
        compose.waitUntil(15000) { !notes.operationBusy && !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync {
            store.clear()
            oldClip?.let(manager::setPrimaryClip) ?: run {
                if (android.os.Build.VERSION.SDK_INT >= 28) manager.clearPrimaryClip()
                else manager.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        }
        app.cleanPreferences(); directory.deleteRecursively()
    }
    private fun waitPreview() = compose.waitUntil(15000) { !notes.operationBusy && notes.screenshotPreview != null }

    @Test fun selectionScreenshotKeepsTheDrawnFreeformUntilTheSelectionMoves() {
        val triangle = listOf(InkPoint(.5f, .2f), InkPoint(.2f, .8f), InkPoint(.8f, .8f))
        compose.setContent { MaterialTheme { if (notes.screenshotRequest != null) ScreenshotDialog(notes) } }
        compose.runOnIdle { notes.select(setOf(0), triangle); notes.screenshotSelection(1f) }
        waitPreview()
        compose.runOnIdle { assertEquals(triangle, notes.screenshotRequest!!.originalOutline) }
        compose.onNodeWithText("Rectangle").performClick()
        waitPreview()
        compose.onNodeWithText("Freeform").performClick()
        waitPreview()
        compose.runOnIdle {
            assertEquals(triangle, notes.screenshotRequest!!.region.outline)
            notes.closeScreenshot()
            notes.transformSelection(.1f, 0f, 1f)
            notes.screenshotSelection(1f)
        }
        waitPreview()
        compose.runOnIdle {
            val region = notes.screenshotRequest!!.region
            assertNotEquals(triangle, region.outline)
            assertTrue(region.left > .45f)
        }
    }

    @Test fun screenshotSwitchesShapeCopiesToHistoryAndKeepsThePageUnchanged() {
        val before = notes.document
        val triangle = listOf(InkPoint(.5f,.2f), InkPoint(.2f,.8f), InkPoint(.8f,.8f))
        compose.setContent { MaterialTheme { if (notes.screenshotRequest != null) ScreenshotDialog(notes) } }
        compose.runOnIdle { notes.takeLassoScreenshot(triangle, 1f) }; waitPreview()
        compose.onNodeWithText("Rectangle").performClick(); waitPreview()
        compose.runOnIdle { assertEquals(4, notes.screenshotRequest!!.region.outline.size) }
        compose.onNodeWithText("Freeform").performClick(); waitPreview()
        compose.runOnIdle { assertEquals(triangle, notes.screenshotRequest!!.region.outline) }
        capture(compose.onNode(isDialog()), "time-saving-screenshot.png")
        compose.onNodeWithText("Copy").performClick()
        compose.waitUntil(15000) { !notes.operationBusy && notes.clipboardElements.isNotEmpty() }
        compose.runOnIdle {
            assertEquals("Screenshot", notes.clipboardElements.first().name)
            assertTrue(notes.clipboardElements.first().content.strokes.single().image.isNotEmpty())
            assertEquals(before, notes.document)
            assertTrue(notes.canPaste)
        }
        compose.onNodeWithText("Copied to clipboard").assertIsDisplayed()
    }

    @Test fun screenshotModeUsesLassoGestureWithoutSelectingOrEditingObjects() {
        compose.runOnIdle { notes.selectStylusOnly(false); notes.selectPalmRejection(false); notes.selectLassoScreenshot(true) }
        val before = notes.document
        compose.setContent { MaterialTheme {
            NoteCanvas(notes, EditorTool.LASSO, false, 3f, {}, Modifier.fillMaxSize().testTag("screenshot-canvas"))
        } }
        compose.onNodeWithTag("screenshot-canvas").performTouchInput {
            val a = Offset(width * .4f, height * .3f); val b = Offset(width * .6f, height * .7f)
            down(a); moveTo(Offset(b.x, a.y), 100); moveTo(b, 100); moveTo(Offset(a.x, b.y), 100); moveTo(a, 100); up()
        }
        waitPreview()
        compose.runOnIdle { assertTrue(notes.selection.isEmpty()); assertEquals(before, notes.document) }
    }

    @Test fun rectangleLassoKeepsItsInitialBoundsAndCanRestoreTheFreeformGesture() {
        compose.runOnIdle {
            notes.selectStylusOnly(false)
            notes.selectPalmRejection(false)
            notes.selectSelectionOptions(notes.selectionOptions.copy(rectangle = true))
            notes.selectLassoScreenshot(true)
        }
        compose.setContent { MaterialTheme {
            NoteCanvas(notes, EditorTool.LASSO, false, 3f, {}, Modifier.fillMaxSize().testTag("screenshot-canvas"))
            if (notes.screenshotRequest != null) ScreenshotDialog(notes)
        } }
        compose.onNodeWithTag("screenshot-canvas").performTouchInput {
            down(Offset(width * .44f, height * .34f))
            moveTo(Offset(width * .38f, height * .59f), 100)
            moveTo(Offset(width * .62f, height * .67f), 100)
            up()
        }
        waitPreview()
        val initial = compose.runOnIdle {
            assertTrue(notes.screenshotRectangle)
            notes.screenshotRequest!!.region
        }
        compose.onNodeWithText("Freeform").performClick()
        waitPreview()
        compose.runOnIdle {
            val request = notes.screenshotRequest!!
            assertEquals(request.originalOutline, request.region.outline)
            assertTrue(request.region.left < initial.left)
            assertTrue(request.region.width > initial.width)
        }
        compose.onNodeWithText("Rectangle").performClick()
        waitPreview()
        compose.runOnIdle { assertEquals(initial, notes.screenshotRequest!!.region) }
    }

    @Test fun clipboardTabKeepsItemsInLibraryAndClearsOnlyAppHistory() {
        compose.runOnIdle { notes.copySelection() }
        compose.setContent { MaterialTheme { LibraryPanel(notes, Modifier.fillMaxHeight().testTag("clipboard-panel"), {}, {}, {}, null) } }
        compose.onNodeWithText("Clipboard").performClick()
        compose.onNodeWithContentDescription("Clipboard item 1: Copied selection").assertExists()
        val before = notes.document.strokes
        compose.onNodeWithContentDescription("Quick paste clipboard item 1").performClick()
        compose.runOnIdle { assertEquals(before.size * 2, notes.document.strokes.size); notes.undo(); assertEquals(before, notes.document.strokes) }
        compose.onNodeWithText("Keep").performClick()
        compose.runOnIdle { assertEquals(1, notes.libraryElements.size) }
        capture(compose.onNodeWithTag("clipboard-panel"), "time-saving-clipboard.png")
        compose.onNodeWithText("Clear clipboard history").performClick()
        compose.runOnIdle { assertTrue(notes.clipboardElements.isEmpty()); assertFalse(notes.canPaste); assertEquals(1, notes.libraryElements.size) }
    }

    @Test fun deviceClipboardIsReadIntoPreviewOnlyAndHistorySurvivesReload() {
        val before = notes.document
        compose.setContent { MaterialTheme { LibraryPanel(notes, Modifier.fillMaxHeight(), {}, {}, {}, null) } }
        compose.runOnIdle { manager.setPrimaryClip(ClipData.newPlainText("Test", "Hücre ve anatomy notes")) }
        compose.onNodeWithText("Clipboard").performClick()
        compose.runOnIdle { assertTrue(notes.clipboardElements.isEmpty()) }
        compose.onNodeWithText("Read device clipboard").performClick()
        compose.waitUntil(15000) { !notes.operationBusy && notes.clipboardElements.isNotEmpty() }
        compose.runOnIdle { assertEquals(before, notes.document); assertTrue(notes.libraryElements.isEmpty()) }
        compose.waitUntil(15000) { runCatching { File(directory,"clipboard-history.onel").inputStream().use(ElementLibraryCodec::read).size == 1 }.getOrDefault(false) }
        lateinit var restored: NoteViewModel
        compose.runOnIdle { restored = NoteViewModel(app); store.put("restored", restored) }
        compose.waitUntil(15000) { restored.ready && restored.clipboardElements.size == 1 }
        compose.runOnIdle { assertEquals("Hücre ve anatomy notes", restored.clipboardElements.single().content.strokes.single().text); assertTrue(restored.canPaste) }
    }

    private fun capture(node: SemanticsNodeInteraction, name: String) {
        val bitmap = node.captureToImage().asAndroidBitmap()
        try { File(instrumentation.targetContext.cacheDir, name).outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        } } finally { bitmap.recycle() }
    }
    private class IsolatedApplication(private val context: Context, private val directory: File) : Application() {
        private val prefix = "screenshot-clipboard-${UUID.randomUUID()}-"
        private val names = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir(): File = directory
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            names += prefix + name; return context.getSharedPreferences(prefix + name, mode)
        }
        fun cleanPreferences() { names.forEach(context::deleteSharedPreferences) }
    }
}
