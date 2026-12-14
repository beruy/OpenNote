package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.*
import org.junit.Assert.*

/** Drag previews and injected S Pen button events in an independent, disposable library. */
class EqualAlignmentDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val models = ViewModelStore()
    private lateinit var app: TemporaryApplication
    private lateinit var directory: File
    private lateinit var notes: NoteViewModel

    @Before fun setup() {
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "equal-guides-").toFile()
        app = TemporaryApplication(instrumentation.targetContext, directory)
        LibraryStore(File(directory, "library")).write(NotebookLibrary(
            listOf(NamedNotebook("equal", "Equal guides test", Notebook())), "equal"))
        instrumentation.runOnMainSync { notes = NoteViewModel(app); models.put("notes", notes) }
        compose.waitUntil(15000) { notes.ready }
        compose.runOnIdle {
            notes.selectPalmRejection(false); notes.selectStylusOnly(false)
            notes.selectMaintainAspectRatio(false); notes.selectShapeKeepAspect(false)
            notes.selectSnapObjectAlign(true); notes.selectShapeSnapAlign(true)
        }
    }

    @After fun cleanup() {
        compose.waitUntil(15000) { !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { models.clear() }
        app.clean()
        directory.deleteRecursively()
    }

    private fun rectangle(l: Float, t: Float, r: Float, b: Float): Ink {
        val spec = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(l,t), InkPoint(r,b)))
        return Ink(spec.outline(2f, notes.document.pageSize), 0xFF142233.toInt(), 2f, InkTool.SHAPE, spec)
    }

    private fun canvas(tool: EditorTool = EditorTool.LASSO) {
        compose.setContent { MaterialTheme {
            NoteCanvas(notes, tool, false, 3f, {}, Modifier.fillMaxSize().testTag("equal-paper"),
                shapeKind = ShapeKind.RECTANGLE)
        } }
        compose.waitUntil(15000) { notes.viewportState.value.width > 0f && notes.viewportState.value.height > 0f }
        compose.waitForIdle()
    }

    private fun screen(x: Float, y: Float): Offset = notes.viewportState.value.let { view ->
        view.toScreen(InkPoint(x*view.pageSize.width,y*view.pageSize.height)).let { Offset(it.x,it.y) }
    }

    private fun orange(l: Float, t: Float, r: Float, b: Float): Int {
        val image = compose.onNodeWithTag("equal-paper").captureToImage().asAndroidBitmap()
        try {
            val a = screen(l,t); val z = screen(r,b)
            var count = 0
            for (y in a.y.toInt().coerceAtLeast(0)..z.y.toInt().coerceAtMost(image.height-1))
                for (x in a.x.toInt().coerceAtLeast(0)..z.x.toInt().coerceAtMost(image.width-1)) {
                    val pixel = image.getPixel(x,y)
                    if (android.graphics.Color.red(pixel)>220 && android.graphics.Color.green(pixel) in 85..160 &&
                        android.graphics.Color.blue(pixel)<90) count++
                }
            return count
        } finally { image.recycle() }
    }

    private fun row() {
        compose.runOnIdle {
            notes.add(rectangle(.5f,.22f,.66f,.36f))
            notes.add(rectangle(.06f,.2f,.22f,.34f))
            notes.add(rectangle(.36f,.2f,.52f,.34f))
            notes.select(setOf(0))
        }
    }

    @Test fun draggingThreeRectanglesRepeatsTheGapAndClearsBothMarkersOnRelease() {
        row(); canvas()
        compose.onNodeWithTag("equal-paper").performTouchInput { down(screen(.58f,.29f)); moveTo(screen(.744f,.29f),150) }
        assertTrue("The established gap has a dimension marker", orange(.25f,.25f,.33f,.29f)>5)
        assertTrue("The moving gap has a dimension marker", orange(.55f,.26f,.63f,.30f)>5)
        compose.onNodeWithTag("equal-paper").performTouchInput { up() }
        assertEquals(0,orange(.25f,.25f,.33f,.29f))
        assertEquals(0,orange(.55f,.26f,.63f,.30f))
        compose.runOnIdle {
            assertEquals(.66f, selectionBounds(notes.document.strokes,setOf(0))!!.minX,.0005f)
            assertEquals(.14f,selectionBounds(notes.document.strokes,setOf(0))!!.minX-.52f,.0005f)
        }
    }

    @Test fun rectangleCornerMatchesWidthAndShowsEqualsOnBothObjectsUntilRelease() {
        compose.runOnIdle {
            notes.add(rectangle(.15f,.15f,.3f,.3f)); notes.add(rectangle(.65f,.55f,.85f,.72f))
            notes.select(setOf(0))
        }
        canvas()
        compose.onNodeWithTag("equal-paper").performTouchInput { down(screen(.3f,.3f));moveTo(screen(.348f,.32f),150) }
        assertTrue("The target width has an equals marker",orange(.72f,.51f,.78f,.55f)>5)
        assertTrue("The resized width has an equals marker",orange(.22f,.11f,.28f,.15f)>5)
        compose.onNodeWithTag("equal-paper").performTouchInput { up() }
        assertEquals(0,orange(.72f,.51f,.78f,.55f))
        compose.runOnIdle {
            val bounds = selectionBounds(notes.document.strokes,setOf(0))!!
            assertEquals(.2f,bounds.maxX-bounds.minX,.0005f)
            assertEquals(.15f,bounds.minX,.0005f)
        }
    }

    @Test fun snapToAlignSettingDisablesEqualSpacing() {
        row()
        compose.runOnIdle { notes.selectSnapObjectAlign(false) }
        canvas()
        compose.onNodeWithTag("equal-paper").performTouchInput { down(screen(.58f,.29f));moveTo(screen(.744f,.29f),150) }
        assertEquals(0,orange(.25f,.25f,.33f,.29f))
        compose.onNodeWithTag("equal-paper").performTouchInput { up() }
        compose.runOnIdle { assertEquals(.664f,selectionBounds(notes.document.strokes,setOf(0))!!.minX,.0005f) }
    }

    @Test fun penButtonHidesEqualMarkersAndReleasingItRestoresThemDuringTheDrag() {
        row(); canvas()
        val from = screen(.58f,.29f); val to = screen(.744f,.29f)
        stylusGesture(from, listOf(to to 0, (to+Offset(1f,0f)) to MotionEvent.BUTTON_STYLUS_PRIMARY, to to 0)) { index ->
            val count = orange(.25f,.25f,.33f,.29f)
            if (index == 1) assertEquals(0,count) else assertTrue("Equal guides follow the current pen button state",count>5)
        }
        assertEquals(0,orange(.25f,.25f,.33f,.29f))
        compose.runOnIdle { assertEquals(.66f,selectionBounds(notes.document.strokes,setOf(0))!!.minX,.0005f) }
    }

    @Test fun drawingANewShapeDoesNotShowEqualDimensionMarkers() {
        compose.runOnIdle { notes.add(rectangle(.65f,.55f,.85f,.72f)) }
        canvas(EditorTool.SHAPE)
        compose.onNodeWithTag("equal-paper").performTouchInput { down(screen(.15f,.15f));moveTo(screen(.348f,.32f),150) }
        assertEquals(0,orange(.72f,.51f,.78f,.55f))
        compose.onNodeWithTag("equal-paper").performTouchInput { up() }
    }

    private fun stylusGesture(from: Offset, moves: List<Pair<Offset,Int>>, held: (Int)->Unit) {
        val root = compose.onNodeWithTag("equal-paper").fetchSemanticsNode().boundsInWindow
        val downTime = SystemClock.uptimeMillis()
        fun send(action: Int, at: Offset, buttons: Int) {
            val properties = MotionEvent.PointerProperties().apply { id=0;toolType=MotionEvent.TOOL_TYPE_STYLUS }
            val coords = MotionEvent.PointerCoords().apply { x=at.x+root.left;y=at.y+root.top;pressure=1f;size=1f }
            val event = MotionEvent.obtain(downTime,SystemClock.uptimeMillis(),action,1,arrayOf(properties),arrayOf(coords),
                0,buttons,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
            try { assertTrue(instrumentation.uiAutomation.injectInputEvent(event,true)) } finally { event.recycle() }
            compose.waitForIdle()
        }
        send(MotionEvent.ACTION_DOWN,from,moves.first().second)
        var released = false
        try {
            moves.forEachIndexed { index,(at,buttons) -> send(MotionEvent.ACTION_MOVE,at,buttons);held(index) }
            send(MotionEvent.ACTION_UP,moves.last().first,moves.last().second)
            released = true
        } finally { if (!released) runCatching { send(MotionEvent.ACTION_CANCEL,moves.last().first,0) } }
    }

    private class TemporaryApplication(private val context: Context, private val directory: File): Application() {
        private val prefix = "equal-${UUID.randomUUID()}-"
        private val names = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir() = directory
        override fun getNoBackupFilesDir() = File(directory,"no-backup").apply { mkdirs() }
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            names += prefix+name
            return context.getSharedPreferences(prefix+name,mode)
        }
        fun clean() { names.forEach(context::deleteSharedPreferences) }
    }
}
