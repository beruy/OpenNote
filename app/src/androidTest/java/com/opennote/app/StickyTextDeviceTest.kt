package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.*
import org.junit.Assert.*

class StickyTextDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val store = ViewModelStore()
    private lateinit var notes: NoteViewModel
    private lateinit var app: IsolatedApplication
    private lateinit var directory: File
    @Before fun setup() {
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "sticky-text-").toFile()
        app = IsolatedApplication(instrumentation.targetContext, directory)
        instrumentation.runOnMainSync { notes = NoteViewModel(app); store.put("notes", notes) }
        compose.waitUntil(15000) { notes.ready }
        compose.runOnIdle {
            notes.createNotebook("Study annotation test")
            notes.add(stickyNote(InkPoint(.5f,.5f), notes.document.pageSize).withStickyAuthor("Berna"))
            notes.select(setOf(0))
        }
    }
    @After fun close() {
        compose.waitUntil(15000) { !notes.operationBusy && !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { store.clear() }
        app.cleanPreferences(); directory.deleteRecursively()
    }
    @Test fun presetRecolorKeepsEachSelectedPapersOpacity() {
        compose.runOnIdle {
            val first = notes.document.strokes[0].copy(fillColor = 0x44FFE38A)
            notes.add(stickyNote(InkPoint(.15f, .15f), notes.document.pageSize, 0xAAC2E3FF.toInt()))
            notes.select(setOf(0))
            notes.recolorStickyNotes(requireNotNull(first.fillColor))
            val before = notes.document.strokes
            notes.select(setOf(0, 1))
            val pink = STICKY_COLORS[2]
            notes.recolorStickyNotesRgb(pink)
            assertEquals(withInkRgb(0x44FFE38A, pink), notes.document.strokes[0].fillColor)
            assertEquals(withInkRgb(0xAAC2E3FF.toInt(), pink), notes.document.strokes[1].fillColor)
            notes.undo()
            assertEquals(before, notes.document.strokes)
        }
    }

    @Test fun selectionShortcutAddsEditsAndUndoesStickyText() {
        compose.setContent { MaterialTheme { BoxWithConstraints(Modifier.fillMaxSize()) {
            SelectionQuickMenu(notes, notes.document.strokes,
                PageViewport(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()), {})
        } } }
        compose.onNodeWithContentDescription("Add text to sticky note").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Lock and key model")
        compose.onNodeWithText("Apply").performClick()
        compose.runOnIdle {
            assertEquals(2, notes.document.strokes.size)
            assertEquals("Lock and key model", notes.document.strokes[1].text)
            assertEquals(setOf(0,1), notes.selection)
        }
        compose.onNodeWithContentDescription("Edit sticky note text").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Enzyme active site")
        compose.onNodeWithText("Apply").performClick()
        compose.runOnIdle {
            assertEquals(2, notes.document.strokes.size)
            assertEquals("Enzyme active site", notes.document.strokes[1].text)
            notes.undo()
            assertEquals("Lock and key model", notes.document.strokes[1].text)
            notes.undo()
            assertEquals(1, notes.document.strokes.size)
        }
    }
    @Test fun textRendersInsidePaperAndFoldKeepsItHidden() {
        compose.runOnIdle {
            notes.editStickyText(0, "Lock and key\nEnzyme active site", 24f, 0xFF18243B.toInt(), TextStyleSpec())
            val page = notes.document
            val withText = android.graphics.Bitmap.createBitmap(900,1273,android.graphics.Bitmap.Config.ARGB_8888)
            val withoutText = android.graphics.Bitmap.createBitmap(900,1273,android.graphics.Bitmap.Config.ARGB_8888)
            fun render(document: NoteDocument, bitmap: android.graphics.Bitmap) {
                val bytes = java.io.ByteArrayOutputStream().also { NoteFiles.exportPng(document,it) }.toByteArray()
                val decoded = android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size)
                android.graphics.Canvas(bitmap).drawBitmap(decoded,null,android.graphics.Rect(0,0,900,1273),null)
                decoded.recycle()
            }
            try {
                render(page,withText); render(page.copy(strokes = page.strokes.take(1)),withoutText)
                val paper = page.strokes[0]; var changed = 0
                for (y in 0 until 1273) for (x in 0 until 900) {
                    if (withText.getPixel(x,y) != withoutText.getPixel(x,y)) {
                        changed++
                        assertNotNull(paper.stickyLocal(InkPoint(x/900f,y/1273f),page.pageSize))
                    }
                }
                assertTrue(changed > 100)
                File(instrumentation.targetContext.cacheDir,"sticky-text-preview.png").outputStream().use {
                    withText.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
                }
                notes.toggleStickyFold(0)
                assertEquals(setOf(1),hiddenByFoldedStickies(notes.document.strokes))
                notes.toggleStickyFold(0)
                assertEquals(page.strokes,notes.document.strokes)
            } finally { withText.recycle(); withoutText.recycle() }
        }
    }
    @Test fun paperColorDeleteAndPenButtonsActOnTheStickyNote() {
        var writing = false
        compose.setContent { MaterialTheme { BoxWithConstraints(Modifier.fillMaxSize()) {
            SelectionQuickMenu(notes, notes.document.strokes,
                PageViewport(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()), {}, onWriteOnSticky = { writing = true })
        } } }
        compose.onNodeWithContentDescription("Sticky note paper color").performClick()
        compose.onNodeWithContentDescription("Sticky paper color 5").performClick()
        compose.runOnIdle { assertEquals(STICKY_COLORS[4],notes.document.strokes[0].fillColor) }
        compose.onNodeWithContentDescription("Add text to sticky note").assertIsDisplayed()
        compose.onNodeWithContentDescription("Delete").performClick()
        compose.runOnIdle {
            assertTrue(notes.document.strokes.isEmpty())
            notes.undo(); notes.select(setOf(0))
            assertEquals(STICKY_COLORS[4],notes.document.strokes[0].fillColor)
        }
        compose.onNodeWithContentDescription("Write on sticky note").performClick()
        compose.runOnIdle { assertTrue(writing); assertTrue(notes.selection.isEmpty()) }
    }
    @Test fun actualCanvasShowsStickyControlsWhilePenIsActive() {
        var tool by mutableStateOf(EditorTool.PEN)
        compose.setContent { MaterialTheme {
            NoteCanvas(notes,tool,false,4f,{},modifier=Modifier.fillMaxSize(),onToolChange={tool=it})
        } }
        for (mode in listOf(EditorTool.PEN,EditorTool.HIGHLIGHTER,EditorTool.LASSO)) {
            compose.runOnIdle { tool=mode }
            compose.onNodeWithContentDescription("Write on sticky note").assertIsDisplayed()
            compose.onNodeWithContentDescription("Sticky note paper color").assertIsDisplayed()
            compose.onNodeWithContentDescription("Add text to sticky note").assertIsDisplayed()
            compose.onNodeWithContentDescription("Delete").assertIsDisplayed()
        }
        val bitmap=compose.onRoot().captureToImage().asAndroidBitmap()
        try { File(instrumentation.targetContext.cacheDir,"sticky-canvas-controls.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        } } finally { bitmap.recycle() }
        compose.onNodeWithContentDescription("Write on sticky note").performClick()
        compose.runOnIdle { assertEquals(EditorTool.PEN,tool); assertTrue(notes.selection.isEmpty()) }
        compose.onNodeWithContentDescription("Sticky note paper color").assertDoesNotExist()
    }
    @Test fun lockedStickyCanBeUnlockedImmediatelyAndAfterReselectingItsHeader() {
        var tool by mutableStateOf(EditorTool.PEN)
        compose.runOnIdle { notes.editStickyText(0,"Protected text",24f,0xFF18243B.toInt(),TextStyleSpec()) }
        compose.setContent { MaterialTheme {
            NoteCanvas(notes,tool,false,4f,{},modifier=Modifier.fillMaxSize(),onToolChange={tool=it})
        } }
        for (mode in listOf(EditorTool.PEN,EditorTool.LASSO)) {
            compose.runOnIdle { tool=mode; notes.selectStickyHeader(0) }
            compose.onNodeWithContentDescription("Lock").performClick()
            compose.onNodeWithContentDescription("Unlock").assertIsDisplayed().performClick()
            compose.runOnIdle { assertTrue(notes.document.strokes.all { !it.locked }) }
            compose.onNodeWithContentDescription("Lock").performClick()
            compose.runOnIdle {
                assertTrue(notes.document.strokes.all { it.locked })
                assertFalse(notes.selectionOptions.includeLocked)
                notes.select(emptySet())
            }
            val bounds=compose.onRoot().fetchSemanticsNode().boundsInRoot
            val view=PageViewport(bounds.width,bounds.height,pageSize=notes.document.pageSize)
            val paper=notes.document.strokes[0]
            val a=paper.points[0]; val b=paper.points[1]; val d=paper.points[3]
            val header=InkPoint(a.x+(b.x-a.x)*.5f+(d.x-a.x)*.025f,a.y+(b.y-a.y)*.5f+(d.y-a.y)*.025f)
            val screen=view.toScreen(InkPoint(header.x*view.pageSize.width,header.y*view.pageSize.height))
            val before=notes.document.strokes
            compose.onRoot().performTouchInput {
                val at=androidx.compose.ui.geometry.Offset(screen.x,screen.y)
                if(mode==EditorTool.PEN) swipe(at,at+androidx.compose.ui.geometry.Offset(40f,40f),300)
                else click(at)
            }
            compose.onNodeWithContentDescription("Unlock").assertIsDisplayed()
            compose.runOnIdle { assertEquals(before,notes.document.strokes) }
            compose.onNodeWithContentDescription("Unlock").performClick()
            compose.runOnIdle {
                assertTrue(notes.document.strokes.all { !it.locked })
                assertEquals("Protected text",notes.document.strokes[1].text)
            }
        }
    }
    @Test fun doubleTapOnStickyBodyOpensTheSameEditorWithoutAddingInk() {
        var tool by mutableStateOf(EditorTool.LASSO)
        compose.runOnIdle { notes.select(emptySet()); notes.selectPalmRejection(false) }
        compose.setContent { MaterialTheme {
            NoteCanvas(notes, tool, tool == EditorTool.PEN, 4f, {}, modifier = Modifier.fillMaxSize())
        } }
        for (mode in listOf(EditorTool.LASSO, EditorTool.PEN)) {
            compose.runOnIdle { tool = mode; notes.select(emptySet()) }
            val view = notes.viewportState.value
            val center = view.toScreen(InkPoint(view.pageSize.width * .5f, view.pageSize.height * .5f))
            compose.onRoot().performTouchInput { doubleClick(androidx.compose.ui.geometry.Offset(center.x, center.y)) }
            compose.onNode(hasSetTextAction()).performTextReplacement(mode.name)
            compose.onNodeWithText("Apply").performClick()
            compose.runOnIdle {
                assertEquals(listOf(InkTool.STICKY, InkTool.TEXT), notes.document.strokes.map { it.tool })
                assertEquals(mode.name, notes.document.strokes[1].text)
            }
        }
    }

    @Test fun customPaperOpacityCommitsOncePreservesWritingAndHasDirectFoldControls() {
        compose.runOnIdle {
            notes.editStickyText(0, "To do: review deck", 24f, 0xFF18243B.toInt(), TextStyleSpec())
        }
        compose.setContent { MaterialTheme {
            NoteCanvas(notes, EditorTool.PEN, false, 4f, {}, modifier = Modifier.fillMaxSize())
        } }
        val before = notes.document
        compose.onNodeWithContentDescription("Sticky note paper color").performClick()
        compose.onNodeWithText("Custom color and opacity…").performClick()
        compose.onNodeWithContentDescription("Paper opacity").performSemanticsAction(SemanticsActions.SetProgress) { it(sliderPercent(.4f, 0.01f..1f)) }
        compose.onNode(hasSetTextAction()).performTextReplacement("8ACCEF")
        compose.runOnIdle { assertEquals(before.strokes, notes.document.strokes) }
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        val preview = compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
        try { File(instrumentation.targetContext.cacheDir, "planning-sticky-paper.png").outputStream().use {
            preview.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        } } finally { preview.recycle() }
        compose.onNodeWithText("Apply").performClick()
        compose.runOnIdle {
            assertEquals(0x668ACCEF, notes.document.strokes[0].fillColor)
            assertEquals(before.strokes[1], notes.document.strokes[1])
            assertEquals(before.undo.size + 1, notes.document.undo.size)
        }
        compose.onNodeWithContentDescription("Sticky note paper color").performClick()
        compose.onNodeWithContentDescription("Sticky paper color 3").performClick()
        compose.runOnIdle { assertEquals(0x66FFC2D1, notes.document.strokes[0].fillColor) }
        compose.onNodeWithContentDescription("Sticky note paper color").performClick()
        compose.onNodeWithText("Custom color and opacity…").performClick()
        compose.onNodeWithContentDescription("Paper opacity").performSemanticsAction(SemanticsActions.SetProgress) { it(sliderPercent(.9f, 0.01f..1f)) }
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(0x66FFC2D1, notes.document.strokes[0].fillColor) }
        compose.onNodeWithContentDescription("Collapse sticky note").performClick()
        compose.runOnIdle {
            assertTrue(notes.document.strokes[0].isFoldedSticky)
            assertEquals(setOf(1), hiddenByFoldedStickies(notes.document.strokes))
            notes.selectStickyHeader(0)
        }
        compose.onNodeWithContentDescription("Expand sticky note").performClick()
        compose.runOnIdle {
            assertFalse(notes.document.strokes[0].isFoldedSticky)
            assertEquals(before.strokes[1], notes.document.strokes[1])
            assertEquals("Berna", notes.document.strokes[0].stickyAuthor)
            notes.undo()
            assertTrue(notes.document.strokes[0].isFoldedSticky)
        }
    }

    @Test fun rotatingAndResizingCollapsedNotesKeepsHandwritingAndUndoTogether() {
        compose.runOnIdle {
            notes.add(Ink(listOf(InkPoint(.43f,.45f), InkPoint(.55f,.55f)), 0xFF18243B.toInt(), 3f))
            notes.toggleStickyFold(0); notes.selectStickyHeader(0)
            val original = notes.document.strokes
            notes.rotateSelection(35f)
            assertEquals(setOf(1), hiddenByFoldedStickies(notes.document.strokes))
            notes.undo(); notes.selectStickyHeader(0)
            assertEquals(original, notes.document.strokes)
            val box = selectionBounds(notes.document.strokes, setOf(0))!!
            notes.resizeSelection(box.scaled(1.3f))
            assertEquals(setOf(1), hiddenByFoldedStickies(notes.document.strokes))
            assertNotEquals(original[1], notes.document.strokes[1])
            notes.undo(); assertEquals(original, notes.document.strokes)
            notes.rotatePage(0, true)
            assertEquals(setOf(1), hiddenByFoldedStickies(notes.document.strokes))
            notes.toggleStickyFold(0)
            assertEquals(original[1].points.map { InkPoint(1f-it.y,it.x,it.pressure) }, notes.document.strokes[1].points)
        }
    }

    private class IsolatedApplication(private val context: Context, private val directory: File) : Application() {
        private val prefix = "sticky-text-${UUID.randomUUID()}-"
        private val names = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir(): File = directory
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            names += prefix + name; return context.getSharedPreferences(prefix + name, mode)
        }
        fun cleanPreferences() { names.forEach(context::deleteSharedPreferences) }
    }
}
