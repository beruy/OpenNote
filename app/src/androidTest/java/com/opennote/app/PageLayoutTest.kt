package com.opennote.app

import android.app.Application
import android.content.ClipData
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Integration tests use their own storage and preferences, never the user's notebook library. */
class PageLayoutTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var notes: NoteViewModel
    private lateinit var directory: File
    private lateinit var application: IsolatedApplication
    private val store = ViewModelStore()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Before fun initialize() {
        val context = instrumentation.targetContext
        directory = Files.createTempDirectory(context.cacheDir.toPath(),"page-layout-").toFile()
        application = IsolatedApplication(context,directory)
        instrumentation.runOnMainSync { notes = NoteViewModel(application);store.put("notes",notes) }
    }
    @After fun close() {
        compose.waitUntil(10000) { !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { store.clear() }
        application.cleanPreferences()
        directory.deleteRecursively()
    }
    @Test fun libraryDragTargetsTheVisiblePageAndKeepsOpacityAndEditableText() {
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.createNotebook("Reusable notes")
            notes.add(Ink(objectPoints(.3f, .3f, .55f, .4f), 0x80123456.toInt(), 22f, InkTool.TEXT, text = "Reusable"))
            notes.select(setOf(0))
            notes.saveSelectionAsSticker("Saved text")
            notes.addPage()
            notes.applyPaper(PageTemplate.BLANK, PaperStyle(), false, PageSize().landscape())
            notes.goToPage(0)
        }
        val areas = mutableMapOf<Int, CanvasDropArea>()
        compose.setContent { MaterialTheme { Row(Modifier.fillMaxSize()) {
            var drag by remember { mutableStateOf<LibraryDrag?>(null) }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                ContinuousPages(notes, Modifier.fillMaxSize()) { index, modifier ->
                    NoteCanvas(notes, EditorTool.HAND, true, 3f, {}, modifier = modifier.testTag("library-page-$index"), pageIndex = index,
                        onDropAreaChanged = { if (it == null) areas.remove(index) else areas[index] = it })
                }
            }
            LibraryPanel(notes, Modifier.fillMaxHeight(), {}, { drag = it }, { cancelled ->
                val moving = drag
                drag = null
                if (!cancelled && moving != null) {
                    val target = areas.entries.firstOrNull { it.value.normalizedAt(moving.position) != null }
                    target?.value?.normalizedAt(moving.position)?.let { notes.placeLibraryItem(moving.source, it, target.key) }
                }
            }, drag)
        } } }
        compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasTestTag("library-page-0")))
            .performScrollToIndex(1)
        compose.runOnIdle { notes.activateCanvasPage(0) }
        val item = compose.onNodeWithContentDescription("Saved text")
        val target = compose.onNodeWithTag("library-page-1").fetchSemanticsNode().boundsInRoot.center
        val start = item.fetchSemanticsNode().boundsInRoot.center
        item.performTouchInput {
            down(center)
            advanceEventTime(700)
            moveTo(center + Offset(-4f, 0f), 30)
            moveTo(center + target - start, 400)
            up()
        }
        compose.waitUntil(10000) { notes.notebook.pages[1].strokes.isNotEmpty() }
        compose.runOnIdle {
            assertEquals(1, notes.notebook.current)
            assertEquals(1, notes.notebook.pages[0].strokes.size)
            val placed = notes.notebook.pages[1].strokes.single()
            assertEquals("Reusable", placed.text)
            assertEquals(0x80, placed.color ushr 24)
            assertEquals(InkTool.TEXT, placed.tool)
            assertEquals(.5f, (placed.points[0].x + placed.points[2].x) / 2, .05f)
            notes.undo()
            assertTrue(notes.notebook.pages[1].strokes.isEmpty())
        }
    }
    @Test fun nativePictureDragDropsOnTheVisibleLandscapePage() {
        val context = instrumentation.targetContext
        val cache = File(context.cacheDir, "shared").apply { mkdirs() }
        val file = File.createTempFile("drop-test-", ".png", cache)
        try {
            val bitmap = Bitmap.createBitmap(24, 16, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.RED)
            try { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } } finally { bitmap.recycle() }
            val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
            val clip = ClipData.newUri(context.contentResolver, "Picture", uri)
            val dragging = java.util.concurrent.CountDownLatch(1)
            lateinit var sourceView: View
            lateinit var hostView: View
            compose.runOnIdle {
                notes.createNotebook("Drag test")
                notes.addPage()
                notes.applyPaper(PageTemplate.GRID, PaperStyle(), false, PageSize().landscape())
                notes.goToPage(0)
            }
            compose.setContent { MaterialTheme { Row(Modifier.fillMaxSize()) {
                hostView = LocalView.current
                AndroidView(factory = { uiContext -> View(uiContext).apply {
                    sourceView = this
                    setOnLongClickListener { source ->
                        source.startDragAndDrop(clip, View.DragShadowBuilder(source), null,
                            View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ).also { if (it) dragging.countDown() }
                    }
                } }, modifier = Modifier.weight(.25f).fillMaxSize().testTag("picture-source"))
                Box(Modifier.weight(.75f).fillMaxSize()) {
                    ContinuousPages(notes, Modifier.fillMaxSize()) { index, modifier ->
                        NoteCanvas(notes, EditorTool.LASSO, false, 3f, {}, modifier = modifier.testTag("drop-page-$index"), pageIndex = index,
                            onExternalDrop = { drag, at -> notes.importDroppedContent(drag, at, index, null) })
                    }
                }
            } } }
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
            compose.runOnIdle {
                notes.activateCanvasPage(0)
                assertEquals(0, notes.notebook.current)
            }
            val target = compose.onNodeWithTag("drop-page-1").fetchSemanticsNode().boundsInRoot.center
            var start = Offset.Zero
            var end = Offset.Zero
            compose.runOnIdle {
                val sourceLocation = IntArray(2).also(sourceView::getLocationOnScreen)
                val hostLocation = IntArray(2).also(hostView::getLocationOnScreen)
                start = Offset(sourceLocation[0] + sourceView.width / 2f, sourceLocation[1] + sourceView.height / 2f)
                end = target + Offset(hostLocation[0].toFloat(), hostLocation[1].toFloat())
            }
            val downTime = SystemClock.uptimeMillis()
            fun touch(action: Int, at: Offset) {
                val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, at.x, at.y, 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                try {
                    check(instrumentation.uiAutomation.injectInputEvent(event, true)) { "Android rejected a drag input event" }
                } finally { event.recycle() }
            }
            touch(MotionEvent.ACTION_DOWN, start)
            try {
                assertTrue("Android did not start the picture drag",
                    dragging.await((ViewConfiguration.getLongPressTimeout() + 2500).toLong(), java.util.concurrent.TimeUnit.MILLISECONDS))
                for (step in 1..15) {
                    touch(MotionEvent.ACTION_MOVE, start + (end - start) * (step / 15f))
                    SystemClock.sleep(20)
                }
                touch(MotionEvent.ACTION_UP, end)
            } finally {
                runCatching { touch(MotionEvent.ACTION_CANCEL, end) }
            }
            compose.waitUntil(10000) { notes.notebook.pages[1].strokes.any { it.tool == InkTool.IMAGE } }
            compose.runOnIdle {
                assertTrue(notes.notebook.pages[0].strokes.isEmpty())
                val image = notes.notebook.pages[1].strokes.single()
                assertEquals(InkTool.IMAGE, image.tool)
                assertEquals(.5f, (image.points[0].x + image.points[2].x) / 2, .04f)
            }
        } finally { file.delete() }
    }
    @Test fun continuousDrawingAndUndoTargetThePageUnderThePointer() {
        compose.setContent {
            MaterialTheme {
                if (notes.ready && notes.library.selected != null) ContinuousPages(notes,Modifier.fillMaxSize()) { index,modifier ->
                    NoteCanvas(notes,EditorTool.PEN,false,3f,{},modifier = modifier.testTag("canvas-$index"),pageIndex = index)
                }
            }
        }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.createNotebook("Isolated test")
            notes.addPage()
            notes.applyPaper(PageTemplate.GRID,PaperStyle(),false,PageSize().landscape())
            notes.goToPage(0)
        }
        compose.onNodeWithTag("canvas-0").performTouchInput {
            swipe(center-Offset(40f,0f),center+Offset(40f,0f),180)
        }
        compose.runOnIdle {
            assertEquals(1,notes.notebook.pages[0].strokes.size)
            assertTrue(notes.notebook.pages[1].strokes.isEmpty())
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        compose.onNodeWithTag("canvas-1").performTouchInput {
            swipe(center-Offset(40f,0f),center+Offset(40f,0f),180)
        }
        compose.runOnIdle {
            assertEquals(1,notes.notebook.current)
            assertEquals(1,notes.notebook.pages[0].strokes.size)
            assertEquals(1,notes.notebook.pages[1].strokes.size)
            notes.undo()
            assertEquals(1,notes.notebook.pages[0].strokes.size)
            assertTrue(notes.notebook.pages[1].strokes.isEmpty())
            notes.redo()
            assertEquals(1,notes.notebook.pages[1].strokes.size)
        }
    }
    @Test fun zoomRequestsChangeTheActiveContinuousPageAndFitCanRestoreIt() {
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.createNotebook("Zoom test")
            notes.add(Ink(listOf(InkPoint(.35f, .35f), InkPoint(.55f, .5f)), 0xFF2456D9.toInt(), 4f))
        }
        var renderedZoom = 0f
        compose.setContent { MaterialTheme {
            ContinuousPages(notes, Modifier.fillMaxSize()) { index, modifier ->
                NoteCanvas(notes, EditorTool.HAND, true, 3f,
                    { if (index == notes.notebook.current) renderedZoom = it }, modifier = modifier, pageIndex = index)
            }
        } }
        compose.waitUntil(10000) { renderedZoom > 0f }
        compose.runOnIdle { notes.selectZoomLevel(2f) }
        compose.waitUntil(10000) { kotlin.math.abs(renderedZoom - 2f) < .001f }
        compose.runOnIdle { notes.zoomToPageContent() }
        compose.waitUntil(10000) { notes.zoomRequest == null && renderedZoom > 2.1f }
        compose.runOnIdle { notes.fitPage() }
        compose.waitUntil(10000) { kotlin.math.abs(renderedZoom - 1f) < .001f }
    }
    @Test fun landscapePaperCanBeAppliedWithoutLosingInkHistory() {
        compose.setContent { MaterialTheme {
            if (notes.ready && notes.library.selected != null) PaperStyleDialog(notes) {}
        } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.createNotebook("Isolated paper test")
            notes.add(Ink(listOf(InkPoint(0.2f,0.2f),InkPoint(0.5f,0.5f)),123,3f))
        }
        compose.onNodeWithText("Landscape",useUnmergedTree = true).performScrollTo().performClick()
        compose.onNodeWithText("Apply to current page",useUnmergedTree = true).performClick()
        compose.runOnIdle {
            val landscape = notes.document.pageSize
            val reframed = notes.document.strokes.single()
            assertTrue(landscape.width > landscape.height)
            notes.undo()
            assertTrue(notes.document.pageSize.width < notes.document.pageSize.height)
            assertEquals(1, notes.document.strokes.size)
            notes.undo()
            assertTrue(notes.document.strokes.isEmpty())
            notes.redo()
            assertEquals(1, notes.document.strokes.size)
            notes.redo()
            assertEquals(landscape, notes.document.pageSize)
            assertEquals(reframed, notes.document.strokes.single())
        }
    }
    @Test fun fingerScrollingInReadModeDoesNotCreateInk() {
        compose.setContent { MaterialTheme {
            if (notes.ready && notes.library.selected != null) ContinuousPages(notes,Modifier.fillMaxSize()) { index,modifier ->
                NoteCanvas(notes,EditorTool.HAND,true,3f,{},modifier = modifier.testTag("canvas-$index"),pageIndex = index)
            }
        } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.createNotebook("Isolated scroll test")
            notes.applyPaper(PageTemplate.BLANK,PaperStyle(),false,PageSize().landscape())
            repeat(3) { notes.addPage() }
            notes.goToPage(0)
        }
        compose.onNodeWithTag("canvas-0").performTouchInput { swipeUp(durationMillis = 200) }
        compose.onNode(hasScrollToIndexAction()).assert(SemanticsMatcher("List moved after finger drag") {
            it.config[SemanticsProperties.VerticalScrollAxisRange].value() > 0f
        })
        compose.runOnIdle { assertTrue(notes.notebook.pages.all { it.strokes.isEmpty() }) }
    }
    private class IsolatedApplication(private val context: Context,private val directory: File): Application() {
        private val prefix = "page-test-${UUID.randomUUID()}-"
        private val names = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir(): File = directory
        override fun getSharedPreferences(name: String,mode: Int): SharedPreferences {
            names += prefix+name
            return context.getSharedPreferences(prefix+name,mode)
        }
        fun cleanPreferences() { names.forEach(context::deleteSharedPreferences) }
    }
}
