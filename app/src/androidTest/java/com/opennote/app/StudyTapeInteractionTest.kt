package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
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

class StudyTapeInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val models = ViewModelStore()
    private lateinit var notes: NoteViewModel
    private lateinit var app: TemporaryApplication
    private lateinit var directory: File

    @Before fun setup() {
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "study-tape-").toFile()
        app = TemporaryApplication(instrumentation.targetContext, directory)
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).forEach {
                it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            notes = NoteViewModel(app)
            models.put("study-tape", notes)
        }
        compose.waitUntil(15000) { notes.ready }
        compose.runOnIdle {
            notes.createCanvas()
            notes.selectContinuousPages(false)
            notes.selectStylusOnly(false)
            notes.selectPalmRejection(false)
        }
        compose.setContent { MaterialTheme { WithFileActions(notes) { NotebookWorkspace(notes) } } }
    }

    @After fun cleanup() {
        compose.waitUntil(15000) { !notes.operationBusy && !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { models.clear() }
        app.clearPreferences()
        directory.deleteRecursively()
    }

    private fun toolbar() = compose.onNodeWithContentDescription("Study tape")

    @Test fun drawFourTapesOverTextAndRevealThemIndividuallyAndTogether() {
        val centres = listOf(InkPoint(.31f,.40f), InkPoint(.68f,.40f), InkPoint(.31f,.65f), InkPoint(.68f,.65f))
        compose.runOnIdle {
            notes.selectTapePattern(StudyTapePattern.DIAGONAL)
            notes.selectTapeLineMode(TapeLineMode.ALWAYS)
            notes.selectShapeSnapAlign(false)
            centres.forEach { point ->
                notes.add(Ink(objectPoints(point.x-.06f,point.y-.01f,point.x+.06f,point.y+.03f),
                    0xFF18243B.toInt(), 20f, InkTool.TEXT, text = "Answer"))
            }
        }
        toolbar().performClick()
        compose.onNodeWithText("Got it").performClick()
        compose.onNodeWithText(STUDY_TAPE_HINT).assertIsDisplayed()
        val pad = compose.onNodeWithContentDescription("Note page")
        fun screen(point: InkPoint): Offset {
            val view = notes.viewportState.value
            val at = view.toScreen(InkPoint(point.x * view.pageSize.width, point.y * view.pageSize.height))
            return Offset(at.x, at.y)
        }
        fun tapes() = notes.document.strokes.filter { it.isStudyTape }
        StudyTapeShape.entries.forEachIndexed { index, shape ->
            toolbar().performClick()
            compose.onNodeWithText("Tape shape").assertIsDisplayed()
            compose.onNodeWithText(shape.label).performScrollTo().performClick()
            compose.onNodeWithText("Done").performClick()
            val centre = centres[index]
            fun at(dx: Float, dy: Float) = screen(InkPoint(centre.x + dx, centre.y + dy))
            pad.performTouchInput {
                if (shape == StudyTapeShape.LINE) swipe(at(-.13f, 0f), at(.13f, 0f), 300)
                else if (shape.frameKind != null) swipe(at(-.13f, -.06f), at(.13f, .06f), 300)
                else {
                    down(at(-.13f, -.06f))
                    moveTo(at(.13f, -.045f), 90)
                    moveTo(at(.10f, .055f), 90)
                    moveTo(at(-.10f, .06f), 90)
                    up()
                }
            }
            compose.runOnIdle {
                assertEquals(index + 1, tapes().size)
                val ink = tapes().last()
                assertEquals(shape, ink.studyTapeShape)
                assertEquals(StudyTapePattern.DIAGONAL, ink.studyTapePattern)
                assertFalse(ink.studyTapeRevealed)
                if (shape != StudyTapeShape.LINE) assertEquals(ink.points.first(), ink.points.last())
            }
            pad.performTouchInput { click(screen(centre)) }
            compose.runOnIdle { assertTrue(tapes().last().studyTapeRevealed) }
            pad.performTouchInput { click(screen(centre)) }
            compose.runOnIdle { assertFalse(tapes().last().studyTapeRevealed) }
        }
        compose.onNodeWithText("Reveal all").performClick()
        compose.runOnIdle { assertTrue(tapes().all { it.studyTapeRevealed }) }
        compose.onNodeWithText("Hide all").performClick()
        compose.runOnIdle {
            assertTrue(tapes().none { it.studyTapeRevealed })
            assertEquals(StudyTapeShape.entries, tapes().map { it.studyTapeShape })
            assertEquals(4, notes.document.strokes.count { it.tool == InkTool.TEXT && it.text == "Answer" })
        }
    }

    @Test fun explanationIsDismissibleAndPersistsAlongWithTheChosenColor() {
        compose.runOnIdle { assertEquals(DEFAULT_TAPE_COLOR, notes.tapeColor) }
        toolbar().performClick()
        compose.onNodeWithText("Got it").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Highlighter", useUnmergedTree = true).performClick()
        toolbar().performClick()
        compose.onNodeWithText("Got it").assertDoesNotExist()
        val custom = 0xFF123456.toInt()
        compose.runOnIdle {
            assertTrue(notes.studyTapeIntroDismissed)
            notes.selectTapeColor(custom)
            val restarted = NoteViewModel(app)
            models.put("restarted", restarted)
            assertTrue(restarted.studyTapeIntroDismissed)
            assertEquals(custom, restarted.tapeColor)
        }
    }

    private class TemporaryApplication(context: Context, private val directory: File) : Application() {
        private val prefix = "test-tape-${UUID.randomUUID()}-"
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
