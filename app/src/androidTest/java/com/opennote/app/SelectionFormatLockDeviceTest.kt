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

class SelectionFormatLockDeviceTest {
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
            notes.createNotebook("Selection format test"); notes.openNotebook(notes.library.selectedId!!)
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

    private fun screen(x: Float,y: Float): Offset {
        val v=notes.viewportState.value
        val p=v.toScreen(InkPoint(x*v.pageSize.width,y*v.pageSize.height))
        return Offset(p.x,p.y)
    }
    private fun rectangle(left: Float,right: Float): Ink {
        val spec=ShapeSpec(ShapeKind.RECTANGLE,listOf(InkPoint(left,.3f),InkPoint(right,.4f)))
        return Ink(spec.outline(2f,notes.document.pageSize),0xff000000.toInt(),2f,InkTool.SHAPE,spec)
    }
    @Test fun mixedShapeThicknessChangesBothShapesOnlyAndOneUndoRestores() {
        var before=emptyList<Ink>()
        compose.runOnIdle {
            notes.add(rectangle(.2f,.3f)); notes.add(rectangle(.5f,.6f))
            notes.add(Ink(listOf(InkPoint(.2f,.5f),InkPoint(.3f,.55f)),0,2f))
            notes.select(setOf(0,1,2)); notes.editorToolState.value=EditorTool.LASSO
            before=notes.document.strokes
        }
        compose.onNodeWithContentDescription("Shape style").performClick()
        compose.onNodeWithContentDescription("Shape thickness").performScrollTo().performTouchInput { click(Offset(center.x*1.6f,center.y)) }
        compose.runOnIdle {
            assertTrue("Widths after slider click: ${notes.document.strokes.map { it.width }}",notes.document.strokes.take(2).all { it.width>2f })
            assertEquals(before[2],notes.document.strokes[2]); assertEquals(setOf(0,1,2),notes.selection)
            notes.undo(); assertEquals(before,notes.document.strokes)
            notes.select(setOf(0,1,2))
            notes.restyleSelectedShapes { it.copy(line=ShapeLineStyle.DASHED,border=0xffff0000.toInt()) }
            assertTrue(notes.document.strokes.take(2).all { ShapeStyle.from(it).line==ShapeLineStyle.DASHED })
            assertEquals(before[2],notes.document.strokes[2]); notes.undo(); assertEquals(before,notes.document.strokes)
        }
    }
    @Test fun lockedImageTapOffersUnlockAndUndoRelocks() {
        compose.runOnIdle { notes.add(image.copy(locked=true)); notes.editorToolState.value=EditorTool.LASSO }
        compose.onNodeWithContentDescription("Note page").performTouchInput { click(screen(.45f,.5f)) }
        compose.runOnIdle { assertEquals(0,notes.unlockOffer); assertTrue(notes.selection.isEmpty()) }
        compose.onNodeWithText("Unlock").performClick()
        compose.runOnIdle {
            assertFalse(notes.document.strokes[0].locked); assertEquals(setOf(0),notes.selection)
            notes.undo(); assertTrue(notes.document.strokes[0].locked)
        }
    }
    @Test fun lassoReportsSkippedLocksAndUnlockAddsThemToSelection() {
        compose.runOnIdle {
            notes.add(image.copy(locked=true))
            notes.add(Ink(listOf(InkPoint(.6f,.5f),InkPoint(.65f,.55f)),0,2f))
            notes.editorToolState.value=EditorTool.LASSO
        }
        compose.onNodeWithContentDescription("Note page").performTouchInput {
            down(screen(.25f,.3f)); moveTo(screen(.75f,.3f),100); moveTo(screen(.75f,.7f),100)
            moveTo(screen(.25f,.7f),100); moveTo(screen(.25f,.3f),100); up()
        }
        compose.onNodeWithText("1 locked object not selected").assertIsDisplayed()
        compose.onNodeWithText("Unlock").performClick()
        compose.runOnIdle { assertEquals(setOf(0,1),notes.selection); assertFalse(notes.document.strokes[0].locked) }
    }
    @Test fun unlockModeOnlyUnlocksChosenObjectAndCancelDoesNothing() {
        compose.runOnIdle {
            notes.add(image.copy(points=objectPoints(.2f,.4f,.35f,.55f),locked=true))
            notes.add(image.copy(points=objectPoints(.55f,.4f,.7f,.55f),locked=true))
            notes.startUnlockMode()
        }
        compose.onNodeWithContentDescription("Note page").performTouchInput { click(screen(.275f,.475f)) }
        compose.runOnIdle { assertEquals(setOf(0),notes.unlockChoices) }
        compose.onNodeWithText("Unlock chosen").performClick()
        compose.runOnIdle {
            assertFalse(notes.document.strokes[0].locked); assertTrue(notes.document.strokes[1].locked)
            assertEquals(setOf(0),notes.selection); notes.undo()
            assertTrue(notes.document.strokes.all { it.locked }); notes.startUnlockMode()
        }
        compose.onNodeWithText("Select all").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle {
            assertNull(notes.unlockChoices); assertTrue(notes.document.strokes.all { it.locked })
            notes.unlockObjects(setOf(0,1)); notes.startUnlockMode()
            assertEquals("No locked objects on this page",notes.operationMessage)
        }
    }
    @Test fun draggedRectangleSnapsToHandwrittenGroundLine() {
        compose.runOnIdle {
            notes.applyPaper(PageTemplate.GRID,PaperStyle(),false,PageSize(1000f,1000f))
            notes.add(rectangle(.3f,.4f))
            notes.add(Ink(listOf(InkPoint(.1f,.52f),InkPoint(.35f,.52f),InkPoint(.6f,.52f)),0,2f))
            notes.select(setOf(0)); notes.editorToolState.value=EditorTool.LASSO
            notes.selectSnapObjectAlign(true); notes.selectSnapToPaperGrid(true)
        }
        compose.onNodeWithContentDescription("Note page").performTouchInput {
            down(screen(.35f,.35f)); moveTo(screen(.35f,.4699f),200); up()
        }
        compose.runOnIdle { assertEquals(.52f,selectionBounds(notes.document.strokes,setOf(0))!!.maxY,.003f) }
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
