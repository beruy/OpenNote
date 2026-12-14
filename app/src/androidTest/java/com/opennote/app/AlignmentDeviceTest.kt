package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.*
import org.junit.Assert.*

/** Geometry gestures and settings run in a disposable local library without cloud authorization. */
class AlignmentDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val models = ViewModelStore()
    private lateinit var app: IsolatedApplication
    private lateinit var directory: File
    private lateinit var notes: NoteViewModel
    private var density = 1f

    @Before fun setup() {
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "alignment-").toFile()
        app = IsolatedApplication(instrumentation.targetContext, directory)
        LibraryStore(File(directory, "library")).write(NotebookLibrary(
            listOf(NamedNotebook("alignment", "Alignment regression", Notebook())), "alignment"))
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).forEach {
                it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                it.requestedOrientation = if (InstrumentationRegistry.getArguments().getString("orientation") == "landscape")
                    ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            notes = NoteViewModel(app); models.put("notes", notes)
        }
        compose.waitUntil(15000) { notes.ready }
        compose.runOnIdle { notes.selectPalmRejection(false); notes.selectStylusOnly(false) }
    }

    @After fun cleanup() {
        compose.waitUntil(15000) { !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { models.clear() }
        app.clean(); directory.deleteRecursively()
    }

    private fun rectangle(a: InkPoint, b: InkPoint): Ink {
        val spec = ShapeSpec(ShapeKind.RECTANGLE, listOf(a,b))
        return Ink(spec.outline(2f, notes.document.pageSize), 0xFF142233.toInt(), 2f, InkTool.SHAPE, spec)
    }

    private fun objects(text: Boolean = false) {
        compose.runOnIdle {
            notes.add(if (text) Ink(objectPoints(.15f,.15f,.35f,.3f), 0xFF142233.toInt(), 20f, InkTool.TEXT, text = "Move me")
                else rectangle(InkPoint(.15f,.15f),InkPoint(.35f,.3f)))
            notes.add(rectangle(InkPoint(.65f,.5f),InkPoint(.85f,.65f)))
            notes.select(setOf(0)); notes.selectMaintainAspectRatio(false)
        }
    }

    private fun canvas(tool: EditorTool = EditorTool.LASSO, kind: ShapeKind = ShapeKind.LINE) {
        compose.setContent { MaterialTheme {
            density = LocalDensity.current.density
            NoteCanvas(notes,tool,false,3f,{},Modifier.fillMaxSize().testTag("alignment-paper"),shapeKind = kind)
        } }
        compose.waitUntil(15000) { runCatching {
            compose.onAllNodesWithTag("alignment-paper").fetchSemanticsNodes().isNotEmpty()
        }.getOrDefault(false) }
        compose.waitUntil(15000) { notes.viewportState.value.width > 0f && notes.viewportState.value.height > 0f }
        compose.waitForIdle()
    }

    private fun screen(x: Float, y: Float): Offset = notes.viewportState.value.let { view ->
        view.toScreen(InkPoint(x*view.pageSize.width,y*view.pageSize.height)).let { Offset(it.x,it.y) }
    }

    private fun orange(left: Float, top: Float, right: Float, bottom: Float): Int {
        val image = compose.onNodeWithTag("alignment-paper").captureToImage().asAndroidBitmap()
        try {
            val a = screen(left,top); val b = screen(right,bottom)
            var count = 0
            for (y in a.y.toInt().coerceAtLeast(0)..b.y.toInt().coerceAtMost(image.height-1))
                for (x in a.x.toInt().coerceAtLeast(0)..b.x.toInt().coerceAtMost(image.width-1)) {
                    val pixel = image.getPixel(x,y)
                    if (android.graphics.Color.red(pixel)>220 && android.graphics.Color.green(pixel) in 85..160 && android.graphics.Color.blue(pixel)<90) count++
                }
            return count
        } finally { image.recycle() }
    }

    private fun screenshot(name: String) {
        compose.waitForIdle(); Thread.sleep(300)
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
            try { File(instrumentation.targetContext.cacheDir,"alignment-$name.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG,100,it)
            } } finally { bitmap.recycle() }
        }
    }

    @Test fun movingRectangleDrawsAGuideAcrossTheGapAndClearsItOnRelease() {
        objects(); canvas()
        val from = screen(.25f,.225f); val to = screen(.25f,.574f)
        compose.onNodeWithTag("alignment-paper").performTouchInput { down(from); moveTo(to,150) }
        assertTrue("The guide must bridge the objects, beyond the old short tick",orange(.4f,.49f,.6f,.66f)>10)
        screenshot("move")
        compose.onNodeWithTag("alignment-paper").performTouchInput { up() }
        assertEquals(0,orange(.4f,.49f,.6f,.66f))
        compose.runOnIdle { assertEquals(.5f,selectionBounds(notes.document.strokes,setOf(0))!!.minY,.0005f) }
    }

    @Test fun resizingRectangleCornerDrawsAGuideAlongTheTargetsEdge() {
        objects(); canvas()
        val from = screen(.35f,.3f); val to = screen(.648f,.498f)
        compose.onNodeWithTag("alignment-paper").performTouchInput { down(from); moveTo(to,150) }
        assertTrue("A dashed guide must continue along the target edge",orange(.648f,.54f,.652f,.62f)>5)
        screenshot("resize")
        compose.onNodeWithTag("alignment-paper").performTouchInput { up() }
        compose.runOnIdle {
            val bounds=selectionBounds(notes.document.strokes,setOf(0))!!
            assertEquals(.65f,bounds.maxX,.0005f);assertEquals(.5f,bounds.maxY,.0005f)
        }
    }

    @Test fun objectCornerResizeUsesTheSameTargetsWithoutChangingTheFixedCorner() {
        objects(text = true); canvas()
        val from = screen(.35f,.3f)+Offset(8f*density,8f*density)
        val delta = screen(.648f,.498f)-screen(.35f,.3f)
        compose.onNodeWithTag("alignment-paper").performTouchInput { down(from); moveTo(from+delta,150) }
        assertTrue(orange(.648f,.54f,.652f,.62f)>5)
        compose.onNodeWithTag("alignment-paper").performTouchInput { up() }
        compose.runOnIdle {
            val bounds=selectionBounds(notes.document.strokes,setOf(0))!!
            assertEquals(.15f,bounds.minX,.0005f);assertEquals(.15f,bounds.minY,.0005f)
            assertEquals(.65f,bounds.maxX,.0005f);assertEquals(.5f,bounds.maxY,.0005f)
        }
    }

    @Test fun shapeDrawingUsesPaperIntersectionsAndHonoursTheGridSwitch() {
        compose.runOnIdle {
            notes.applyPaper(PageTemplate.GRID,PaperStyle(),false,PageSize(1000f,1000f))
            notes.selectSnapToAngle(false); notes.selectSnapToAspectRatio(false)
        }
        canvas(EditorTool.SHAPE)
        val from=screen(.239f,.241f);val to=screen(.481f,.433f)
        compose.onNodeWithTag("alignment-paper").performTouchInput { down(from);moveTo(to,150);up() }
        compose.runOnIdle {
            val controls=notes.document.strokes.single().shape!!.controls
            assertEquals(.24f,controls.first().x,.0005f);assertEquals(.24f,controls.first().y,.0005f)
            assertEquals(.48f,controls.last().x,.0005f);assertEquals(.432f,controls.last().y,.0005f)
            notes.selectSnapToPaperGrid(false);notes.select(emptySet())
        }
        val freeFrom=screen(.332f,.6f);val freeTo=screen(.673f,.697f)
        compose.onNodeWithTag("alignment-paper").performTouchInput { down(freeFrom);moveTo(freeTo,150);up() }
        compose.runOnIdle { assertEquals(.332f,notes.document.strokes.last().shape!!.controls.first().x,.0005f) }
    }

    @Test fun paperGridSettingIsRelevantAndSurvivesAViewModelRestart() {
        compose.runOnIdle { notes.applyPaper(PageTemplate.GRID,PaperStyle(),false) }
        compose.setContent { MaterialTheme { Column { ShapeDrawingTools(notes) {} } } }
        compose.waitUntil(15000) { runCatching {
            compose.onAllNodesWithContentDescription("Snap to paper grid").fetchSemanticsNodes().isNotEmpty()
        }.getOrDefault(false) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Snap to paper grid").assertIsOn().performClick().assertIsOff()
        compose.onNodeWithText("Hold the S Pen button to place freely.").assertIsDisplayed()
        compose.runOnIdle { notes.applyPaper(PageTemplate.LINED,PaperStyle(),false) }
        compose.onNodeWithContentDescription("Snap to paper grid").assertDoesNotExist()
        compose.waitUntil(15000) { !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { models.clear();notes=NoteViewModel(app);models.put("notes",notes) }
        compose.waitUntil(15000) { notes.ready }
        compose.runOnIdle { assertFalse(notes.snapToPaperGrid) }
    }

    private fun stylusGesture(from: Offset, moves: List<Pair<Offset,Int>>, held: ((Int)->Unit)? = null) {
        val root=compose.onNodeWithTag("alignment-paper").fetchSemanticsNode().boundsInWindow
        assertTrue("Stylus start must be on the laid-out page: $from, ${notes.viewportState.value}",
            notes.viewportState.value.contains(InkPoint(from.x,from.y)))
        val downTime=SystemClock.uptimeMillis()
        fun send(action: Int, at: Offset, buttons: Int) {
            val properties=MotionEvent.PointerProperties().apply { id=0;toolType=MotionEvent.TOOL_TYPE_STYLUS }
            val coords=MotionEvent.PointerCoords().apply { x=at.x+root.left;y=at.y+root.top;pressure=1f;size=1f }
            val event=MotionEvent.obtain(downTime,SystemClock.uptimeMillis(),action,1,arrayOf(properties),arrayOf(coords),
                0,buttons,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
            try { assertTrue(instrumentation.uiAutomation.injectInputEvent(event,true)) } finally { event.recycle() }
            compose.waitForIdle()
        }
        send(MotionEvent.ACTION_DOWN,from,moves.first().second)
        var released = false
        try {
            moves.forEachIndexed { index,(at,buttons) -> send(MotionEvent.ACTION_MOVE,at,buttons);held?.invoke(index) }
            send(MotionEvent.ACTION_UP,moves.last().first,moves.last().second)
            released = true
        } finally { if (!released) runCatching { send(MotionEvent.ACTION_CANCEL,moves.last().first,0) } }
    }

    @Test fun stylusButtonDisablesAlignmentAndReleaseRestoresItInTheSameGesture() {
        objects();canvas()
        val to=screen(.25f,.574f)
        stylusGesture(screen(.25f,.225f), listOf(to to 0,(to+Offset(1f,0f)) to MotionEvent.BUTTON_STYLUS_PRIMARY,to to 0)) { index ->
            val pixels=orange(.4f,.49f,.6f,.66f)
            if(index==1) assertEquals(0,pixels) else assertTrue("Snapping must return when the button is released",pixels>10)
        }
        compose.runOnIdle { assertTrue(notes.shapeSnapAlign);assertTrue(notes.snapToPaperGrid) }
    }

    @Test fun stylusButtonAlsoDisablesAngleSnaps() {
        canvas(EditorTool.SHAPE)
        stylusGesture(screen(.2f,.2f),listOf(screen(.599f,.203f) to MotionEvent.BUTTON_STYLUS_PRIMARY))
        compose.runOnIdle {
            val end=notes.document.strokes.single().shape!!.controls.last()
            assertEquals(.203f,end.y,.0005f)
        }
        stylusGesture(screen(.2f,.55f),listOf(screen(.599f,.553f) to 0))
        compose.runOnIdle { assertEquals(.55f,notes.document.strokes.last().shape!!.controls.last().y,.0005f) }
    }

    @Test fun stylusButtonAlsoDisablesSquareAspectSnaps() {
        compose.runOnIdle { notes.applyPaper(PageTemplate.BLANK,PaperStyle(),false,PageSize(1000f,1000f)) }
        canvas(EditorTool.SHAPE,ShapeKind.RECTANGLE)
        stylusGesture(screen(.15f,.15f),listOf(screen(.29f,.295f) to MotionEvent.BUTTON_STYLUS_PRIMARY))
        compose.runOnIdle {
            val controls=notes.document.strokes.single().shape!!.controls
            assertEquals(.29f,controls.last().x,.0005f);assertEquals(.295f,controls.last().y,.0005f)
        }
        stylusGesture(screen(.65f,.65f),listOf(screen(.79f,.795f) to 0))
        compose.runOnIdle {
            val controls=notes.document.strokes.last().shape!!.controls
            assertEquals(controls.last().x-controls.first().x,controls.last().y-controls.first().y,.0005f)
        }
    }

    @Test fun normalContinuousPagesKeepTheAddPageIndicatorInsideSystemBars() {
        var safeTop=0;var safeBottom=0;var windowHeight=0
        compose.setContent { MaterialTheme {
            val currentDensity=LocalDensity.current
            safeTop=WindowInsets.safeDrawing.getTop(currentDensity)
            safeBottom=WindowInsets.safeDrawing.getBottom(currentDensity)
            windowHeight=LocalWindowInfo.current.containerSize.height
            Scaffold { padding -> ContinuousPageSheets(notes.notebook,0,true,false,"alignment",{}, {_,_->},
                Modifier.fillMaxSize().padding(padding)) { _,modifier -> Box(modifier.background(Color.White)) } }
        } }
        compose.waitUntil(15000) { runCatching {
            compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty()
        }.getOrDefault(false) }
        repeat(3) { compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() } }
        val indicator=compose.onNodeWithText("Pull up to add page").assertIsDisplayed().fetchSemanticsNode().boundsInWindow
        assertTrue("The normal indicator must stay below the status bar",indicator.top>=safeTop)
        assertTrue("The normal indicator must stay above navigation",indicator.bottom<=windowHeight-safeBottom)
        screenshot("continuous")
    }

    private class IsolatedApplication(private val context:Context,private val directory:File):Application() {
        private val prefix="alignment-${UUID.randomUUID()}-";private val names=mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir()=directory
        override fun getNoBackupFilesDir()=File(directory,"no-backup").apply { mkdirs() }
        override fun getSharedPreferences(name:String,mode:Int):SharedPreferences {
            names+=prefix+name;return context.getSharedPreferences(prefix+name,mode)
        }
        fun clean() { names.forEach(context::deleteSharedPreferences) }
    }
}
