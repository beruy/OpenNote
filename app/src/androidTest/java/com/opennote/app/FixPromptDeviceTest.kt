package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import org.junit.*
import org.junit.Assert.*

class FixPromptDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    private val models=ViewModelStore()
    private lateinit var app: IsolatedApplication
    private lateinit var directory: File
    private lateinit var notes: NoteViewModel
    private fun ink()=Ink(listOf(InkPoint(.25f,.5f),InkPoint(.7f,.5f)),0xFF123456.toInt(),4f)

    @Before fun setup() {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_WAKEUP")).use { it.readBytes() }
        directory=Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(),"fix-prompt-").toFile()
        app=IsolatedApplication(instrumentation.targetContext,directory)
        instrumentation.runOnMainSync {
            androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(
                androidx.test.runner.lifecycle.Stage.RESUMED).forEach { it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            notes=NoteViewModel(app);models.put("notes",notes)
        }
        compose.waitUntil(15000) { notes.ready }
        compose.runOnIdle { notes.createNotebook("Fix regression") }
    }
    @After fun cleanup() {
        compose.waitUntil(15000) { !notes.operationBusy && !notes.cloudBusy && !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { models.clear() }
        app.clean();directory.deleteRecursively()
    }
    private fun show(content:@Composable ()->Unit) {
        compose.setContent { MaterialTheme { content();Text("Fix test host") } }
        compose.waitUntil(15000) { runCatching { compose.onAllNodesWithText("Fix test host").fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false) }
    }

    @Test fun zoomWritingAppendsTheHeldStrokeAfterAnIncomingPageUpdate() {
        compose.runOnIdle { notes.selectStylusOnly(false);notes.selectHoldToShape(false);notes.selectAutoShapes(false) }
        show { ZoomWritingPanel(notes,EditorTool.PEN) }
        compose.onNodeWithTag("zoom writing canvas").performTouchInput { down(Offset(width*.2f,height*.5f));moveTo(Offset(width*.4f,height*.5f),32) }
        val peer=ink().copy(color=0xFFFF0000.toInt())
        compose.runOnIdle { notes.add(peer) }
        compose.onNodeWithTag("zoom writing canvas").performTouchInput { moveTo(Offset(width*.6f,height*.5f),32);up() }
        compose.runOnIdle { assertEquals(2,notes.document.strokes.size);assertEquals(peer,notes.document.strokes.first()) }
    }

    @Test fun watercolorShadingCannotEraseInkOnTheMainCanvas() {
        compose.runOnIdle {
            notes.selectPenStyle(PenStyle.WATERCOLOR);notes.selectScribbleToErase(true)
            notes.selectStylusOnly(false);notes.add(ink())
        }
        show { NoteCanvas(notes,EditorTool.PEN,false,3f,{},Modifier.fillMaxSize().testTag("main canvas")) }
        val positions=List(16) { index -> InkPoint(if(index%2==0) .3f else .65f,.49f+index*.001f) }
        assertTrue(isScribble(positions,notes.document.pageSize))
        val view=notes.viewportState.value
        compose.onNodeWithTag("main canvas").performTouchInput {
            fun at(p:InkPoint):Offset { val screen=view.toScreen(InkPoint(p.x*view.pageSize.width,p.y*view.pageSize.height));return Offset(screen.x,screen.y) }
            down(at(positions.first()));positions.drop(1).forEach { moveTo(at(it),16) };up()
        }
        compose.runOnIdle { assertEquals(2,notes.document.strokes.size);assertEquals(ink(),notes.document.strokes.first());assertEquals(PenStyle.WATERCOLOR,notes.document.strokes.last().penStyle) }
    }

    @Test fun oilShadingCannotEraseInkInZoomWriting() {
        compose.runOnIdle { notes.selectPenStyle(PenStyle.OIL);notes.selectScribbleToErase(true);notes.selectStylusOnly(false);notes.add(ink()) }
        show { ZoomWritingPanel(notes,EditorTool.PEN) }
        compose.onNodeWithTag("zoom writing canvas").performTouchInput {
            down(Offset(width*.2f,height*.5f))
            repeat(16) { moveTo(Offset(width*(if(it%2==0) .7f else .2f),height*(.5f+it*.001f)),16) };up()
        }
        compose.runOnIdle { assertEquals(2,notes.document.strokes.size);assertEquals(ink(),notes.document.strokes.first());assertEquals(PenStyle.OIL,notes.document.strokes.last().penStyle) }
    }

    @Test fun brushPanelDoesNotOfferScribbleErasing() {
        compose.runOnIdle { notes.selectPenStyle(PenStyle.OIL) }
        show { PenPanel(notes,emptyList(),{}, {}) }
        compose.onNodeWithText("Scribble to erase").assertDoesNotExist()
        compose.onNodeWithText("Hold to draw shape").assertDoesNotExist()
    }

    @Test fun favoritesAndShapeDefaultsSurviveAViewModelRestart() {
        compose.runOnIdle {
            for(style in listOf(PenStyle.NATURAL,PenStyle.OIL)) {
                notes.selectPenStyle(style)
                repeat(9) { notes.selectPenColor(0xFF000000.toInt()+it);notes.savePenPreset() }
            }
            assertEquals(16,notes.penPresets.size)
            notes.selectShapeDefaults(ShapeKind.SPIRAL,.73f,cornersForSpiralTurns(6),.4f)
        }
        compose.waitUntil(15000) { !notes.status.startsWith("Saving") }
        val expected=notes.penPresets
        instrumentation.runOnMainSync { models.clear();notes=NoteViewModel(app);models.put("notes",notes) }
        compose.waitUntil(15000) { notes.ready }
        compose.runOnIdle {
            assertEquals(expected,notes.penPresets);assertEquals(ShapeKind.SPIRAL,notes.shapeKind)
            assertEquals(.73f,notes.shapeDetail,0f);assertEquals(cornersForSpiralTurns(6),notes.shapeCorners);assertEquals(.4f,notes.shapeRotation,0f)
        }
    }

    @Test fun formatFailureStopsPollingAndRetriesOnlyAfterManualOrLocalChange() {
        compose.waitUntil(15000) { !notes.status.startsWith("Saving") }
        val attempts=AtomicInteger()
        val cloud=object:CloudLibraryStore {
            override fun findLibrary()=CloudFile("future-library",1)
            override fun readLibrary(file:CloudFile):NotebookLibrary {
                val cause = if (attempts.incrementAndGet()==2) java.io.UTFDataFormatException("Invalid stored text")
                    else IllegalArgumentException("Unsupported note version")
                throw CloudLibraryFormatException(cause)
            }
            override fun writeLibrary(expected:CloudFile?,library:NotebookLibrary)=error("Unexpected upload")
        }
        compose.runOnIdle { notes.cloudStoreFactory={_,_->cloud};notes.onAppForeground();notes.onCloudAuthorized("test") }
        compose.waitUntil(15000) { notes.cloudStatus.contains("unsupported or invalid") }
        Thread.sleep(2600)
        compose.runOnIdle { notes.onAppForeground();assertEquals(1,attempts.get());notes.syncNow() }
        compose.waitUntil(15000) { attempts.get()==2 && !notes.cloudBusy }
        Thread.sleep(2600)
        compose.runOnIdle { assertEquals(2,attempts.get()) }
        compose.runOnIdle { notes.add(ink()) }
        compose.waitUntil(15000) { attempts.get()==3 && !notes.cloudBusy }
        assertEquals(1,notes.document.strokes.size)
    }

    @Test fun localValidationFailureKeepsAutomaticBackoffRetry() {
        compose.waitUntil(15000) { !notes.status.startsWith("Saving") }
        val snapshot = notes.library
        val attempts = AtomicInteger()
        val cloud = object : CloudLibraryStore {
            override fun findLibrary() = CloudFile("retry-library", 1)
            override fun readLibrary(file: CloudFile): NotebookLibrary {
                if (attempts.incrementAndGet() == 1) throw IllegalArgumentException("Local validation failed")
                return snapshot
            }
            override fun writeLibrary(expected: CloudFile?, library: NotebookLibrary) = CloudFile("retry-library", 2)
        }
        compose.runOnIdle { notes.cloudStoreFactory = { _,_ -> cloud }; notes.onAppForeground(); notes.onCloudAuthorized("test") }
        compose.waitUntil(15000) { attempts.get() >= 2 && !notes.cloudBusy }
        compose.runOnIdle { assertFalse(notes.cloudStatus.contains("unsupported or invalid")) }
    }

    @Test fun switchingArcKindsKeepsSweepAndClosingDirtyDraftAsksBeforeDiscard() {
        var applied:Pair<ShapeKind,Float>?=null
        var open by mutableStateOf(true)
        show { if(open) ShapePanel(ShapeKind.ARC,ShapeStyle(),null,.73f,5,0f,{open=false},{kind,_,detail,_,_->applied=kind to detail;open=false}) }
        compose.onNodeWithContentDescription("Arc",useUnmergedTree=true).performClick()
        compose.onNodeWithContentDescription("Close shape panel").performClick()
        compose.onNodeWithText("Discard changes?").assertIsDisplayed()
        compose.onNodeWithText("Keep editing").performClick()
        compose.onNodeWithText("Use shape").performClick()
        compose.runOnIdle { val result=requireNotNull(applied);assertEquals(ShapeKind.OPEN_ARC,result.first);assertEquals(.73f,result.second,0f) }
    }

    @Test fun dirtyDraftCanBeDiscardedWithoutApplyingAndUnchangedDraftClosesImmediately() {
        var open by mutableStateOf(true)
        var applied=false
        show { if(open) ShapePanel(ShapeKind.RECTANGLE,ShapeStyle(),null,.5f,5,0f,{open=false},{_,_,_,_,_->applied=true}) }
        compose.onNodeWithContentDescription("Close shape panel").performClick()
        compose.onNodeWithText("Discard changes?").assertDoesNotExist()
        compose.runOnIdle { assertFalse(open);open=true }
        compose.onNodeWithContentDescription("Star",useUnmergedTree=true).performClick()
        compose.onNodeWithContentDescription("Close shape panel").performClick()
        compose.onNodeWithText("Discard").performClick()
        compose.runOnIdle { assertFalse(open);assertFalse(applied) }
    }

    @Test fun hexFieldFiltersInvalidCharactersAndShowsIncompleteInput() {
        var applied:ShapeStyle?=null
        show { ShapePanel(ShapeKind.RECTANGLE,ShapeStyle(),null,.5f,5,0f,{}, {_,style,_,_,_->applied=style}) }
        compose.onNodeWithContentDescription("Border color").performScrollTo().performClick()
        compose.onNodeWithText("Custom RGB (hex)").performTextReplacement("zz12c")
        compose.onNodeWithText("Enter six hexadecimal digits.").assertExists()
        compose.onNodeWithText("Custom RGB (hex)").performTextReplacement("1a?b2c3")
        compose.onNodeWithText("1AB2C3").assertExists()
        // Dismiss only the color popup, then apply the shape draft.
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        androidx.test.espresso.Espresso.pressBack()
        compose.onNodeWithText("Custom RGB (hex)").assertDoesNotExist()
        compose.onNodeWithText("Use shape").performClick()
        compose.runOnIdle { assertEquals(0xFF1AB2C3.toInt(),applied!!.border) }
    }

    @Test fun translucentFountainJoinDoesNotDarkenAndCalligraphyTapHasNibArea() {
        val stroke=Ink(listOf(InkPoint(.2f,.2f),InkPoint(.5f,.8f),InkPoint(.8f,.2f)),0x70000000,30f)
        val bytes=ByteArrayOutputStream().also { NoteFiles.exportPng(NoteDocument(strokes=listOf(stroke),pageSize=PageSize(1000f,1000f)),it) }.toByteArray()
        val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size)
        try {
            val pixels=IntArray(bitmap.width*bitmap.height);bitmap.getPixels(pixels,0,bitmap.width,0,0,bitmap.width,bitmap.height)
            assertTrue(pixels.minOf { android.graphics.Color.red(it) }>=141)
        } finally { bitmap.recycle() }
        val tap=stroke.copy(points=listOf(InkPoint(.5f,.5f)),penStyle=PenStyle.CALLIGRAPHY,color=0xFF000000.toInt())
        val tapBytes=ByteArrayOutputStream().also { NoteFiles.exportPng(NoteDocument(strokes=listOf(tap),pageSize=PageSize(1000f,1000f)),it) }.toByteArray()
        val nib=BitmapFactory.decodeByteArray(tapBytes,0,tapBytes.size)
        try {
            var dark=0
            for(y in nib.height/2-30..nib.height/2+30) for(x in nib.width/2-30..nib.width/2+30) if(android.graphics.Color.red(nib.getPixel(x,y))<100) dark++
            assertTrue("A calligraphy tap needs a filled nib, not a thin tick",dark>100)
        } finally { nib.recycle() }
    }

    private class IsolatedApplication(private val context:Context,private val directory:File):Application() {
        private val prefix="fix-prompt-${UUID.randomUUID()}-";private val names=mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir()=directory
        override fun getNoBackupFilesDir()=File(directory,"no-backup").apply { mkdirs() }
        override fun getSharedPreferences(name:String,mode:Int):SharedPreferences { names+=prefix+name;return context.getSharedPreferences(prefix+name,mode) }
        fun clean(){names.forEach(context::deleteSharedPreferences)}
    }
}
