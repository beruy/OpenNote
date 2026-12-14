package com.opennote.app

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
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

/** Cross-page moves in an isolated library, using the real workspace and pointer handling. */
class CrossPageMoveDeviceTest {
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
            notes.createNotebook("Cross-page test"); notes.openNotebook(notes.library.selectedId!!)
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


    private fun pages(count: Int = 5) {
        compose.runOnIdle {
            repeat(count - 1) { notes.addPage() }
            notes.openPage(0)
            notes.add(image); notes.select(setOf(0)); notes.editorToolState.value = EditorTool.LASSO
        }
    }

    @Test fun imageMenuMovesToPageFiveAndUndoRestoresBothPages() {
        pages()
        compose.onAllNodesWithContentDescription("More").onLast().performClick()
        compose.onNodeWithText("Move to page\u2026").performScrollTo().performClick()
        repeat(3) { compose.onNodeWithContentDescription("Next page").performClick() }
        compose.onNodeWithText("Page 5").assertIsDisplayed()
        compose.onNodeWithText("Move", useUnmergedTree = true).performClick()
        compose.runOnIdle {
            assertEquals(4, notes.notebook.current)
            assertTrue(notes.notebook.pages[0].strokes.isEmpty())
            assertEquals(listOf(image), notes.document.strokes)
            assertEquals(setOf(0), notes.selection)
            notes.undo()
            assertEquals(listOf(image), notes.notebook.pages[0].strokes)
            assertTrue(notes.notebook.pages[4].strokes.isEmpty())
        }
    }

    @Test fun newPageMoveInOnePageNotebookIsOneUndoStepAndLockedObjectStays() {
        pages(1)
        compose.runOnIdle { notes.openMoveToPage() }
        compose.onNodeWithText("Move to a new page after this one").performClick()
        compose.runOnIdle {
            assertEquals(2, notes.notebook.pages.size); assertEquals(1, notes.notebook.current)
            assertEquals(listOf(image), notes.document.strokes)
            notes.undo()
            assertEquals(1, notes.notebook.pages.size); assertEquals(listOf(image), notes.document.strokes)
            notes.select(setOf(0)); notes.lockSelection(true)
            notes.select(setOf(0)); notes.moveSelectionToPageNumber(null)
            assertEquals(1, notes.notebook.pages.size)
        }
    }

    @Test fun stickyWritingAndGroupedObjectsTravelTogether() {
        pages()
        compose.runOnIdle {
            notes.addStickyNote(InkPoint(.6f,.5f))
            val sticky = notes.document.strokes.lastIndex
            val box=selectionBounds(notes.document.strokes,setOf(sticky))!!
            val x=(box.minX+box.maxX)/2; val y=(box.minY+box.maxY)/2
            notes.add(Ink(listOf(InkPoint(x-.01f,y),InkPoint(x+.01f,y)),0,2f))
            notes.select(setOf(sticky))
            notes.moveSelectionToPageNumber(4)
            assertEquals(2,notes.document.strokes.size)
            assertEquals(listOf(image),notes.notebook.pages[0].strokes)
            notes.undo()
            assertEquals(3,notes.document.strokes.size)
            notes.add(image.copy(groupId="transfer-group"))
            notes.add(image.copy(points=objectPoints(.05f,.05f,.15f,.15f),groupId="transfer-group"))
            notes.select(setOf(3)); notes.moveSelectionToPageNumber(4)
            assertEquals(2,notes.document.strokes.size)
            assertTrue(notes.document.strokes.all { it.groupId=="transfer-group" })
            assertEquals(3,notes.notebook.pages[0].strokes.size)
        }
    }

