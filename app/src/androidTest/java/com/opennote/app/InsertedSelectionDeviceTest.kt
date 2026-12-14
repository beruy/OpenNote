package com.opennote.app

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.*
import org.junit.Assert.*

/** Real editor, isolated library/preferences, no cloud account or personal notebook. */
class InsertedSelectionDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val store = ViewModelStore()
    private lateinit var notes: NoteViewModel
    private lateinit var directory: File
    private lateinit var app: TestApplication
    private lateinit var image: Ink
    private lateinit var uri: android.net.Uri

    @Before fun setup() {
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "placed-").toFile()
        app = TestApplication(instrumentation.targetContext, directory)
        instrumentation.runOnMainSync { notes = NoteViewModel(app); store.put("notes", notes) }
        compose.waitUntil(15000) { notes.ready }
        val file = File(File(app.cacheDir,"shared").apply { mkdirs() }, "placed-${UUID.randomUUID()}.png")
        val bitmap = Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.BLUE)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }; bitmap.recycle()
        uri = FileProvider.getUriForFile(instrumentation.targetContext, "${instrumentation.targetContext.packageName}.files", file)
        image = NoteFiles.image(app, uri).copy(points = objectPoints(.35f,.4f,.55f,.6f))
        compose.runOnIdle {
            notes.createNotebook("Placed objects test"); notes.openNotebook(notes.library.selectedId!!)
            notes.selectStylusOnly(false); notes.selectPalmRejection(false)
            notes.selectContinuousPages(false)
        }
        compose.setContent { MaterialTheme { WithFileActions(notes) { NotebookWorkspace(notes) } } }
        instrumentation.runOnMainSync {
            androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).forEach {
                    it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
        }
        compose.onNodeWithContentDescription("Note page").assertExists()
    }

    @After fun cleanup() {
        compose.waitUntil(15000) { !notes.operationBusy && !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { store.clear() }
        app.clearPreferences(); directory.deleteRecursively()
    }

    private fun seedClipboardAndLibrary() {
        compose.runOnIdle {
            notes.add(image); notes.select(setOf(notes.document.strokes.lastIndex))
            notes.copySelection(); notes.saveSelectionToLibrary("Placed picture")
            notes.select(emptySet()); notes.dismissOperation()
        }
    }

    private fun verifyPlacement(label: String = "image", imageMenu: Boolean = true, insert: () -> Unit) {
        compose.runOnIdle { notes.editorToolState.value = EditorTool.PEN; insert() }
        compose.waitUntil(15000) { !notes.operationBusy && notes.placedSelectionActive }
        compose.runOnIdle {
            assertEquals(EditorTool.LASSO, notes.editorToolState.value)
            assertTrue(notes.selection.isNotEmpty())
        }
        if (imageMenu) compose.onNodeWithContentDescription("Image opacity").assertIsDisplayed()
        val before = notes.document.strokes
        val bounds = selectionBounds(before, notes.selection)!!
        val view = notes.viewportState.value
        val center = view.toScreen(InkPoint((bounds.minX+bounds.maxX)*view.pageSize.width/2,
            (bounds.minY+bounds.maxY)*view.pageSize.height/2))
        compose.onNodeWithContentDescription("Note page").performTouchInput {
            down(Offset(center.x,center.y)); moveBy(Offset(24f,24f),100); up()
        }
        compose.runOnIdle {
            assertTrue(notes.placedSelectionActive)
            assertEquals(before.size, notes.document.strokes.size)
            assertNotEquals(before,notes.document.strokes)
        }
        val beforeResize=notes.document.strokes
        val resizeBox=selectionBounds(beforeResize,notes.selection)!!
        val corner=view.toScreen(InkPoint(resizeBox.maxX*view.pageSize.width,resizeBox.maxY*view.pageSize.height))
        val pad=8f*instrumentation.targetContext.resources.displayMetrics.density
        compose.onNodeWithContentDescription("Note page").performTouchInput {
            down(Offset(corner.x+pad,corner.y+pad)); moveBy(Offset(-48f,-48f),150); up()
        }
        compose.runOnIdle {
            assertTrue(notes.placedSelectionActive)
            assertNotEquals("$label: resize handle did not change the object",beforeResize,notes.document.strokes)
        }
        val beforeDismiss = notes.document.strokes
        val box=selectionBounds(notes.document.strokes,notes.selection)!!
        val free=listOf(InkPoint(.03f,.97f),InkPoint(.97f,.97f),InkPoint(.03f,.1f),InkPoint(.97f,.1f)).first {
            it.x < box.minX-.05f || it.x > box.maxX+.05f || it.y < box.minY-.05f || it.y > box.maxY+.05f
        }
        val blank=view.toScreen(InkPoint(free.x*view.pageSize.width,free.y*view.pageSize.height))
        compose.onNodeWithContentDescription("Note page").performTouchInput { click(Offset(blank.x,blank.y)) }
        compose.runOnIdle {
            assertTrue("$label: empty tap did not clear selection", notes.selection.isEmpty()); assertFalse(notes.placedSelectionActive)
            assertEquals(EditorTool.PEN,notes.editorToolState.value)
            assertEquals(beforeDismiss,notes.document.strokes)
        }
    }

    @Test fun pasteHistoryLibraryGalleryRecentStickerAndExternalImageKeepTheirMenus() {
        seedClipboardAndLibrary()
        verifyPlacement("selection paste") { notes.pasteSelection() }
        verifyPlacement("clipboard history") { notes.insertClipboardElement(0) }
        verifyPlacement("library") { notes.insertLibraryElement(0) }
        verifyPlacement("gallery") { notes.importImage(uri) }
        verifyPlacement("recent picture") { notes.insertImageAgain(image) }
        verifyPlacement("sticker") { notes.insertSticker(builtInStickers.first().id) }
        verifyPlacement("external image") { notes.importExternal(externalClip(ClipData.newUri(app.contentResolver,"test image",uri),"image/png")!!,false) }
    }

    @Test fun deviceClipboardImageIsSelectedAndClipboardIsRestored() {
        val clipboard=app.getSystemService(ClipboardManager::class.java)!!
        var previous: ClipData?=null
        compose.runOnIdle { previous=clipboard.primaryClip }
        try {
            verifyPlacement {
                clipboard.setPrimaryClip(ClipData.newUri(app.contentResolver,"test image",uri))
                notes.pasteDeviceClipboard()
            }
        } finally {
            instrumentation.runOnMainSync {
                previous?.let(clipboard::setPrimaryClip) ?: if (android.os.Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip()
                else clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        }
    }

    @Test fun toolAndPanelButtonsDismissButObjectMenuKeepsSelection() {
        compose.runOnIdle { notes.insertImageAgain(image) }
        compose.onNodeWithContentDescription("Image opacity").performClick()
        compose.runOnIdle { assertTrue(notes.placedSelectionActive); assertTrue(notes.selection.isNotEmpty()) }
        // A fresh insertion replaces the contextual popup without sending a global Back event.
        compose.runOnIdle { notes.insertImageAgain(image) }
        compose.onNodeWithContentDescription("Highlighter").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { assertFalse(notes.placedSelectionActive); assertTrue(notes.selection.isEmpty()); assertEquals(EditorTool.HIGHLIGHTER,notes.editorToolState.value) }
        compose.runOnIdle {
            notes.editorToolState.value=EditorTool.PEN; notes.insertImageAgain(image)
            notes.selectEraserAutoReturn(true)
        }
        compose.onNodeWithContentDescription("Eraser").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { assertEquals(EditorTool.ERASER,notes.editorToolState.value); assertFalse(notes.placedSelectionActive) }
        val view=notes.viewportState.value
        val empty=view.toScreen(InkPoint(.03f*view.pageSize.width,.97f*view.pageSize.height))
        compose.onNodeWithContentDescription("Note page").performTouchInput { click(Offset(empty.x,empty.y)) }
        compose.runOnIdle { assertEquals(EditorTool.PEN,notes.editorToolState.value) }
        compose.runOnIdle { notes.editorToolState.value=EditorTool.PEN; notes.insertImageAgain(image) }
        compose.onNodeWithContentDescription("Insert image").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { assertFalse(notes.placedSelectionActive); assertTrue(notes.selection.isEmpty()); assertEquals(EditorTool.PEN,notes.editorToolState.value) }
    }

    @Test fun undoPageChangeAndExistingLassoEndPlacementNormally() {
        compose.runOnIdle {
            notes.editorToolState.value=EditorTool.LASSO; notes.insertImageAgain(image)
            notes.dismissPlacedSelection(); assertEquals(EditorTool.LASSO,notes.editorToolState.value)
            notes.editorToolState.value=EditorTool.PEN; notes.insertImageAgain(image)
            notes.undo(); assertFalse(notes.placedSelectionActive); assertTrue(notes.selection.isEmpty())
            notes.insertImageAgain(image); notes.deleteSelection()
            assertFalse(notes.placedSelectionActive); assertEquals(EditorTool.PEN,notes.editorToolState.value)
            notes.insertImageAgain(image); notes.insertPage(1,PageTemplate.BLANK)
            assertFalse(notes.placedSelectionActive); assertTrue(notes.selection.isEmpty())
        }
    }

    @Test fun pastedShapesAndMixedObjectsUseTheirMatchingMenus() {
        val spec=ShapeSpec(ShapeKind.TRIANGLE,listOf(InkPoint(.3f,.35f),InkPoint(.6f,.65f)))
        compose.runOnIdle {
            notes.add(Ink(spec.outline(3f),0,3f,InkTool.SHAPE,spec))
            notes.select(setOf(0)); notes.copySelection(); notes.select(emptySet()); notes.pasteSelection()
        }
        compose.onNodeWithContentDescription("Border color").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("More").onLast().performClick()
        compose.onNodeWithText("Shape settings…").performClick()
        compose.onNodeWithText("Apply").performClick()
        compose.runOnIdle {
            assertTrue(notes.placedSelectionActive)
            assertEquals(EditorTool.LASSO,notes.editorToolState.value)
            assertTrue(notes.selection.isNotEmpty())
        }
        compose.runOnIdle {
            notes.dismissPlacedSelection()
            notes.add(image); notes.select(setOf(0,notes.document.strokes.lastIndex))
            notes.copySelection(); notes.select(emptySet()); notes.pasteSelection()
        }
        compose.onNodeWithContentDescription("Rotate 90°").assertIsDisplayed()
        compose.runOnIdle { assertEquals(2,notes.selection.size); assertTrue(notes.placedSelectionActive) }
    }

    private class TestApplication(context: Context,private val directory: File):Application() {
        private val prefix="placed-${UUID.randomUUID()}-"
        private val names=mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir()=directory
        override fun getSharedPreferences(name: String,mode: Int):SharedPreferences {
            names+=prefix+name; return baseContext.getSharedPreferences(prefix+name,mode)
        }
        fun clearPreferences() { names.forEach(baseContext::deleteSharedPreferences) }
    }
}
