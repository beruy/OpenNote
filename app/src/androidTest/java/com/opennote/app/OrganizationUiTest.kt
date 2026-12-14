package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.view.WindowManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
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

/** Every view-model here uses isolated files and preferences, outside the user's library. */
class OrganizationUiTest {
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
    @Test fun shapePanelExposesCartesianAxesAlignmentSwitchAndSetSquareVariants() {
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme {
            ShapePanel(ShapeKind.RECTANGLE,ShapeStyle(),null,.5f,5,0f,{}, {_,_,_,_,_->},
                drawingTools={ShapeDrawingTools(notes,{})})
        } }
        compose.waitUntil(10000) {notes.ready}
        compose.onNodeWithContentDescription("2D Cartesian axes",useUnmergedTree=true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Shape snap to align").performScrollTo().assertIsOn().performClick().assertIsOff()
        compose.runOnIdle {
            assertFalse(notes.shapeSnapAlign)
            assertFalse(application.getSharedPreferences("editor_preferences",Context.MODE_PRIVATE).getBoolean("shape_snap_align",true))
        }
        compose.onNodeWithText("Set square").performScrollTo().performClick()
        compose.onNodeWithText("Set square · 30° / 60°").performClick()
        compose.runOnIdle { assertTrue(notes.showsRuler(RulerKind.TRIANGLE_30_60)) }
        val preview=compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
        File(instrumentation.targetContext.filesDir,"geometry-tools-panel.png").outputStream().use {
            preview.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }
    }
    @Test fun shapeDrawingConnectsFromAnExistingEndpointAndCanDisableSnapping() {
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme {
            NoteCanvas(notes,EditorTool.SHAPE,false,4f,{},Modifier.testTag("geometry-canvas"))
        } }
        compose.waitUntil(10000) {notes.ready}
        val spec=ShapeSpec(ShapeKind.LINE,listOf(InkPoint(.2f,.3f),InkPoint(.4f,.3f)))
        val original=Ink(spec.outline(4f),0xFF111111.toInt(),4f,InkTool.SHAPE,spec)
        compose.runOnIdle {notes.createNotebook("Isolated geometry");notes.add(original);notes.select(emptySet())}
        compose.waitForIdle()
        fun screen(p: InkPoint): androidx.compose.ui.geometry.Offset {
            var out=androidx.compose.ui.geometry.Offset.Zero
            compose.runOnIdle {val view=notes.viewportState.value;val at=view.toScreen(InkPoint(p.x*notes.document.pageSize.width,p.y*notes.document.pageSize.height));out=androidx.compose.ui.geometry.Offset(at.x,at.y)}
            return out
        }
        val start=screen(InkPoint(.4f,.3f));val end=screen(InkPoint(.7f,.6f))
        val canvas = compose.onNodeWithTag("geometry-canvas")
        fun orangePixels(): Int {
            val bitmap = canvas.captureToImage().asAndroidBitmap()
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return pixels.count { it == 0xFFF47B20.toInt() || it == 0xFFB54708.toInt() }
        }
        val idleOrange = orangePixels()
        canvas.performTouchInput { down(start); moveTo(end,400) }
        assertTrue("Live drawing must show orange measurements", orangePixels() > idleOrange + 12)
        canvas.performTouchInput { up() }
        assertEquals("Measurement overlays must disappear on release", idleOrange, orangePixels())
        compose.runOnIdle {
            assertEquals(2,notes.document.strokes.size)
            assertEquals(original,notes.document.strokes.first())
            val first=notes.document.strokes.last().shape!!.controls.first()
            assertEquals(.4f,first.x,.00001f);assertEquals(.3f,first.y,.00001f)
            notes.select(emptySet());notes.selectShapeSnapAlign(false)
        }
        val freeStart=screen(InkPoint(.1f,.7f));val freeEnd=screen(InkPoint(.404f,.304f))
        compose.onNodeWithTag("geometry-canvas").performTouchInput {down(freeStart);moveTo(freeEnd,400);up()}
        compose.runOnIdle {
            assertEquals(3,notes.document.strokes.size)
            val last=notes.document.strokes.last().shape!!.controls.last()
            assertEquals(.404f,last.x,.0001f);assertEquals(.304f,last.y,.0001f)
        }
    }
    @Test fun wifiAcknowledgesOnlyAfterTheIncomingPatchCanBeReadFromDisk() {
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle { notes.createNotebook("Isolated Wi-Fi save") }
        compose.waitUntil(10000) { !notes.status.startsWith("Saving") }
        val libraryDir = File(directory, "library")
        val index = File(libraryDir, LibraryStore.INDEX_NAME)
        val originalIndex = File(libraryDir, "original.index")
        assertTrue(index.renameTo(originalIndex))
        assertTrue(index.mkdir())
        val patch = compose.runOnIdle {
            val base = notes.library
            val book = requireNotNull(base.selected)
            val ink = Ink(objectPoints(.1f, .1f, .3f, .2f), 0, 24f, InkTool.TEXT, text = "Peer edit")
            val next = base.metadata(book.id) {
                it.copy(modified = it.modified + 1, notebook = it.notebook.withPage(it.notebook.page.add(ink)))
            }
            LocalSyncPatch.between(base, next)
        }
        var acknowledged: Boolean? = null
        compose.runOnIdle {
            notes.applyLocalSyncPatch(patch) { acknowledged = it }
            assertNull(acknowledged)
        }
        compose.waitUntil(10000) { acknowledged != null }
        assertEquals(false, acknowledged)
        assertTrue(index.delete())
        assertTrue(originalIndex.renameTo(index))
        compose.runOnIdle {
            acknowledged = null
            notes.applyLocalSyncPatch(patch) { success ->
                assertEquals("Peer edit", LibraryStore(libraryDir).read()?.selected?.notebook?.page?.strokes?.single()?.text)
                acknowledged = success
            }
            assertNull(acknowledged)
        }
        compose.waitUntil(10000) { acknowledged != null }
        assertEquals(true, acknowledged)
    }

    @Test fun lastEditIsSavedAndRetriedWhenTheAppImmediatelyGoesToTheBackground() {
        compose.waitUntil(10000) { notes.ready }
        val seed = compose.runOnIdle {
            notes.createNotebook("Isolated background sync")
            notes.library
        }
        compose.waitUntil(10000) { !notes.status.startsWith("Saving") }
        val libraryDir = File(directory, "library")
        val cloud = java.util.concurrent.atomic.AtomicReference(CloudSyncResult(CloudFile("isolated-background", 1), seed))
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        val persistedAtUpload = java.util.concurrent.atomic.AtomicBoolean(true)
        val remote = object : CloudLibraryStore {
            override fun findLibrary() = cloud.get().file
            override fun readLibrary(file: CloudFile) = cloud.get().library
            override fun writeLibrary(expected: CloudFile?, library: NotebookLibrary): CloudFile {
                val saved = LibraryStore(libraryDir).read()
                if (saved?.selected?.notebook?.page?.strokes?.single()?.text != "Last edit") persistedAtUpload.set(false)
                if (attempts.incrementAndGet() == 1) throw java.io.IOException("Simulated network interruption")
                val file = requireNotNull(expected)
                return file.copy(version = file.version + 1).also { cloud.set(CloudSyncResult(it, library)) }
            }
        }
        try {
            compose.runOnIdle {
                notes.cloudStoreFactory = { _, _ -> remote }
                notes.onCloudAuthorized("isolated-background-token")
                notes.onAppForeground()
            }
            compose.waitUntil(10000) { notes.lastCloudSync > 0 && !notes.cloudBusy }
            compose.runOnIdle {
                val ink = Ink(objectPoints(.1f, .1f, .3f, .2f), 0, 24f, InkTool.TEXT, text = "Last edit")
                notes.add(ink)
                notes.onAppBackground()
            }
            compose.waitUntil(15000) { cloud.get().file.version == 2L }
            assertEquals(2, attempts.get())
            assertTrue(persistedAtUpload.get())
            assertEquals("Last edit", cloud.get().library.selected?.notebook?.page?.strokes?.single()?.text)
        } finally {
            compose.runOnIdle { notes.disconnectCloud(); notes.onAppBackground() }
        }
    }

    @Test fun syncStartsDuringContinuousWritingAndKeepsIncomingInkAfterAnUploadRace() {
        compose.setContent { MaterialTheme { Text(notes.cloudStatus) } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle { notes.createNotebook("Isolated realtime test") }
        val lock=Any()
        val started=java.util.concurrent.CountDownLatch(1)
        val release=java.util.concurrent.CountDownLatch(1)
        val remote=object : CloudLibraryStore {
            var value=notes.library
            var file=CloudFile("isolated-server",1)
            var firstSize=-1
            var block=true
            override fun findLibrary()=synchronized(lock) { file }
            override fun readLibrary(file: CloudFile)=synchronized(lock) { value }
            override fun writeLibrary(expected: CloudFile?,library: NotebookLibrary): CloudFile {
                if (block) {
                    firstSize=library.selected!!.notebook.page.strokes.size
                    block=false;started.countDown();release.await(5,java.util.concurrent.TimeUnit.SECONDS)
                }
                return synchronized(lock) {
                    if (expected != file) throw CloudVersionChanged()
                    value=library;file=file.copy(version=file.version+1);file
                }
            }
        }
        fun stroke(text: String)=Ink(objectPoints(.1f,.1f,.3f,.2f),0xFF111111.toInt(),24f,InkTool.TEXT,text=text)
        try {
            compose.runOnIdle {
                notes.cloudStoreFactory={ _,_ -> remote }
                notes.onCloudAuthorized("isolated-test-token")
                notes.onAppForeground()
            }
            compose.waitUntil(5000) { notes.lastCloudSync > 0 && !notes.cloudBusy }
            repeat(20) { i ->
                compose.runOnIdle { notes.add(stroke("Local $i")) }
                Thread.sleep(80)
            }
            assertTrue("Uploads must start before the pen rests",started.await(1,java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(remote.firstSize in 1..19)
            synchronized(lock) {
                remote.value=remote.value.copy(books=remote.value.books.map { it.copy(modified=it.modified+1,
                    notebook=Notebook(listOf(it.notebook.page.add(stroke("Remote stroke")))) ) })
                remote.file=remote.file.copy(version=remote.file.version+1)
            }
            release.countDown()
            compose.waitUntil(15000) { notes.document.strokes.size == 21 && synchronized(lock) { remote.value.selected!!.notebook.page.strokes.size == 21 } }
            compose.runOnIdle {
                assertEquals(1,notes.library.books.size)
                assertEquals((0 until 20).map { "Local $it" }.toSet()+"Remote stroke",notes.document.strokes.map { it.text }.toSet())
            }
        } finally { release.countDown();compose.runOnIdle { notes.disconnectCloud();notes.onAppBackground() } }
    }
    @Test fun connectorMenuDrawsAnAttachedArrowAndChangesItToZigzag() {
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme {
            NoteCanvas(notes,EditorTool.SHAPE,false,3f,{})
        } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.createNotebook("Connector test")
            fun box(x: Float,y: Float,kind: ShapeKind,color: Int) {
                val spec=ShapeSpec(kind,listOf(InkPoint(x,y),InkPoint(x+.2f,y+.15f)))
                notes.add(Ink(spec.outline(3f),color,3f,InkTool.SHAPE,spec,fillColor=(color and 0xFFFFFF) or 0x50000000))
            }
            box(.15f,.3f,ShapeKind.RECTANGLE,0xFFBB7700.toInt())
            box(.65f,.6f,ShapeKind.ELLIPSE,0xFF3388CC.toInt())
            notes.select(setOf(0))
        }
        compose.onNodeWithContentDescription("Connector").performClick()
        val layer=compose.onNodeWithContentDescription("Connector canvas: drag a blue anchor to another object")
        layer.assertIsDisplayed()
        var from=androidx.compose.ui.geometry.Offset.Zero
        var to=androidx.compose.ui.geometry.Offset.Zero
        compose.runOnIdle {
            fun at(p: InkPoint): androidx.compose.ui.geometry.Offset {
                val view=notes.viewportState.value
                val s=view.toScreen(InkPoint(p.x*view.pageSize.width,p.y*view.pageSize.height))
                return androidx.compose.ui.geometry.Offset(s.x,s.y)
            }
            from=at(notes.document.strokes[0].connectorAnchors(notes.document.pageSize)[1])
            to=at(notes.document.strokes[1].connectorAnchors(notes.document.pageSize)[3])
        }
        layer.performTouchInput { swipe(from,to,600) }
        compose.runOnIdle {
            assertEquals(3,notes.document.strokes.size)
            assertNotNull(notes.document.strokes.last().shape!!.connector!!.end)
            assertEquals(.15f,notes.document.strokes[0].shape!!.controls[0].x)
            assertEquals(.3f,notes.document.strokes[0].shape!!.controls[0].y)
            assertEquals(notes.document.strokes[0].connectorAnchors(notes.document.pageSize)[1],notes.document.strokes.last().shape!!.controls[0])
        }
        compose.onNodeWithContentDescription("Connector type").performClick()
        compose.onNodeWithText("Elbow / zigzag").performClick()
        compose.runOnIdle {
            assertEquals(ConnectorRoute.ELBOW,notes.document.strokes.last().shape!!.connector!!.route)
            notes.select(setOf(0))
            notes.transformSelection(.02f,0f,1f)
            assertEquals(notes.document.strokes[0].connectorAnchors(notes.document.pageSize)[1],notes.document.strokes.last().shape!!.controls[0])
            assertNotNull(notes.document.strokes.last().shape!!.connector!!.end)
            notes.select(setOf(2))
        }
        compose.onRoot().captureToImage().asAndroidBitmap().let { bitmap ->
            try { File(instrumentation.targetContext.cacheDir,"connector-zigzag.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
            } } finally { bitmap.recycle() }
        }
    }
    @Test fun editorToolbarMenusAndPageOverviewRetainTheActiveTool() {
        compose.setContent { MaterialTheme {
            CompositionLocalProvider(LocalFileActions provides FileActions({}, {}, {}, {}, {})) {
                if (notes.ready) NotebookWorkspace(notes)
            }
        } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.createNotebook("Toolbar test")
            notes.openNotebook(notes.library.selectedId!!)
        }
        compose.onNodeWithContentDescription("Highlighter").performClick().assertIsSelected()
        val bookId = notes.library.selectedId
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Rename").performClick()
        compose.onNodeWithText("Name").performTextReplacement("Renamed toolbar test")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Save").performClick()
        compose.runOnIdle {
            assertEquals(bookId, notes.library.selectedId)
            assertEquals("Renamed toolbar test", notes.library.selected!!.name)
        }
        compose.onNodeWithContentDescription("Highlighter").assertIsSelected()
        compose.onRoot().captureToImage().asAndroidBitmap().let { bitmap ->
            try {
                File(instrumentation.targetContext.cacheDir, "reference-editor-toolbar.png").outputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
            } finally { bitmap.recycle() }
        }
        compose.onNodeWithContentDescription("Show quick controls").performClick()
        compose.onNodeWithContentDescription("Hide quick controls").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Navigation menu").performClick()
        compose.onNodeWithText("Search").assertIsDisplayed()
        compose.onNodeWithText("Insert").performClick()
        compose.onNodeWithText("Insert").performClick()
        compose.onNodeWithText("Search").assertIsDisplayed()
        compose.onNodeWithText("Insert").performClick()
        compose.onNodeWithText("Insert page after").performClick()
        compose.runOnIdle { assertEquals(2, notes.notebook.pages.size) }
        compose.onNodeWithContentDescription("All pages, bookmarks and outline").performClick()
        compose.onNodeWithText("All pages").assertIsDisplayed()
        compose.onNodeWithContentDescription("Page 1 actions").performClick()
        compose.onNodeWithText("Add to outline").assertIsDisplayed()
        compose.onNode(isDialog()).captureToImage().asAndroidBitmap().let { bitmap ->
            try {
                File(instrumentation.targetContext.cacheDir, "reference-page-menu.png").outputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
            } finally { bitmap.recycle() }
        }
        compose.onNodeWithText("Rotate right").performClick()
        compose.runOnIdle { assertEquals(PageSize().landscape(), notes.notebook.pages[0].pageSize) }
        compose.onNode(hasContentDescription("Undo") and hasAnyAncestor(isDialog())).performClick()
        compose.runOnIdle { assertEquals(PageSize(), notes.notebook.pages[0].pageSize) }
        compose.onNodeWithContentDescription("Back to note").performClick()
        compose.onNodeWithContentDescription("Highlighter").assertIsSelected()
        compose.onNodeWithContentDescription("View mode").performClick()
        compose.onNodeWithContentDescription("Drawing tools").assertDoesNotExist()
        compose.onNodeWithContentDescription("Return to editing").performClick()
        compose.onNodeWithContentDescription("Highlighter").assertIsSelected()
    }

    @Test fun pageHeadingEditorAndContentsNavigateToTheCorrectPage() {
        var editing by mutableStateOf(true)
        var contents by mutableStateOf(false)
        compose.setContent { MaterialTheme {
            if (notes.ready && notes.library.selected != null) {
                if (editing) PageHeadingEditor(null,{ editing = false }) {
                    notes.setPageHeading(notes.notebook.current,it);editing = false;contents = true
                }
                if (contents) OutlineDialog(notes) { contents = false }
            }
        } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle { notes.createNotebook("Outline test");notes.addPage() }
        compose.onNode(hasSetTextAction()).performTextInput("Second section")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Section",useUnmergedTree = true).performClick()
        compose.onNodeWithText("Save",useUnmergedTree = true).performClick()
        compose.runOnIdle {
            assertEquals(PageHeading("Second section",1),notes.notebook.pages[1].heading)
            notes.goToPage(0)
        }
        compose.onNodeWithText("Second section",useUnmergedTree = true).performClick()
        compose.runOnIdle { assertEquals(1,notes.notebook.current);assertFalse(contents) }
    }
    @Test fun editorBackReturnsToTheCurrentNotebooksFolderAfterSwitchingOrMovingIt() {
        compose.setContent { MaterialTheme {
            CompositionLocalProvider(LocalFileActions provides FileActions({}, {}, {}, {}, {})) {
                if (notes.ready) NotebookWorkspace(notes)
            }
        } }
        compose.waitUntil(10000) { notes.ready }
        var nestedId = ""
        var rootId = ""
        var child = ""
        compose.runOnIdle {
            notes.addFolder("Physics")
            notes.addFolder("Mechanics", "Physics")
            child = notes.library.folderChildren("Physics").single().id
            notes.createNotebook("Root notebook")
            rootId = notes.library.selectedId!!
            notes.createNotebook("Nested notebook", child)
            nestedId = notes.library.selectedId!!
            notes.openNotebook(nestedId)
        }
        compose.onNodeWithContentDescription("Back to library").performClick()
        compose.onNodeWithText("Nested notebook", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Root notebook", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Back to the parent folder").assertIsDisplayed()
        compose.onNodeWithText("Nested notebook", useUnmergedTree = true).performClick()
        compose.runOnIdle { notes.openNotebook(rootId) }
        compose.onNodeWithContentDescription("Back to library").performClick()
        compose.onNodeWithText("Root notebook", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Nested notebook", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Back to the parent folder").assertDoesNotExist()
        compose.runOnIdle {
            notes.openNotebook(nestedId)
            notes.metadata(nestedId, folder = "Physics")
        }
        compose.onNodeWithContentDescription("Back to library").performClick()
        compose.onNodeWithText("Nested notebook", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Folder Mechanics,", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Root notebook", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun nestedFolderNavigationAndRenameKeepNotebookIdentity() {
        compose.setContent { MaterialTheme {
            CompositionLocalProvider(LocalFileActions provides FileActions({},{},{},{},{})) {
                if (notes.ready) NotebookLibraryScreen(notes)
            }
        } }
        compose.waitUntil(10000) { notes.ready }
        var child = ""
        compose.runOnIdle {
            notes.addFolder("Courses");notes.addFolder("Math","Courses")
            child = notes.library.folderChildren("Courses").single().id
            notes.createNotebook("Algebra",child);notes.createNotebook("Home")
        }
        compose.onNodeWithContentDescription("Folder Courses,", substring = true).performClick()
        compose.onNodeWithContentDescription("Folder Math,", substring = true).performClick()
        compose.onNodeWithText("Algebra",useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Home",useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Files").performClick()
        compose.onNodeWithText("Rename folder",useUnmergedTree = true).performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("Advanced Math")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Save",useUnmergedTree = true).performClick()
        compose.runOnIdle {
            assertEquals(child,notes.library.books.first { it.name == "Algebra" }.folder)
            assertEquals("Courses / Advanced Math",notes.library.folderPath(child))
        }
        compose.onNodeWithContentDescription("Open library root").performClick()
        compose.onNodeWithText("Home",useUnmergedTree = true).assertIsDisplayed()
    }
    @Test fun folderSearchOpensTheMatchingFolderAndClearsTheQuery() {
        compose.setContent { MaterialTheme {
            CompositionLocalProvider(LocalFileActions provides FileActions({}, {}, {}, {}, {})) {
                if (notes.ready) NotebookLibraryScreen(notes)
            }
        } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.addFolder("Courses")
            notes.addFolder("Geometry", "Courses")
            val geometry = notes.library.folderChildren("Courses").single()
            notes.createNotebook("Homework", geometry.id)
        }
        compose.onNodeWithContentDescription("Search notes").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("geometry")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Homework", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Geometry").performClick()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText("Homework", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun tagFilterFindsNestedNotesAndIgnoresTrashedNotes() {
        compose.setContent { MaterialTheme { CompositionLocalProvider(LocalFileActions provides FileActions({}, {}, {}, {}, {})) {
            if (notes.ready) NotebookLibraryScreen(notes)
        } } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.addFolder("Science")
            notes.createNotebook("Tagged biology", "Science")
            notes.metadata(notes.library.selectedId!!, tags = "Biology, Exam")
            notes.createNotebook("Another subject")
            notes.metadata(notes.library.selectedId!!, tags = "Math")
            notes.createNotebook("Deleted biology")
            notes.metadata(notes.library.selectedId!!, tags = "Biology", trashed = true)
        }
        compose.onNodeWithContentDescription("Filter tag Biology").performScrollTo().performClick()
        compose.onNodeWithText("Tagged biology", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Another subject", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Deleted biology", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("All tags").performScrollTo().performClick()
        compose.onNodeWithText("Another subject", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun returningToAllNotesRevealsFoldersHiddenByATagFilter() {
        compose.setContent { MaterialTheme { CompositionLocalProvider(LocalFileActions provides FileActions({}, {}, {}, {}, {})) {
            if (notes.ready) NotebookLibraryScreen(notes)
        } } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.addFolder("Fizik11")
            notes.createNotebook("Physics", "Fizik11")
            notes.metadata(notes.library.selectedId!!,tags="Exam")
        }
        compose.onNodeWithContentDescription("Folder Fizik11,",substring=true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Filter tag Exam").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Folder Fizik11,",substring=true).assertDoesNotExist()
        compose.onNodeWithText("All notes",useUnmergedTree=true).performClick()
        compose.onNodeWithContentDescription("Folder Fizik11,",substring=true).assertIsDisplayed().performClick()
        compose.onNodeWithText("Physics",useUnmergedTree=true).assertIsDisplayed()
    }

    @Test fun customFolderColourCanBeChosenWithValidation() {
        var color by mutableIntStateOf(FOLDER_COLORS.first())
        compose.setContent { MaterialTheme { FolderColorPicker(color) { color = it } } }
        compose.onNode(hasSetTextAction()).performTextReplacement("GG0000")
        compose.onNodeWithText("Use custom colour").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("A20049")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Use custom colour").performClick()
        compose.runOnIdle { assertEquals(0xffa20049.toInt(), color) }
        compose.onNodeWithText("Selected: #A20049").assertIsDisplayed()
    }

    @Test fun pdfRangeDialogRejectsTooManyPagesAndReturnsSelectedIndices() {
        var imported: List<Int>? = null
        compose.setContent { MaterialTheme { PdfPageRangeDialog(500,200,"New notebook",{}) { imported = it } } }
        compose.onNode(hasSetTextAction()).performTextReplacement("1-201")
        compose.onNodeWithText("Import pages").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("2-3, 8")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Import pages",useUnmergedTree = true).performClick()
        compose.runOnIdle { assertEquals(listOf(1,2,7),imported) }
    }
    @Test fun selectedPdfPagesAppendToAnExistingNotebookWithoutReplacingItsPages() {
        compose.setContent { Text("Isolated PDF import test") }
        compose.waitUntil(10000) { notes.ready }
        val source = Notebook(listOf(NoteDocument(),NoteDocument(pageSize = PageSize().landscape()),
            NoteDocument(pageSize = PageSize(1000f,1000f))))
        val pdf = File(directory,"source.pdf")
        pdf.outputStream().use { NoteFiles.exportPdf(source,it) }
        var destination = ""
        compose.runOnIdle {
            notes.createNotebook("Keep existing")
            notes.setPageHeading(0,PageHeading("Original chapter"))
            notes.addPage();notes.goToPage(0)
            destination = notes.library.selectedId!!
            notes.inspectPdf(Uri.fromFile(pdf),destination,1)
        }
        compose.waitUntil(15000) { notes.pdfImportRequest != null && !notes.operationBusy }
        compose.runOnIdle { assertEquals(3,notes.pdfImportRequest!!.pageCount);notes.confirmPdfImport(listOf(2,0)) }
        compose.waitUntil(15000) { !notes.operationBusy && notes.notebook.pages.size == 4 }
        compose.runOnIdle {
            assertEquals(destination,notes.library.selectedId)
            assertEquals(PageHeading("Original chapter"),notes.notebook.pages[0].heading)
            assertEquals(1,notes.notebook.current)
            assertEquals(notes.notebook.pages[1].pageSize.width,notes.notebook.pages[1].pageSize.height,0.01f)
            assertTrue(notes.notebook.pages[1].strokes.single().isBackground)
            assertTrue(notes.notebook.pages[2].strokes.single().isBackground)
            assertTrue(notes.notebook.pages[3].strokes.isEmpty())
        }
    }
    @Test fun librarySplitKeepsHomeBesideEditableNoteAndResizes() {
        compose.setContent { MaterialTheme { WithFileActions(notes) { NotebookWorkspace(notes) } } }
        compose.waitUntil(10000) { notes.ready }
        var first = ""
        var second = ""
        compose.runOnIdle {
            notes.createNotebook("Split physics"); first = notes.library.selectedId!!
            notes.createNotebook("Split lecture"); second = notes.library.selectedId!!
        }
        compose.onNodeWithContentDescription("Options for Split lecture").performClick()
        compose.onNodeWithText("Open in split view").performClick()
        compose.onNodeWithContentDescription("Library pane").assertIsDisplayed()
        compose.onNodeWithContentDescription("Note pane").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(second, notes.library.selectedId)
            assertTrue(notes.libraryBesideEditor)
            assertNull(notes.splitBook)
            assertFalse(notes.askSplitPartner)
            notes.setPageHeading(0, PageHeading("Written in right pane"))
            assertEquals("Written in right pane", notes.library.selected!!.notebook.page.heading!!.title)
        }
        val divider = compose.onNodeWithContentDescription("Resize library and note panes")
        val before = divider.fetchSemanticsNode().boundsInRoot.center.x
        divider.performTouchInput { swipe(center, center + androidx.compose.ui.geometry.Offset(140f, 0f), 400) }
        val after = divider.fetchSemanticsNode().boundsInRoot.center.x
        assertTrue(after > before)
        val preview = compose.onRoot().captureToImage().asAndroidBitmap()
        File(instrumentation.targetContext.filesDir,"library-split-preview.png").outputStream().use {
            preview.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }
        compose.onNodeWithContentDescription("Notebook Split physics").performClick()
        compose.runOnIdle { assertEquals(first, notes.library.selectedId); assertTrue(notes.libraryBesideEditor) }
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Expand note").performClick()
        compose.onNodeWithContentDescription("Library pane").assertDoesNotExist()
        compose.runOnIdle {
            assertFalse(notes.libraryBesideEditor)
            notes.openInSplitView(second)
            notes.showNotebooks()
            assertFalse(notes.libraryBesideEditor)
            assertTrue(notes.showingLibrary)
        }
    }

    @Test fun homeCreatePanelOpensPersistentBlankCanvasWithoutReplacingExistingNotes() {
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme { WithFileActions(notes) { NotebookWorkspace(notes) } } }
        compose.waitUntil(10000) { notes.ready }
        var existing = ""
        compose.runOnIdle {
            notes.createNotebook("Existing lecture"); existing = notes.library.selectedId!!
            notes.setPageHeading(0,PageHeading("Keep this content"))
        }
        compose.onNodeWithText(HOME_TITLE).assertIsDisplayed()
        val preview = compose.onRoot().captureToImage().asAndroidBitmap()
        File(instrumentation.targetContext.filesDir,"home-preview.png").outputStream().use {
            preview.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }
        compose.onNodeWithContentDescription("Add folder or import").performClick()
        compose.onNodeWithText("Let’s get started").assertIsDisplayed()
        val panel = compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
        File(instrumentation.targetContext.filesDir,"home-create-preview.png").outputStream().use {
            panel.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }
        compose.onNodeWithText("File & Doc").performClick()
        compose.onNodeWithText("Import PDF / Office").assertIsDisplayed()
        compose.onNodeWithText("Canvas", useUnmergedTree = true).performClick()
        compose.runOnIdle {
            assertFalse(notes.showingLibrary)
            assertEquals(2, notes.library.books.size)
            assertEquals(1, notes.notebook.pages.size)
            assertTrue(notes.document.strokes.isEmpty())
            assertEquals(PageTemplate.BLANK, notes.document.template)
            assertEquals("Keep this content", notes.library.books.first { it.id == existing }.notebook.page.heading!!.title)
            val firstName = notes.library.selected!!.name
            notes.showNotebooks(); notes.createCanvas()
            assertEquals(3, notes.library.books.size)
            assertNotEquals(firstName, notes.library.selected!!.name)
            notes.showNotebooks()
        }
        compose.waitUntil(15000) { notes.status == "Saved" }
        val restored = LibraryStore(File(directory,"library")).read()!!
        assertEquals(3, restored.books.size)
        assertEquals("Keep this content", restored.books.first { it.id == existing }.notebook.page.heading!!.title)
    }

    @Test fun narrowHomeCreatesCanvasInTheBrowsedFolderAndReopensIt() {
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme {
            Box(Modifier.width(320.dp)) { WithFileActions(notes) { NotebookWorkspace(notes) } }
        } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle { notes.addFolder("Canvas plans") }
        compose.onNodeWithContentDescription("Home").assertDoesNotExist()
        compose.onNodeWithContentDescription("Search notes").assertIsDisplayed()
        compose.onNodeWithContentDescription("Folder Canvas plans,", substring = true).performClick()
        compose.onNodeWithContentDescription("Add folder or import").performClick()
        compose.onNodeWithText("Canvas", useUnmergedTree = true).performClick()
        var canvasId = ""
        compose.runOnIdle {
            assertFalse(notes.showingLibrary)
            canvasId = notes.library.selectedId!!
            assertEquals("Canvas plans", notes.library.selected!!.folder)
            notes.setPageHeading(0, PageHeading("Saved drawing"))
            notes.showNotebooks()
            notes.openNotebook(canvasId)
            assertEquals("Saved drawing", notes.document.heading!!.title)
            assertEquals(PageTemplate.BLANK, notes.document.template)
        }
        compose.waitUntil(15000) { notes.status == "Saved" }
        val restored = LibraryStore(File(directory,"library")).read()!!
        val canvas = restored.books.first { it.id == canvasId }
        assertEquals("Canvas plans", canvas.folder)
        assertEquals("Saved drawing", canvas.notebook.page.heading!!.title)
    }

    @Test fun homeRailTracksFavoritesAndCreatePanelResetsOnReopen() {
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme { WithFileActions(notes) { NotebookWorkspace(notes) } } }
        compose.waitUntil(10000) { notes.ready }
        compose.onNodeWithContentDescription("Home").assertIsSelected()
        compose.onNodeWithContentDescription("Favorites").performClick()
        compose.onNodeWithContentDescription("Favorites").assertIsSelected()
        compose.onNodeWithContentDescription("Home").assertIsNotSelected()
        compose.onNodeWithContentDescription("Home").performClick()
        compose.onNodeWithContentDescription("Create content").performClick()
        compose.onNodeWithText("File & Doc").performClick()
        compose.onNodeWithText("Import PDF / Office").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close create panel").performClick()
        compose.onNodeWithContentDescription("Create content").performClick()
        compose.onNodeWithText("Canvas", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Import PDF / Office").assertDoesNotExist()
        compose.onNodeWithContentDescription("Close create panel").performClick()
    }

    @Test fun deviceClipboardPastesTextImageAndPdfWithUndoAndKeepsOriginalPage() {
        compose.setContent { Text("Device clipboard import test") }
        compose.waitUntil(10000) { notes.ready }
        val context = instrumentation.targetContext
        val manager = context.getSystemService(android.content.ClipboardManager::class.java)
        var previous: android.content.ClipData? = null
        var clipboardCaptured = false
        val fixtures = File(context.cacheDir,"shared").also { it.mkdirs() }
        val image = File(fixtures,"clipboard-${UUID.randomUUID()}.png")
        val pdfFile = File(fixtures,"clipboard-${UUID.randomUUID()}.pdf")
        try {
            val bitmap = android.graphics.Bitmap.createBitmap(80,60,android.graphics.Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(android.graphics.Color.BLUE)
                image.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
            } finally { bitmap.recycle() }
            val pdf = android.graphics.pdf.PdfDocument()
            try {
                val page = pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(300,400,1).create())
                page.canvas.drawColor(android.graphics.Color.WHITE)
                pdf.finishPage(page);pdfFile.outputStream().use(pdf::writeTo)
            } finally { pdf.close() }
            fun uri(file: File) = androidx.core.content.FileProvider.getUriForFile(context,"${context.packageName}.files",file)
            compose.runOnIdle {
                previous = manager.primaryClip
                clipboardCaptured = true
                notes.createCanvas()
                manager.setPrimaryClip(android.content.ClipData.newPlainText("Copied passage","Copied from another app\nhttps://example.com/source"))
                notes.pasteDeviceClipboard()
            }
            compose.waitUntil(15000) { !notes.operationBusy && notes.document.strokes.isNotEmpty() }
            compose.runOnIdle {
                assertEquals("Copied from another app\nhttps://example.com/source",notes.document.strokes.single().text)
                notes.undo();assertTrue(notes.document.strokes.isEmpty())
                manager.setPrimaryClip(android.content.ClipData.newUri(context.contentResolver,"Copied image",uri(image)))
                notes.pasteDeviceClipboard()
            }
            compose.waitUntil(15000) { !notes.operationBusy && notes.document.strokes.isNotEmpty() }
            compose.runOnIdle {
                assertEquals(InkTool.IMAGE,notes.document.strokes.single().tool)
                assertFalse(notes.document.strokes.single().isBackground)
                notes.undo();assertTrue(notes.document.strokes.isEmpty())
                manager.setPrimaryClip(android.content.ClipData.newUri(context.contentResolver,"Copied PDF",uri(pdfFile)))
                notes.pasteDeviceClipboard()
            }
            compose.waitUntil(15000) { !notes.operationBusy && notes.notebook.pages.size == 2 }
            compose.runOnIdle {
                assertTrue(notes.notebook.pages.first().strokes.isEmpty())
                assertTrue(notes.document.strokes.single().isBackground)
                notes.undo();assertEquals(1,notes.notebook.pages.size)
                manager.setPrimaryClip(android.content.ClipData.newPlainText("Empty clipboard text",""))
                notes.pasteDeviceClipboard()
                assertEquals(1,notes.notebook.pages.size)
                assertTrue(notes.document.strokes.isEmpty())
                assertTrue(notes.operationMessage.orEmpty().contains("Copy text"))
            }
        } finally {
            compose.waitUntil(15000) { !notes.operationBusy }
            if (clipboardCaptured) compose.runOnIdle { previous?.let(manager::setPrimaryClip) ?: manager.clearPrimaryClip() }
            image.delete();pdfFile.delete()
        }
    }

    @Test fun penOpacitySurvivesQuickPaletteChangeAndPanelReopening() {
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme { WithFileActions(notes) { NotebookWorkspace(notes) } } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle { notes.createCanvas() }
        compose.onNodeWithContentDescription("Pen").performScrollTo().performClick().performClick()
        compose.onNodeWithContentDescription("Opacity").performScrollTo()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(sliderPercent(.44f, 0.01f..1f)) }
        compose.onNodeWithContentDescription("Close tool settings").performClick()
        compose.onNodeWithContentDescription("Red ink").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(112,notes.document.color ushr 24) }
        compose.onNodeWithContentDescription("Pen").performClick()
        compose.onNodeWithContentDescription("Opacity").performScrollTo()
        compose.onNodeWithText("43%").assertIsDisplayed()
        val preview = compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
        try {
            File(instrumentation.targetContext.filesDir,"students-love-opacity.png").outputStream().use {
                preview.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
            }
        } finally { preview.recycle() }
    }

    @Test fun highlighterTipPanelAppliesAndReopensWithChosenTip() {
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme { WithFileActions(notes) { NotebookWorkspace(notes) } } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle { notes.createCanvas() }
        compose.onNodeWithContentDescription("Highlighter").performScrollTo().performClick().performClick()
        compose.onNodeWithContentDescription("Square highlighter tip").performClick().assertIsSelected()
        compose.runOnIdle { assertTrue(notes.highlighterSquareTip) }
        val preview = compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
        try {
            File(instrumentation.targetContext.filesDir,"beginner-highlighter-panel.png").outputStream().use {
                preview.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
            }
        } finally { preview.recycle() }
        compose.onNodeWithContentDescription("Close tool settings").performClick()
        compose.onNodeWithContentDescription("Highlighter").performClick()
        compose.onNodeWithContentDescription("Square highlighter tip").assertIsSelected()
    }

    @Test fun measuringToolsCanBeCombinedAndToggledIndependently() {
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme { WithFileActions(notes) { NotebookWorkspace(notes) } } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle { notes.createCanvas() }
        fun toggle(label: String) {
            compose.onNodeWithContentDescription("Ruler and protractor").performScrollTo().performClick()
            compose.onNodeWithText(label).performClick()
        }
        fun expect(vararg kinds: InstrumentKind) = compose.runOnIdle {
            assertEquals(kinds.toSet(), notes.drawingInstruments.map { it.kind }.toSet())
        }
        toggle("Protractor")
        toggle(RulerKind.TRIANGLE.label)
        expect(InstrumentKind.PROTRACTOR, InstrumentKind.SET_SQUARE)
        toggle("Protractor")
        toggle("Ruler")
        expect(InstrumentKind.RULER, InstrumentKind.SET_SQUARE)
        toggle(RulerKind.TRIANGLE_30_60.label)
        expect(InstrumentKind.RULER, InstrumentKind.SET_SQUARE)
        compose.runOnIdle { assertTrue(notes.showsRuler(RulerKind.TRIANGLE_30_60)) }
        toggle("Protractor")
        expect(InstrumentKind.RULER, InstrumentKind.PROTRACTOR, InstrumentKind.SET_SQUARE)
        toggle(RulerKind.TRIANGLE_30_60.label)
        expect(InstrumentKind.RULER, InstrumentKind.PROTRACTOR)
    }

    @Test fun toolbarFirstTapShowsQuickFormattingAndSecondTapOpensEachToolSettings() {
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme { WithFileActions(notes) { NotebookWorkspace(notes) } } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle { notes.createCanvas() }
        val tools = listOf("Pen","Brush","Highlighter","Eraser","Lasso","Text","Study tape","Laser pointer","Read only: scroll and zoom")
        tools.forEach { label ->
            val button = compose.onNodeWithContentDescription(label)
            if (label != "Read only: scroll and zoom") button.performScrollTo()
            button.performClick()
            compose.onAllNodes(isPopup()).assertCountEquals(0)
            button.performClick()
            compose.onNode(isPopup()).assertIsDisplayed()
            val panelTop = compose.onNodeWithContentDescription("Tool settings panel").fetchSemanticsNode().positionOnScreen.y
            val buttonTopOnScreen = button.fetchSemanticsNode().positionOnScreen.y
            val buttonHeight = button.fetchSemanticsNode().boundsInRoot.height
            val buttonBottom = buttonTopOnScreen + buttonHeight
            assertTrue("$label panel starts at $panelTop but its button ends at $buttonBottom", panelTop >= buttonBottom)
            compose.onNodeWithText("Done",useUnmergedTree = true).performClick()
        }
        compose.onNodeWithContentDescription("Shapes").performScrollTo().performClick()
        compose.onAllNodes(isPopup()).assertCountEquals(0)
        compose.onNodeWithContentDescription("Shapes").performClick()
        compose.onNodeWithContentDescription("Choose line type",useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Cancel",useUnmergedTree = true).performClick()
    }

    @Test fun creativeBrushUsesWidePresetsWithoutChangingTheRegularPen() {
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme { WithFileActions(notes) { NotebookWorkspace(notes) } } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle { notes.createCanvas(); notes.selectWidth(4f) }
        compose.onNodeWithContentDescription("Brush").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Width 24").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(24f, notes.penWidth); assertEquals(4f, notes.document.width) }
        compose.onNodeWithContentDescription("Pen").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(4f, notes.penWidth) }
        compose.onNodeWithContentDescription("Brush").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(24f, notes.penWidth) }
    }

    @Test fun brushAndPenKeepIndependentColorAndLineType() {
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.createCanvas()
            val originalColor = notes.document.color
            notes.activateDrawingTool(false)
            notes.selectPenColor(0xFF123456.toInt())
            notes.selectPenLineStyle(ShapeLineStyle.DOTTED)
            notes.activateDrawingTool(true)
            assertEquals(originalColor, notes.penColor)
            assertEquals(ShapeLineStyle.SOLID, notes.penLineStyle)
            notes.selectPenColor(0xFF987654.toInt())
            notes.selectPenLineStyle(ShapeLineStyle.DASH_DOT)
            notes.savePenPreset()
            assertEquals(0xFF987654.toInt(), notes.penPresets.single().color)

            notes.activateDrawingTool(false)
            assertEquals(0xFF123456.toInt(), notes.penColor)
            assertEquals(ShapeLineStyle.DOTTED, notes.penLineStyle)
            notes.applyPenPreset(notes.penPresets.single())
            assertEquals(0xFF987654.toInt(), notes.penColor)
            assertEquals(ShapeLineStyle.DASH_DOT, notes.penLineStyle)
            assertEquals(0xFF123456.toInt(), notes.document.color)
        }
    }

    @Test fun bottomPageAndZoomControlsNavigateAndKeepTheLockedScale() {
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme { WithFileActions(notes) { NotebookWorkspace(notes) } } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.createCanvas()
            notes.addPage()
            notes.addPage()
            notes.openPage(0)
        }
        val zoom = compose.onNodeWithContentDescription("Zoom level")
        fun pick(percent: String) {
            zoom.performClick()
            compose.onNode(hasText(percent) and hasAnyAncestor(isPopup())).performScrollTo().performClick()
            zoom.assertTextContains(percent)
        }
        pick("50%")
        pick("200%")
        zoom.performClick()
        compose.onNodeWithText("Lock zoom").performScrollTo().performClick()
        zoom.assertTextContains("200%")
        compose.onNodeWithContentDescription("Go to page").performClick()
        compose.onNodeWithContentDescription("Previous page").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Increase page number").performClick()
        compose.onNodeWithText("Go").performClick()
        compose.runOnIdle {
            assertEquals(1, notes.notebook.current)
            assertTrue(notes.zoomLocked)
        }
        zoom.assertTextContains("200%")
        zoom.performClick()
        compose.onNode(hasText("50%") and hasAnyAncestor(isPopup())).assertIsNotEnabled()
        compose.onNodeWithText("Unlock zoom").performScrollTo().performClick()
        zoom.performClick()
        compose.onNodeWithText("Zoom to fit content").performScrollTo().performClick()
        zoom.assertTextContains("100%")
        compose.onNodeWithContentDescription("Go to page").performClick()
        compose.onNodeWithContentDescription("Next page").performClick()
        compose.runOnIdle { assertEquals(2, notes.notebook.current) }
    }

    @Test fun brushMenuUsesIndependentGestureAndStrokeSettings() {
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme { WithFileActions(notes) { NotebookWorkspace(notes) } } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.createCanvas()
            notes.activateDrawingTool(false)
            notes.selectStabilization(2)
            notes.selectPressureSensitivity(.3f)
        }

        val brush = compose.onNodeWithContentDescription("Brush")
        brush.performScrollTo().performClick().performClick()
        val type = compose.onNodeWithContentDescription("Choose brush type")
        fun choose(label: String) {
            type.performScrollTo().performClick()
            compose.onNode(hasText(label) and hasAnyAncestor(isPopup()) and hasClickAction())
                .performScrollTo().performClick()
        }
        val pressure = compose.onNodeWithContentDescription("Pressure sensitivity")
        for (style in listOf(PenStyle.GLOW, PenStyle.COMICS, PenStyle.SPILL, PenStyle.PENCIL)) {
            choose(style.label)
            pressure.assertDoesNotExist()
        }
        choose(PenStyle.DOTS.label)
        pressure.performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(60f) }
        compose.onNodeWithContentDescription("Stabilization").performScrollTo()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(80f) }
        compose.onNodeWithContentDescription("Brush thickness").performScrollTo()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(100f) }
        compose.onNodeWithContentDescription("Hold to draw shape").assertDoesNotExist()
        compose.onNodeWithContentDescription("Auto shapes while writing").assertDoesNotExist()
        compose.onNodeWithContentDescription("Scribble to erase").assertDoesNotExist()
        compose.onNodeWithContentDescription("Close tool settings").performClick()

        compose.onNodeWithContentDescription("Pen").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(2, notes.stabilization)
            assertEquals(.3f, notes.pressureSensitivity, .001f)
            assertTrue(notes.holdToShape)
            assertFalse(notes.scribbleToErase)
            assertEquals(3f, notes.penWidth, 0f)
        }
        brush.performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(PenStyle.DOTS, notes.penStyle)
            assertEquals(8, notes.stabilization)
            assertEquals(.6f, notes.pressureSensitivity, .001f)
            assertFalse(notes.scribbleToErase)
            assertEquals(30f, notes.penWidth, 0f)
        }
    }

    @Test fun penAndBrushFavoritesRestoreTheStrokeControls() {
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme { WithFileActions(notes) { NotebookWorkspace(notes) } } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle {
            notes.createCanvas()
            notes.activateDrawingTool(false)
        }
        val pen = compose.onNodeWithContentDescription("Pen")
        pen.performScrollTo().performClick().performClick()
        val pressure = compose.onNodeWithContentDescription("Pressure sensitivity")
        val smoothing = compose.onNodeWithContentDescription("Stabilization")
        val setProgress = androidx.compose.ui.semantics.SemanticsActions.SetProgress
        compose.onNodeWithText("Fountain").performScrollTo().performClick()
        pressure.performScrollTo().assertExists()
        compose.onNodeWithText("Ball").performScrollTo().performClick()
        pressure.assertDoesNotExist()
        compose.onNodeWithText("Calligraphy").performScrollTo().performClick()
        pressure.performScrollTo().performSemanticsAction(setProgress) { it(35f) }
        smoothing.performScrollTo().performSemanticsAction(setProgress) { it(70f) }
        compose.onNodeWithText("Save current pen as favorite").performScrollTo().performClick()
        pressure.performScrollTo().performSemanticsAction(setProgress) { it(90f) }
        smoothing.performScrollTo().performSemanticsAction(setProgress) { it(10f) }
        compose.onNodeWithText("Calligraphy · 22%").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(PenStyle.CALLIGRAPHY, notes.penStyle)
            assertEquals(.35f, notes.pressureSensitivity, .001f)
            assertEquals(7, notes.stabilization)
        }
        compose.onNodeWithContentDescription("Close tool settings").performClick()
        val brush = compose.onNodeWithContentDescription("Brush")
        brush.performScrollTo().performClick().performClick()
        compose.onNodeWithContentDescription("Choose brush type").performScrollTo().performClick()
        compose.onNode(hasText("Oil") and hasAnyAncestor(isPopup()) and hasClickAction()).performScrollTo().performClick()
        pressure.performScrollTo().performSemanticsAction(setProgress) { it(55f) }
        smoothing.performScrollTo().performSemanticsAction(setProgress) { it(40f) }
        compose.onNodeWithText("Save current brush as favorite").performScrollTo().performClick()
        pressure.performScrollTo().performSemanticsAction(setProgress) { it(10f) }
        smoothing.performScrollTo().performSemanticsAction(setProgress) { it(0f) }
        compose.onNodeWithText("Oil · 7%").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(PenStyle.OIL, notes.penStyle)
            assertEquals(.55f, notes.pressureSensitivity, .001f)
            assertEquals(4, notes.stabilization)
            notes.activateDrawingTool(false)
            assertEquals(.35f, notes.pressureSensitivity, .001f)
            assertEquals(7, notes.stabilization)
        }
    }

    @Test fun highlighterQuickSettingsMatchTheDetailPanel() {
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme { WithFileActions(notes) { NotebookWorkspace(notes) } } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle { notes.createCanvas(); notes.selectWidth(4f) }

        val highlighter = compose.onNodeWithContentDescription("Highlighter")
        highlighter.performScrollTo().performClick()
        compose.onNodeWithText("Straight line").performScrollTo().performClick()
        compose.onNodeWithText("Opacity 100%").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Opacity")
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(50f) }
        compose.runOnIdle {
            assertTrue(notes.straightHighlighter)
            assertEquals(129, notes.document.highlighterColor ushr 24)
        }
        android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK")
        ).use { it.readBytes() }
        compose.onNodeWithContentDescription("Highlighter width 7").performScrollTo().performClick()
        highlighter.performScrollTo().performClick()
        val panel = hasAnyAncestor(isPopup())
        compose.onNode(hasContentDescription("Highlighter thickness") and panel, useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
        compose.onNode(hasContentDescription("Custom color") and panel, useUnmergedTree = true)
            .performScrollTo().performClick()
        compose.onNodeWithText("RGB hex").performScrollTo().assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithContentDescription("Highlighter thickness").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(7f, notes.highlighterWidthSetting, 0f)
            assertEquals(4f, notes.document.width, 0f)
        }
    }

    @Test fun penLineTypesShowSamplesAndKeepChosenPatternForDrawing() {
        compose.setContent { com.opennote.app.ui.theme.OpenNoteTheme { WithFileActions(notes) { NotebookWorkspace(notes) } } }
        compose.waitUntil(10000) { notes.ready }
        compose.runOnIdle { notes.createCanvas() }
        compose.onNodeWithContentDescription("Pen").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Choose line type").performClick()
        compose.onNodeWithText("Dotted").assertDoesNotExist()
        compose.onNodeWithText("Dash-dot").assertDoesNotExist()
        compose.onNodeWithContentDescription("Dash-dot line").performClick()
        compose.runOnIdle { assertEquals(ShapeLineStyle.DASH_DOT,notes.penLineStyle) }
        compose.onNodeWithContentDescription("Pen").performClick()
        compose.onNode(isPopup()).assertIsDisplayed()
        compose.onNode(hasContentDescription("Choose line type") and hasAnyAncestor(isPopup()),useUnmergedTree = true).performScrollTo().performClick()
        compose.onNodeWithContentDescription("Dotted line").performClick()
        compose.runOnIdle { assertEquals(ShapeLineStyle.DOTTED,notes.penLineStyle) }
        val preview = compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
        File(instrumentation.targetContext.filesDir,"pen-pattern-panel.png").outputStream().use {
            preview.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }
        compose.onNodeWithText("Done",useUnmergedTree = true).performClick()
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