    @Test fun sheetLookupRespectsGapsHorizontalAndTwoPagePositions() {
        pages()
        compose.runOnIdle {
            val book = notes.library.selectedId
            val viewport = PageViewport(100f, 140f)
            fun area(x: Float, y: Float) = CanvasDropArea(Offset(x,y), Rect(x,y,x+100f,y+140f), viewport)
            notes.updateSheetArea(book,0,area(0f,0f)); notes.updateSheetArea(book,1,area(110f,0f))
            notes.updateSheetArea(book,2,area(0f,150f)); notes.updateSheetArea(book,3,area(110f,150f))
            assertEquals(0,notes.sheetAt(Offset(50f,70f))?.first)
            assertEquals(1,notes.sheetAt(Offset(160f,70f))?.first)
            assertEquals(2,notes.sheetAt(Offset(50f,220f))?.first)
            assertEquals(3,notes.sheetAt(Offset(160f,220f))?.first)
            assertNull(notes.sheetAt(Offset(105f,70f)))
            assertNull(notes.sheetAt(Offset(50f,145f)))
        }
    }

    @Test fun singlePageEdgeHoldChoosesSuccessivePagesAndCancelsWhenMovedAway() {
        pages()
        val view = notes.viewportState.value
        val start = view.toScreen(InkPoint(.45f*view.pageSize.width,.5f*view.pageSize.height))
        val page = compose.onNodeWithContentDescription("Note page")
        val height = page.fetchSemanticsNode().boundsInRoot.height
        page.performTouchInput { down(Offset(start.x,start.y)); moveTo(Offset(start.x,height-3f),100) }
        // Advance real Compose frames while the pointer stays down; event timestamps alone do not run effects.
        compose.mainClock.advanceTimeBy(1350)
        page.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(2,notes.notebook.current)
            assertTrue(notes.notebook.pages[0].strokes.isEmpty()); assertEquals(1,notes.document.strokes.size)
            notes.undo(); notes.select(setOf(0)); notes.editorToolState.value=EditorTool.LASSO
        }
        page.performTouchInput {
            down(Offset(start.x,start.y)); moveTo(Offset(start.x,height-3f),100)
            moveTo(Offset(start.x,start.y+20f),100)
        }
        compose.mainClock.advanceTimeBy(700)
        page.performTouchInput { up() }
        compose.runOnIdle { assertEquals(0,notes.notebook.current) }
    }

    @Test fun shapeAndMixedMenusOfferMoveAndPasteUsesVisiblePageCentre() {
        pages()
        compose.runOnIdle {
            val shape = Ink(objectPoints(.1f,.1f,.2f,.2f),0,2f,InkTool.SHAPE,
                shapeSpecFromFrame(ShapeKind.RECTANGLE,listOf(InkPoint(.1f,.1f),InkPoint(.2f,.2f))))
            notes.add(shape); notes.select(setOf(1))
        }
        compose.onAllNodesWithContentDescription("More").onLast().performClick()
        compose.onNodeWithText("Move to page\u2026").performScrollTo().performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { notes.select(setOf(0,1)) }
        compose.onAllNodesWithContentDescription("More").onLast().performClick()
        compose.onNodeWithText("Move to page\u2026").performScrollTo().performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle {
            notes.copySelection(); notes.select(emptySet()); notes.openPage(3)
            val size=notes.document.pageSize
            val view=placedViewport(size,1000f,1000f,1f,0f,0f)
            val visible=Rect(.5f*size.width,.5f*size.height,.8f*size.width,.8f*size.height)
            notes.updateVisibleCanvas(notes.library.selectedId,3,CanvasDropArea(Offset.Zero,visible,view))
            notes.pasteSelection()
            assertEquals(3,notes.notebook.current)
            assertEquals(2,notes.selection.size)
            val box=selectionBounds(notes.document.strokes,notes.selection)!!
            assertEquals(.65f,(box.minX+box.maxX)/2,.001f)
            assertEquals(.65f,(box.minY+box.maxY)/2,.001f)
        }
    }

    @Test fun continuousAutoScrollReachesThirdPageAndDropMatchesGhost() = continuousDrag()
    @Test fun continuousAutoScrollAtTwoHundredPercent() = continuousDrag(2f)
    @Test fun horizontalAutoScrollReachesThirdPage() = continuousDrag(horizontal = true)
    @Test fun twoPageLayoutAutoScrollReachesNextSpread() = continuousDrag(twoPages = true)

    private fun continuousDrag(zoom: Float = 1f, horizontal: Boolean = false, twoPages: Boolean = false) {
        pages()
        compose.runOnIdle {
            if (notes.zoomLocked) notes.toggleZoomLock()
            notes.toggleZoomLock(zoom)
            notes.selectHorizontalPages(horizontal); notes.selectTwoPageLayout(twoPages)
            notes.selectContinuousPages(true)
        }
        compose.waitForIdle()
        val source = compose.onAllNodesWithContentDescription("Note page").onFirst()
        val bounds = source.fetchSemanticsNode().boundsInRoot
        var area: CanvasDropArea? = null
        compose.runOnIdle { area = notes.sheetAt(bounds.topLeft + Offset(20f,20f))?.second }
        val actualArea = requireNotNull(area)
        val view = actualArea.viewport
        // In landscape a vertical sheet extends below the screen. Start with a picture in the visible area.
        lateinit var sourceBox: SelectionBounds
        var before = emptyList<Ink>()
        compose.runOnIdle {
            val centre = actualArea.visible.center - actualArea.origin
            val at = view.normalized(InkPoint(centre.x,centre.y))
            val box = selectionBounds(notes.document.strokes,notes.selection)!!
            val (dx,dy) = box.clampTranslation(at.x-(box.minX+box.maxX)/2,at.y-(box.minY+box.maxY)/2)
            notes.transformSelection(dx,dy,1f)
            sourceBox = selectionBounds(notes.document.strokes,notes.selection)!!
            before = notes.document.strokes
        }
        val start = view.toScreen(InkPoint((sourceBox.minX+sourceBox.maxX)*view.pageSize.width/2,
            (sourceBox.minY+sourceBox.maxY)*view.pageSize.height/2))
        val startInRoot = actualArea.origin + Offset(start.x, start.y)
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val visibleBottom = compose.onAllNodesWithContentDescription("Note page").fetchSemanticsNodes().maxOf { it.boundsInRoot.bottom }
        val rootPoint = if (horizontal) Offset(screen.right-8f,startInRoot.y)
            else Offset(startInRoot.x,visibleBottom-8f)
        compose.mainClock.autoAdvance = false
        source.performTouchInput { down(startInRoot-bounds.topLeft); moveTo(rootPoint-bounds.topLeft,150) }
        var ghost: CrossPageDrag? = null
        var expected: InkPoint? = null
        try {
            compose.runOnIdle { assertTrue("Drag did not start: start=$start, page=$bounds, visible=${actualArea.visible}",notes.movingSelection) }
            for (frame in 0 until 120) {
                compose.mainClock.advanceTimeBy(48)
                compose.runOnIdle { ghost=notes.crossPageDrag }
                if ((ghost?.target ?: -1) >= 2) {
                    compose.runOnIdle {
                        val g = requireNotNull(ghost)
                        val destination = requireNotNull(notes.sheetAt(g.pointer)).second
                        val finger = destination.viewport.normalized(InkPoint(g.pointer.x-destination.origin.x,g.pointer.y-destination.origin.y))
                        expected = landingUnderFinger(finger,notes.notebook.pages[g.target].pageSize,g.grab,sourceBox.minX,sourceBox.minY,notes.notebook.pages[0].pageSize)
                    }
                    break
                }
            }
        } finally {
            source.performTouchInput { up() }
            compose.mainClock.autoAdvance = true
        }
        val target = ghost?.target ?: -1
        assertTrue("Auto-scroll did not reach a later page: $ghost", target >= 2)
        compose.runOnIdle {
            assertEquals(target,notes.notebook.current)
            assertTrue(notes.notebook.pages[0].strokes.isEmpty())
            assertEquals(1,notes.document.strokes.size)
            val moved=selectionBounds(notes.document.strokes,notes.selection)!!
            val landing=requireNotNull(expected)
            assertEquals(landing.x.coerceIn(0f,.8f),moved.minX,.003f)
            assertEquals(landing.y.coerceIn(0f,.8f),moved.minY,.003f)
            notes.undo(); assertEquals(before,notes.notebook.pages[0].strokes)
            assertTrue(notes.notebook.pages[target].strokes.isEmpty())
        }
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
