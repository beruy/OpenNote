package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.math.*
import org.junit.*
import org.junit.Assert.*

/** All input goes to a temporary notebook with isolated preferences and no Drive account. */
class ArcRecognitionDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val store = ViewModelStore()
    private lateinit var notes: NoteViewModel
    private lateinit var directory: File
    private lateinit var application: TestApplication

    @Before fun setup() {
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "arc-").toFile()
        application = TestApplication(instrumentation.targetContext, directory)
        instrumentation.runOnMainSync { notes = NoteViewModel(application); store.put("notes", notes) }
        compose.waitUntil(15000) { notes.ready }
        compose.runOnIdle {
            notes.createNotebook("Arc recognition test")
            notes.selectStylusOnly(false); notes.selectPalmRejection(false)
            notes.selectHoldToShape(true); notes.selectAutoShapes(false)
            notes.selectAutoEditPenShape(true); notes.selectStabilization(0)
        }
        compose.setContent { MaterialTheme {
            NoteCanvas(notes, EditorTool.PEN, false, 3f, {}, Modifier.fillMaxSize().testTag("arc paper"))
        } }
    }

    @After fun cleanup() {
        compose.waitUntil(15000) { !notes.operationBusy && !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { store.clear() }
        application.clearPreferences(); directory.deleteRecursively()
    }

    private fun screen(point: InkPoint): Offset {
        val view = notes.viewportState.value
        val result = view.toScreen(InkPoint(point.x * view.pageSize.width, point.y * view.pageSize.height))
        return Offset(result.x, result.y)
    }
    private fun drawArc(sweep: Double, radius: Double = 180.0, cx: Double = 500.0, hold: Boolean = true) {
        val page = notes.document.pageSize
        val points = List(61) { i ->
            val angle = Math.toRadians(sweep * i / 60)
            page.control(InkPoint((cx + radius * cos(angle)).toFloat(), (650 + radius * sin(angle)).toFloat()))
        }
        compose.onNodeWithTag("arc paper").performTouchInput {
            down(screen(points.first())); points.drop(1).forEach { moveTo(screen(it), 16) }
        }
        if (hold) {
            Thread.sleep(1100)
            compose.mainClock.advanceTimeBy(1200)
        }
        compose.onNodeWithTag("arc paper").performTouchInput { up() }
        compose.waitForIdle()
    }

    @Test fun heldQuarterCircleBecomesEditableArcAndSweepHandleDrags() {
        drawArc(90.0)
        lateinit var spec: ShapeSpec
        compose.runOnIdle {
            val ink = notes.document.strokes.single()
            assertEquals(InkTool.SHAPE, ink.tool)
            spec = requireNotNull(ink.shape)
            assertEquals(ShapeKind.OPEN_ARC, spec.kind)
            assertEquals(90f, spec.detail * 360, 3f)
            notes.select(setOf(0))
        }
        val handle = spec.handles(3f, notes.document.pageSize).single { it.index == ARC_ANGLE_HANDLE }
        val target = notes.document.pageSize.control(InkPoint(320f, 650f))
        compose.onNodeWithTag("arc paper").performTouchInput {
            down(screen(handle.point)); moveTo(screen(target), 250); up()
        }
        compose.runOnIdle {
            val changed = notes.document.strokes.single().shape!!
            assertEquals(ShapeKind.OPEN_ARC, changed.kind)
            assertEquals(180f, changed.detail * 360, 5f)
            notes.undo(); assertEquals(spec, notes.document.strokes.single().shape)
        }
    }

    @Test fun counterClockwiseHoldUsesTheSameClockwiseEditableGeometry() {
        drawArc(-90.0)
        compose.runOnIdle {
            val spec = notes.document.strokes.single().shape!!
            assertEquals(ShapeKind.OPEN_ARC, spec.kind)
            assertEquals(90f, spec.detail * 360, 3f)
            assertEquals(270.0, Math.toDegrees(spec.rotation.toDouble()), 3.0)
        }
    }

    @Test fun automaticShapesLeaveNormalSizeLettersAsPenInk() {
        compose.runOnIdle { notes.selectHoldToShape(false); notes.selectAutoShapes(true) }
        for ((cx, sweep) in listOf(300.0 to 270.0, 500.0 to -270.0, 700.0 to 90.0)) {
            drawArc(sweep, radius = 12.0, cx = cx, hold = false)
        }
        compose.runOnIdle {
            assertEquals(3, notes.document.strokes.size)
            assertTrue(notes.document.strokes.all { it.tool == InkTool.PEN && it.shape == null })
        }
    }

    @Test fun automaticShapesRecognizeLargeAccurateQuarterCircleOnLift() {
        compose.runOnIdle { notes.selectHoldToShape(false); notes.selectAutoShapes(true) }
        drawArc(90.0, hold = false)
        compose.runOnIdle {
            assertEquals(ShapeKind.OPEN_ARC, notes.document.strokes.single().shape?.kind)
        }
    }

    private class TestApplication(context: Context, private val directory: File): Application() {
        private val prefix = "arc-${UUID.randomUUID()}-"
        private val names = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir() = directory
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            names += prefix + name
            return baseContext.getSharedPreferences(prefix + name, mode)
        }
        fun clearPreferences() { names.forEach(baseContext::deleteSharedPreferences) }
    }
}
