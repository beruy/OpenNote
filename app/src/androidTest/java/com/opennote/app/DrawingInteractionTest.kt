package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.view.WindowManager
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.math.PI
import kotlin.math.sin
import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Every view-model here uses isolated files and preferences, outside the user's library. */
class DrawingInteractionTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var notes: NoteViewModel
    private lateinit var directory: File
    private lateinit var application: TestApplication
    private val store = ViewModelStore()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    @Before fun initialize() {
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(),"organization-").toFile()
        application = TestApplication(instrumentation.targetContext,directory)
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).forEach {
                it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            notes = NoteViewModel(application);store.put("notes",notes)
        }
    }
    @After fun close() {
        compose.waitUntil(15000) { !notes.operationBusy && !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { store.clear() }
        application.cleanPreferences();directory.deleteRecursively()
    }
    private fun canvas(tool: EditorTool = EditorTool.PEN, stylusOnly: Boolean = false) {
        compose.setContent { MaterialTheme {
            var currentTool by remember { mutableStateOf(tool) }
            if (notes.ready) NoteCanvas(notes,currentTool,stylusOnly,3f,{},
                Modifier.fillMaxSize().testTag("paper"),shapeKind = ShapeKind.RECTANGLE, onToolChange = { currentTool = it })
        } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle { notes.createNotebook("Drawing test");notes.selectStylusOnly(stylusOnly);notes.selectPalmRejection(false);notes.selectHoldToShape(true) }
    }
    @Test fun stabilizedWritingCommitsOneStrokeAndUndoRedoPreservesIt() {
        canvas()
        compose.runOnIdle { notes.selectHoldToShape(false); notes.selectAutoShapes(false); notes.selectStabilization(5) }
        val view = notes.viewportState.value
        val positions = List(40) { i ->
            val p = view.toScreen(InkPoint((.2f+i*.012f)*view.pageSize.width,
                (.5f + if (i%2 == 0) .008f else -.008f)*view.pageSize.height))
            Offset(p.x,p.y)
        }
        compose.onNodeWithTag("paper").performTouchInput {
            down(positions.first())
            positions.drop(1).forEach { moveTo(it,16) }
        }
        compose.runOnIdle { assertTrue(notes.document.strokes.isEmpty()) }
        compose.onNodeWithTag("paper").performTouchInput { up() }
        compose.runOnIdle {
            val stroke = notes.document.strokes.single()
            assertEquals(InkTool.PEN,stroke.tool)
            assertTrue(stroke.points.size >= 30)
            assertTrue(stroke.points.drop(10).dropLast(10).all { kotlin.math.abs(it.y-.5f) < .004f })
            notes.undo(); assertTrue(notes.document.strokes.isEmpty())
            notes.redo(); assertEquals(stroke,notes.document.strokes.single())
        }
    }

    @Test fun heldTriangleCompletesBeforePenLift() {
        canvas()
        val v=listOf(InkPoint(.3f,.6f),InkPoint(.5f,.3f),InkPoint(.7f,.6f),InkPoint(.3f,.6f))
        drawHeld(v)
        compose.runOnIdle {
            val spec=notes.document.strokes.single().shape!!
            assertEquals(ShapeKind.POLYGON,spec.kind)
            assertEquals(3,spec.controls.size)
            assertEquals(1,spec.handles(3f,notes.document.pageSize).count { it.index < 0 })
        }
    }

    @Test fun shortSparsePenCurveCompletesOnHoldWithAutoEditOff() {
        canvas()
        compose.runOnIdle { notes.selectAutoShapes(false); notes.selectAutoEditPenShape(false) }
        val page = notes.document.pageSize
        drawHeld(List(4) { i ->
            val t = i / 3f
            page.control(InkPoint(300f + 60f * t, 500f + 72f * t * (1f - t)))
        }, stepsPerSegment = 1)
        compose.runOnIdle {
            assertEquals(ShapeKind.FREE_CURVE, notes.document.strokes.single().shape?.kind)
            assertTrue(notes.selection.isEmpty())
        }
    }

    @Test fun shapesToolCanStartDrawingOverACollapsedNotesHiddenCheckbox() {
        canvas(EditorTool.SHAPE)
        compose.runOnIdle {
            val size = notes.document.pageSize
            notes.add(stickyNote(InkPoint(.5f, .5f), size))
            val checkbox = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(.44f, .45f), InkPoint(.48f, .49f)))
            notes.add(Ink(checkbox.outline(3f, size), 0xFF18243B.toInt(), 3f, InkTool.SHAPE, checkbox))
            notes.toggleStickyFold(0)
        }
        val view = notes.viewportState.value
        fun screen(x: Float, y: Float) = view.toScreen(InkPoint(x * view.pageSize.width, y * view.pageSize.height)).let { Offset(it.x, it.y) }
        compose.onNodeWithTag("paper").performTouchInput { swipe(screen(.44f, .45f), screen(.56f, .54f), 300) }
        compose.runOnIdle {
            assertEquals(3, notes.document.strokes.size)
            assertEquals(setOf(1), hiddenByFoldedStickies(notes.document.strokes))
            assertEquals(setOf(2), notes.selection)
        }
    }

    @Test fun shapesToolMovesAnObjectAndSnapsWithoutSwitchingToLasso() {
        canvas(EditorTool.SHAPE)
        compose.runOnIdle {
            val page = notes.document.pageSize
            val first = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(.22f, .38f), InkPoint(.38f, .5f)))
            val target = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(.56f, .65f), InkPoint(.72f, .76f)))
            for (shape in listOf(first, target)) notes.add(Ink(shape.outline(4f, page), 0xFF18243B.toInt(), 4f, InkTool.SHAPE, shape))
            notes.selectSnapObjectAlign(true)
        }
        val view = notes.viewportState.value
        fun screen(x: Float, y: Float) = view.toScreen(InkPoint(x * view.pageSize.width, y * view.pageSize.height)).let { Offset(it.x, it.y) }
        val paper = compose.onNodeWithTag("paper")
        val before = notes.document
        paper.performTouchInput { click(screen(.3f, .38f)) }
        compose.runOnIdle { assertEquals(before, notes.document) }
        paper.performTouchInput { swipe(screen(.3f, .38f), screen(.643f, .38f), 300) }
        compose.runOnIdle {
            assertEquals(2, notes.document.strokes.size)
            val controls = notes.document.strokes.first().shape!!.controls
            assertEquals(.56f, controls.first().x, .0001f)
            assertEquals(.72f, controls.last().x, .0001f)
            notes.undo()
            assertEquals(before.strokes, notes.document.strokes)
        }
    }

    @Test fun imageSelectionCreatesAWebLinkAndReadingModeOpensItsConfirmation() {
        var tool by mutableStateOf(EditorTool.LASSO)
        var opened: String? = null
        compose.setContent { MaterialTheme {
            if (notes.ready) NoteCanvas(notes, tool, false, 3f, {}, Modifier.fillMaxSize().testTag("linked paper"), onOpenLink = { opened = it })
            notes.canvasLinkEdit?.let { CanvasLinkEditor(notes, it) }
        } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.createNotebook("Image link test")
            notes.add(Ink(objectPoints(.28f, .36f, .62f, .57f), 0, 1f, InkTool.IMAGE, image = "aW1n"))
            notes.select(setOf(0))
        }
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Create a link…").performClick()
        val field = compose.onNodeWithText("Web address")
        field.performTextInput("file:///local")
        compose.onNodeWithText("Save link").assertIsNotEnabled()
        val address = "https://example.org/linked-photo"
        field.performTextReplacement(address)
        compose.onNodeWithText("Save link").performClick()
        compose.runOnIdle {
            assertEquals(address, notes.document.strokes.single().linkUrl)
            notes.select(emptySet())
            tool = EditorTool.HAND
        }
        val view = notes.viewportState.value
        val point = view.toScreen(InkPoint(.44f * view.pageSize.width, .48f * view.pageSize.height))
        compose.onNodeWithTag("linked paper").performTouchInput { click(Offset(point.x, point.y)) }
        compose.runOnIdle { assertEquals(address, opened); notes.undo(); assertNull(notes.document.strokes.single().linkUrl) }
    }

    @Test fun visualCustomColorKeepsExistingOpacityAndAppliesOnlyAfterConfirmation() {
        var visible by mutableStateOf(true)
        var result: Int? = null
        compose.setContent { MaterialTheme {
            if (visible) CustomInkColorDialog(0x663864DE, allowOpacity = true, onDismiss = { visible = false }) {
                result = it; visible = false
            }
        } }
        compose.onNodeWithContentDescription("Color spectrum").performTouchInput { click(center) }
        compose.onNodeWithText("39%").assertIsDisplayed()
        compose.runOnIdle { assertNull(result) }
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertNull(result); visible = true }
        compose.onNodeWithText("RGB hex").performTextReplacement("1A2B3C")
        compose.onNodeWithContentDescription("Opacity").performSemanticsAction(SemanticsActions.SetProgress) { it(sliderPercent(.5f, 0.01f..1f)) }
        compose.onNodeWithText("Apply").performClick()
        compose.runOnIdle { assertEquals(0x801A2B3C.toInt(), result) }
    }

    @Test fun studyTapeHasIndependentColorAndCanStayFreehandOrStraightenOnHold() {
        canvas(EditorTool.TAPE)
        val blue = 0xFF367BE0.toInt()
        val vertices = listOf(InkPoint(.25f, .45f), InkPoint(.42f, .56f), InkPoint(.68f, .45f))
        compose.runOnIdle {
            notes.selectHighlighterColor(0x6633CC00)
            notes.selectTapeColor(blue)
            notes.selectTapePattern(StudyTapePattern.DIAGONAL)
            notes.selectTapeLineMode(TapeLineMode.FREEHAND)
        }
        drawHeld(vertices, stepsPerSegment = 6)
        compose.runOnIdle {
            val tape = notes.document.strokes.single()
            assertTrue(tape.isStudyTape)
            assertTrue(tape.points.maxOf { it.y } > .54f)
            assertEquals(blue, tape.color)
            assertEquals(0x6633CC00, notes.document.highlighterColor)
            assertEquals(StudyTapePattern.DIAGONAL, tape.studyTapePattern)
            notes.undo()
            notes.selectTapeLineMode(TapeLineMode.HOLD)
        }
        drawHeld(vertices, stepsPerSegment = 6)
        compose.runOnIdle {
            val tape = notes.document.strokes.single()
            assertEquals(2, tape.points.size)
            assertEquals(tape.points.first().y, tape.points.last().y, .001f)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun hardwareShortcutsUndoRedoAndStepThroughNotebookSearch() {
        compose.setContent { MaterialTheme { WithFileActions(notes) { NotebookWorkspace(notes) } } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.createNotebook("Keyboard test")
            notes.openNotebook(requireNotNull(notes.library.selectedId))
            notes.add(Ink(objectPoints(.2f, .3f, .7f, .4f), 0xFF18243B.toInt(), 20f, InkTool.TEXT, text = "Keyboard match one"))
            notes.addPage()
            notes.add(Ink(objectPoints(.2f, .3f, .7f, .4f), 0xFF18243B.toInt(), 20f, InkTool.TEXT, text = "Keyboard match two"))
        }
        fun send(node: SemanticsNodeInteraction, key: Key, shift: Boolean = false) = node.performKeyInput {
            keyDown(Key.CtrlLeft)
            if (shift) keyDown(Key.ShiftLeft)
            pressKey(key)
            if (shift) keyUp(Key.ShiftLeft)
            keyUp(Key.CtrlLeft)
        }
        send(compose.onRoot(), Key.Z)
        compose.runOnIdle { assertTrue(notes.document.strokes.isEmpty()) }
        send(compose.onRoot(), Key.Z, shift = true)
        compose.runOnIdle { assertEquals(1, notes.document.strokes.size) }
        send(compose.onRoot(), Key.F)
        val field = compose.onNodeWithText("Search notes and PDF text")
        field.performTextInput("Keyboard match")
        send(field, Key.G)
        compose.runOnIdle { assertEquals(0, notes.notebook.current) }
        send(field, Key.G)
        compose.runOnIdle { assertEquals(1, notes.notebook.current) }
        send(field, Key.G, shift = true)
        compose.runOnIdle { assertEquals(0, notes.notebook.current) }
    }

    @Test fun fingerDoubleTapsZoomUndoAndRedoInStylusOnlyMode() {
        canvas(stylusOnly = true)
        compose.runOnIdle {
            notes.selectDoubleTapZoom(true)
            notes.selectFingerUndoRedo(true)
            notes.add(Ink(listOf(InkPoint(.4f, .4f), InkPoint(.6f, .6f)), 0xFF18243B.toInt(), 4f))
        }
        val paper = compose.onNodeWithTag("paper")
        fun doubleTap(fingers: Int) = paper.performTouchInput {
            fun cluster() {
                repeat(fingers) { down(it, center + Offset((it - 1) * 30f, 0f)) }
                advanceEventTime(24)
                repeat(fingers) { up(it) }
            }
            cluster()
            advanceEventTime(110)
            cluster()
        }
        doubleTap(1)
        compose.runOnIdle { assertEquals(2f, notes.viewportState.value.zoom, .01f) }
        doubleTap(2)
        compose.runOnIdle { assertTrue(notes.document.strokes.isEmpty()) }
        doubleTap(3)
        compose.runOnIdle { assertEquals(1, notes.document.strokes.size) }
    }
    @Test fun zoomLockPreventsPinchingFromChangingScale() {
        canvas(EditorTool.HAND)
        compose.runOnIdle { notes.toggleZoomLock() }
        val paper = compose.onNodeWithTag("paper")
        fun pinchOut() = paper.performTouchInput {
            val a = center - Offset(45f, 0f)
            val b = center + Offset(45f, 0f)
            pinch(a, a - Offset(65f, 0f), b, b + Offset(65f, 0f))
        }
        pinchOut()
        compose.runOnIdle {
            assertEquals(1f, notes.viewportState.value.zoom, .001f)
            notes.toggleZoomLock()
        }
        pinchOut()
        compose.runOnIdle { assertTrue(notes.viewportState.value.zoom > 1.1f) }
    }
    @Test fun heldGridRectangleHasOneRoundingHandle() {
        canvas()
        compose.runOnIdle { notes.selectTemplate(PageTemplate.GRID) }
        drawHeld(listOf(InkPoint(.25f,.3f),InkPoint(.7f,.3f),InkPoint(.7f,.65f),InkPoint(.25f,.65f),InkPoint(.25f,.3f)))
        compose.runOnIdle {
            val spec=notes.document.strokes.single().shape!!
            assertEquals(ShapeKind.RECTANGLE,spec.kind)
            assertEquals(4,spec.sharpCorners(3f,notes.document.pageSize).size)
            assertEquals(1,spec.handles(3f,notes.document.pageSize).count { it.index < 0 })
        }
    }
    @Test fun heldStarCompletesBeforePenLift() {
        canvas()
        val spec=ShapeSpec(ShapeKind.STAR,listOf(InkPoint(.25f,.25f),InkPoint(.75f,.65f)))
        drawHeld(spec.outline(3f))
        compose.runOnIdle {
            assertEquals(ShapeKind.STAR,notes.document.strokes.single().shape?.kind)
            assertEquals(3,notes.document.strokes.single().shape!!.handles(3f,notes.document.pageSize).count { it.index < 0 })
            assertEquals(setOf(0),notes.selection)
        }
        compose.onNodeWithContentDescription("Border color").assertIsDisplayed()
        compose.onNodeWithContentDescription("Delete").assertIsDisplayed()
    }
    @Test fun heldHighlighterStraightensWithoutBecomingOpaqueShape() {
        canvas(EditorTool.HIGHLIGHTER)
        drawHeld(listOf(InkPoint(.2f,.5f),InkPoint(.35f,.52f),InkPoint(.5f,.48f),InkPoint(.7f,.5f)))
        compose.runOnIdle {
            val ink=notes.document.strokes.single()
            assertEquals(InkTool.HIGHLIGHTER,ink.tool);assertEquals(2,ink.points.size)
            assertEquals(notes.document.highlighterColor,ink.color)
        }
    }

    @Test fun zoomWritingHonorsTheHighlighterHoldSetting() {
        compose.setContent { MaterialTheme {
            if (notes.ready) ZoomWritingPanel(notes, EditorTool.HIGHLIGHTER)
        } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.createNotebook("Zoom writing test")
            notes.selectStylusOnly(false)
            notes.selectStraightHighlighter(false)
            notes.selectHighlighterSquareTip(true)
            notes.selectHighlighterColor(0x66FFAA00)
        }
        val writing = compose.onNodeWithTag("zoom writing canvas")
        for (hold in listOf(false, true)) {
            compose.runOnIdle { notes.selectHoldHighlighter(hold) }
            writing.performTouchInput {
                down(Offset(width * .2f, height * .5f))
                moveTo(Offset(width * .35f, height * .52f), 16)
                moveTo(Offset(width * .5f, height * .48f), 16)
                moveTo(Offset(width * .75f, height * .5f), 16)
            }
            if (hold) {
                // The hold deadline runs on Android uptime, so let it fire before lifting.
                Thread.sleep(1100)
                compose.mainClock.advanceTimeBy(1200)
            }
            writing.performTouchInput { up() }
            compose.runOnIdle {
                val stroke = notes.document.strokes.last()
                assertEquals(InkTool.HIGHLIGHTER, stroke.tool)
                assertEquals(0x66FFAA00, stroke.color)
                assertTrue(stroke.highlighterSquareTip)
                if (hold) assertEquals(2, stroke.points.size) else assertTrue(stroke.points.size > 2)
            }
        }
    }

    @Test fun heldWaveCommitsTheCleanedStrokeWithAutoShapesAndStabilizationEnabled() {
        canvas()
        val translucentBlue = 0x663864DE
        compose.runOnIdle {
            notes.selectAutoShapes(true)
            notes.selectStabilization(5)
            notes.selectColor(translucentBlue)
        }
        val wave = List(121) { i ->
            InkPoint(0.15f + 0.7f * i / 120, 0.5f + 0.12f * sin(i * PI / 20).toFloat())
        }
        drawHeld(wave, stepsPerSegment = 1)
        compose.runOnIdle {
            val stroke = notes.document.strokes.single()
            assertEquals(InkTool.SHAPE, stroke.tool)
            assertEquals(ShapeKind.FREE_CURVE, stroke.shape!!.kind)
            assertEquals(translucentBlue, stroke.color)
            assertEquals(setOf(0), notes.selection)
            for (i in 10..110 step 20) {
                val peak = wave[i]
                assertTrue(stroke.points.any { kotlin.math.abs(it.x-peak.x) < .012f && kotlin.math.abs(it.y-peak.y) < .006f })
            }
        }
    }

    @Test fun releasedCurveCompletesWithoutSwitchingToTheShapeTool() {
        canvas()
        compose.runOnIdle { notes.selectHoldToShape(false); notes.selectAutoShapes(true); notes.selectStabilization(0); notes.selectColor(0x663864DE) }
        val view = notes.viewportState.value
        val positions = List(81) { i ->
            val p = view.toScreen(InkPoint((.15f+.65f*i/80)*view.pageSize.width,
                (.5f+.12f*sin(i*PI/40).toFloat())*view.pageSize.height))
            Offset(p.x,p.y)
        }
        compose.onNodeWithTag("paper").performTouchInput {
            down(positions.first()); positions.drop(1).forEach { moveTo(it,16) }; up()
        }
        compose.runOnIdle {
            val ink = notes.document.strokes.single()
            assertEquals(ShapeKind.FREE_CURVE, ink.shape!!.kind)
            assertEquals(0x663864DE, ink.color)
            assertEquals(setOf(0), notes.selection)
            notes.undo(); assertTrue(notes.document.strokes.isEmpty())
            notes.redo(); assertEquals(ink, notes.document.strokes.single())
            notes.select(setOf(0))
        }
        compose.onNodeWithContentDescription("Border color").assertIsDisplayed()
    }

    @Test fun heldCurveKnotsCanBeMovedWithThePenAndUndone() {
        canvas()
        compose.runOnIdle { notes.selectStabilization(0) }
        drawHeld(List(81) { i -> InkPoint(.15f+.65f*i/80, .5f+.12f*sin(i*PI/40).toFloat()) }, 1)
        val before = notes.document.strokes.single()
        assertEquals(ShapeKind.FREE_CURVE, before.shape!!.kind)
        val index = before.shape.controls.size/2
        val knot = before.shape.controls[index]
        val view = notes.viewportState.value
        val point = view.toScreen(InkPoint(knot.x*view.pageSize.width, knot.y*view.pageSize.height))
        compose.onNodeWithTag("paper").performTouchInput {
            val at = Offset(point.x,point.y)
            swipe(at,at+Offset(40f,45f),300)
        }
        compose.runOnIdle {
            assertNotEquals(before.shape.controls[index], notes.document.strokes.single().shape!!.controls[index])
            assertEquals(before.color, notes.document.strokes.single().color)
            notes.undo(); assertEquals(before, notes.document.strokes.single())
        }
    }

    @Test fun shapeOpacityAndThicknessDragsCommitOneUndoStepEach() {
        canvas()
        compose.runOnIdle {
            val spec = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(.25f,.35f), InkPoint(.65f,.65f)))
            notes.add(Ink(spec.outline(6f), 0xFF3864DE.toInt(), 6f, InkTool.FILLED_SHAPE, spec, fillColor = 0xAAFFCC66.toInt()))
            notes.select(setOf(0))
        }
        for ((button,label) in listOf("Border color" to "Border opacity", "Fill" to "Fill opacity", "Thickness" to "Shape thickness")) {
            val before = notes.document
            compose.onNodeWithContentDescription(button).performClick()
            val slider = compose.onNodeWithContentDescription(label)
            slider.performTouchInput {
                down(Offset(width*.7f,centerY))
                moveTo(Offset(width*.55f,centerY),100)
                moveTo(Offset(width*.4f,centerY),100)
            }
            compose.runOnIdle { assertEquals(before.strokes,notes.document.strokes) }
            slider.performTouchInput { up() }
            compose.runOnIdle {
                assertNotEquals(before.strokes, notes.document.strokes)
                assertEquals(before.undo.size+1, notes.document.undo.size)
            }
            androidx.test.espresso.Espresso.pressBack()
            compose.runOnIdle {
                notes.undo(); assertEquals(before.strokes, notes.document.strokes)
                notes.select(setOf(0))
            }
        }
    }

    private fun drawHeld(vertices: List<InkPoint>, stepsPerSegment: Int = 16) {
        val view=notes.viewportState.value
        val positions=vertices.map { view.toScreen(InkPoint(it.x*view.pageSize.width,it.y*view.pageSize.height)) }.map { Offset(it.x,it.y) }
        compose.onNodeWithTag("paper").performTouchInput {
            down(positions.first())
            positions.zipWithNext().forEach { (a,b) ->
                for (i in 1..stepsPerSegment) {
                    val t = i.toFloat() / stepsPerSegment
                    moveTo(a + (b - a) * t, 16)
                }
            }
        }
        // The recognizer waits on real uptime, not Compose's animation clock.
        Thread.sleep(1100)
        compose.mainClock.advanceTimeBy(1200)
        compose.onNodeWithTag("paper").performTouchInput { up() }
        compose.waitForIdle()
    }
    private class TestApplication(private val context: Context,private val directory: File): Application() {
        private val prefix = "organization-${UUID.randomUUID()}-"
        private val names = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir(): File = directory
        override fun getSharedPreferences(name: String,mode: Int): SharedPreferences {
            names += prefix+name;return context.getSharedPreferences(prefix+name,mode)
        }
        fun cleanPreferences() { names.forEach(context::deleteSharedPreferences) }
    }
}
