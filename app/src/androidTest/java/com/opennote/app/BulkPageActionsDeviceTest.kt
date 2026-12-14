package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.ParcelFileDescriptor
import android.view.WindowManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** All destructive actions use a disposable 95-page library, never the user's notebooks. */
class BulkPageActionsDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private lateinit var directory: File
    private lateinit var app: IsolatedApplication
    private lateinit var notes: NoteViewModel
    private lateinit var original: NotebookLibrary
    private val models = ViewModelStore()

    @Before fun prepare() {
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_WAKEUP"))
            .use { it.readBytes() }
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "bulk-pages-").toFile()
        app = IsolatedApplication(instrumentation.targetContext, directory)
        fun page(label: String) = NoteDocument(heading = PageHeading(label),
            linkAnchor = UUID.nameUUIDFromBytes(label.toByteArray()).toString())
            .add(Ink(objectPoints(.1f,.1f,.3f,.2f), 1, 24f, InkTool.TEXT, text = label))
        original = NotebookLibrary(listOf(
            NamedNotebook("source", "Source", Notebook((1..95).map { page("$it") })),
            NamedNotebook("target", "Target", Notebook(listOf(page("Existing"))))), "source")
        LibraryStore(File(directory, "library")).write(original)
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).forEach {
                it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            notes = NoteViewModel(app); models.put("bulk-pages", notes)
        }
        compose.waitUntil(15_000) { notes.ready }
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme {
            WithFileActions(notes) { PageOverviewScreen(notes) }
        } }
        compose.waitForIdle()
        compose.waitUntil(15_000) {
            runCatching { compose.onAllNodesWithContentDescription("Select pages").fetchSemanticsNodes().isNotEmpty() }
                .getOrDefault(false)
        }
    }

    @After fun clean() {
        compose.waitUntil(15_000) { !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { models.clear() }
        app.clean(); directory.deleteRecursively()
    }

    private fun selectAll() {
        compose.onNodeWithContentDescription("Select pages").performClick()
        compose.onNodeWithText("Select all").performClick()
        compose.onNodeWithText("95 selected").assertIsDisplayed()
        compose.onNodeWithText("Delete").assertIsEnabled()
        compose.onNodeWithText("Move to…").assertIsEnabled()
    }

    @Test fun selectAllDeletesOnlyAfterConfirmationAndUndoRestoresAllNinetyFivePages() {
        selectAll()
        compose.onNodeWithText("Delete").performScrollTo().performClick()
        compose.onNodeWithText("Delete 95 pages?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(95, notes.notebook.pages.size) }
        compose.onNodeWithText("Delete").performClick()
        compose.onAllNodesWithText("Delete").onLast().performClick()
        compose.runOnIdle { assertEquals(1, notes.notebook.pages.size); assertTrue(notes.document.strokes.isEmpty()) }
        compose.onNodeWithContentDescription("Undo").performClick()
        compose.runOnIdle { assertEquals(original.selected!!.notebook, notes.notebook) }
        compose.onNodeWithContentDescription("Redo").performClick()
        compose.waitUntil(15_000) { !notes.status.startsWith("Saving") }
        assertTrue(LibraryStore(File(directory, "library")).read()!!.selected!!.notebook.page.strokes.isEmpty())
    }

    @Test fun selectAllMovesToAnotherNotebookAndUndoRedoRestoreBothBooks() {
        selectAll()
        compose.onNodeWithText("Move to…").performScrollTo().performClick()
        compose.onNodeWithText("Move 95 pages").assertIsDisplayed()
        compose.onNodeWithText("Move").assertIsEnabled().performClick()
        compose.waitUntil(15_000) { !notes.operationBusy && notes.notebook.pages.size == 1 }
        compose.runOnIdle {
            assertEquals(1, notes.notebook.pages.size)
            val moved = notes.library.books.single { it.id == "target" }.notebook
            assertEquals(96, moved.pages.size)
            assertEquals((1..95).map(Int::toString), moved.pages.drop(1).map { it.heading!!.title })
        }
        compose.onNodeWithContentDescription("Undo").performClick()
        compose.runOnIdle { assertEquals(original.books.map { it.notebook }, notes.library.books.map { it.notebook }) }
        compose.onNodeWithContentDescription("Redo").performClick()
        compose.waitUntil(15_000) { !notes.status.startsWith("Saving") }
        val saved = LibraryStore(File(directory, "library")).read()!!
        assertEquals(listOf(1, 96), saved.books.map { it.notebook.pages.size })
    }

    @Test fun selectAllCanMoveIntoANewNotebookWithoutAnExtraBlankPage() {
        selectAll()
        compose.onNodeWithText("Move to…").performScrollTo().performClick()
        compose.onNodeWithText("Target").performClick()
        compose.onNodeWithText("New notebook…").performClick()
        compose.onNodeWithText("Move").performClick()
        compose.waitUntil(15_000) { !notes.operationBusy && notes.library.books.size == 3 }
        compose.runOnIdle {
            assertEquals(3, notes.library.books.size)
            assertEquals(95, notes.library.books.last().notebook.pages.size)
            assertEquals(1, notes.notebook.pages.size)
        }
        compose.onNodeWithContentDescription("Undo").performClick()
        compose.runOnIdle {
            assertEquals(95, notes.notebook.pages.size)
            assertEquals(1, notes.library.books.last().notebook.pages.size)
            assertTrue(notes.library.books.last().notebook.page.strokes.isEmpty())
        }
    }

    @Test fun undoCannotOverwriteALaterEditInTheDestination() {
        compose.runOnIdle {
            assertTrue(notes.moveSelectedPages((0 until 95).toSet(), "target", 0))
        }
        compose.waitUntil(15_000) { !notes.operationBusy && notes.notebook.pages.size == 1 }
        compose.runOnIdle {
            notes.openNotebook("target")
            notes.add(Ink(objectPoints(.2f,.2f,.5f,.4f), 1, 24f, InkTool.TEXT, text = "Later edit"))
            notes.openNotebook("source")
            val before = notes.library
            notes.undo()
            assertEquals(before, notes.library)
            assertTrue(notes.canUndo)
        }
    }

    private class IsolatedApplication(private val context: Context, private val root: File) : Application() {
        private val prefix = "bulk-pages-${UUID.randomUUID()}-"
        private val names = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir() = root
        override fun getNoBackupFilesDir() = File(root, "no-backup").apply { mkdirs() }
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            names += prefix + name
            return context.getSharedPreferences(prefix + name, mode)
        }
        fun clean() { names.forEach(context::deleteSharedPreferences) }
    }
}
