package com.opennote.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.*
import org.junit.Assert.*

class TimeSavingFollowupDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val store = ViewModelStore()
    private lateinit var notes: NoteViewModel
    private lateinit var app: IsolatedApplication
    private lateinit var directory: File
    @Before fun setup() {
        directory = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "time-saving-extra-").toFile()
        app = IsolatedApplication(instrumentation.targetContext, directory)
        instrumentation.runOnMainSync { notes = NoteViewModel(app); store.put("notes", notes) }
        compose.waitUntil(15000) { notes.ready }
        compose.runOnIdle {
            notes.createNotebook("Biology")
            notes.add(Ink(objectPoints(.1f,.1f,.8f,.4f), 0, 24f, InkTool.TEXT, text = "Introduction"))
            notes.addPage()
            notes.add(Ink(objectPoints(.1f,.1f,.8f,.4f), 0, 24f, InkTool.TEXT, text = "The heart pumps blood"))
            notes.goToPage(0)
        }
    }
    @After fun close() {
        compose.waitUntil(15000) { !notes.operationBusy && !notes.status.startsWith("Saving") }
        instrumentation.runOnMainSync { store.clear() }
        app.cleanPreferences(); directory.deleteRecursively()
    }
    @Test fun librarySearchShowsExcerptAndOpensTheMatchingPage() {
        compose.runOnIdle { notes.showNotebooks() }
        compose.setContent { MaterialTheme { WithFileActions(notes) {
            if (notes.showingLibrary) NotebookLibraryScreen(notes) else Text("Opened page ${notes.notebook.current + 1}")
        } } }
        compose.onNodeWithContentDescription("Search notes").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("heart")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithText("The heart pumps blood").assertIsDisplayed().performClick()
        compose.onNodeWithText("Opened page 2").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, notes.notebook.current) }
    }
    @Test fun floatingPlayerLeavesCanvasInteractiveAndRoutesRecordingControls() {
        var canvasTaps = 0; var selected = ""; var paused = false; var speed = 1f; var seek = 0
        val clips = listOf(NotebookAudioClip(0,1,"First recording"), NotebookAudioClip(1,2,"Second recording"))
        compose.setContent { MaterialTheme { Box(Modifier.fillMaxSize()) {
            TextButton(onClick = { canvasTaps++ }, modifier = Modifier.align(Alignment.BottomEnd)) { Text("Canvas action") }
            FloatingAudioPlayer("First recording", clips, "0:1", 15000, 60000, paused, speed,
                { paused = !paused }, { seek = it }, { speed = it }, { selected = it.key }, {})
        } } }
        compose.onNodeWithText("Canvas action").performClick()
        compose.onNodeWithText("+10 s").performClick()
        compose.onNodeWithContentDescription("Play recording 1:2").performClick()
        compose.onNodeWithText("1.5×").performClick()
        compose.runOnIdle { assertEquals(1, canvasTaps); assertEquals(25000, seek); assertEquals("1:2", selected); assertEquals(1.5f, speed) }
        val bitmap = compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
        try { File(instrumentation.targetContext.cacheDir, "floating-audio-preview.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        } } finally { bitmap.recycle() }
    }
    @Test fun playingARecordingFromAnotherPageDoesNotNavigateOrChangeTheNote() {
        val samples = 22050 * 5
        val wav = java.nio.ByteBuffer.allocate(44 + samples * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        wav.put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVEfmt ".toByteArray())
        wav.putInt(16).putShort(1).putShort(1).putInt(22050).putInt(44100).putShort(2).putShort(16)
        wav.put("data".toByteArray()).putInt(samples * 2)
        compose.runOnIdle {
            notes.goToPage(1)
            notes.add(Ink(objectPoints(.1f,.5f,.8f,.6f), 0, 24f, InkTool.AUDIO, text = "Silent test",
                image = android.util.Base64.encodeToString(wav.array(), android.util.Base64.NO_WRAP)))
            notes.goToPage(0)
            val before = notes.notebook
            notes.playNotebookAudio(1,1)
            assertTrue(notes.playingAudio); assertEquals("1:1", notes.playingAudioKey)
            notes.pausePlayback()
            assertEquals(0, notes.notebook.current); assertEquals(before, notes.notebook)
            notes.stopPlayingAudio()
        }
    }
    @Test fun magicSelectionUsesCompactPanelAndPreparesAnExplanationWithoutSending() {
        compose.runOnIdle {
            notes.add(Ink(listOf(InkPoint(.2f,.2f),InkPoint(.6f,.4f)),0xFF18243B.toInt(),5f))
            notes.select(setOf(notes.document.strokes.lastIndex));notes.openMagicSelection()
        }
        compose.waitUntil(15000) {!notes.operationBusy}
        compose.runOnIdle {assertNotNull(notes.operationMessage,notes.magicSelectionImage)}
        val before=notes.notebook
        compose.setContent {MaterialTheme {
            if(notes.magicSelectionImage!=null) MagicSelectionDialog(notes)
        } }
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNode(isPopup()).assertExists()
        compose.onNodeWithText("Explain the selected content.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Selected note content").assertIsDisplayed()
        compose.onNodeWithText("Send").assertIsNotEnabled()
        compose.runOnIdle {assertEquals(before,notes.notebook);assertEquals("",notes.magicSelectionAnswer);assertFalse(notes.operationBusy)}
        val image=compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
        try {File(instrumentation.targetContext.cacheDir,"magic-selection-panel.png").outputStream().use {
            image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }} finally {image.recycle()}
        compose.onNodeWithText("Close").performClick()
        compose.runOnIdle {assertNull(notes.magicSelectionImage);assertEquals(before,notes.notebook)}
    }
    @Test fun magicAreaSpotlightsTheCropAndOpensItsLocalPreview() {
        val before = notes.notebook
        compose.runOnIdle { notes.startMagicArea(); notes.clipRectangle = true }
        compose.setContent { MaterialTheme {
            NoteCanvas(notes, EditorTool.LASSO, false, 4f, {}, modifier = Modifier.fillMaxSize().testTag("magic canvas"))
        } }
        val canvas = compose.onNodeWithTag("magic canvas")
        val view = notes.viewportState.value
        fun at(x: Float, y: Float): Offset = view.toScreen(InkPoint(x * view.pageSize.width, y * view.pageSize.height))
            .let { Offset(it.x, it.y) }
        val inside = at(.45f, .65f)
        val outside = at(.73f, .65f)
        canvas.performTouchInput { down(at(.28f, .54f)); moveTo(at(.64f, .74f), 32) }
        val bitmap = canvas.captureToImage().asAndroidBitmap()
        try {
            val bright = android.graphics.Color.red(bitmap.getPixel(inside.x.toInt(), inside.y.toInt()))
            val dim = android.graphics.Color.red(bitmap.getPixel(outside.x.toInt(), outside.y.toInt()))
            assertTrue("Selected area is brighter than the surrounding page", bright - dim > 50)
        } finally { bitmap.recycle() }
        canvas.performTouchInput { up() }
        compose.waitUntil(15000) { notes.magicSelectionImage != null }
        compose.onNodeWithContentDescription("Selected note content").assertIsDisplayed()
        compose.onNodeWithText("Send").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(4, notes.magicSelectionOutline?.size); assertEquals(before, notes.notebook) }
        compose.onNodeWithText("Close").performClick()
        compose.runOnIdle { assertNull(notes.magicSelectionOutline) }
    }

    @Test fun layoutPanelAppliesBothAxesAndRemembersEachNotebookSeparately() {
        val book=notes.library.selectedId!!
        val before=notes.notebook
        compose.setContent {MaterialTheme {PageLayoutPanel(notes) {}}}
        compose.onNodeWithText("Horizontal").performClick()
        compose.onNodeWithText("Two pages").performClick()
        compose.runOnIdle {
            assertTrue(notes.horizontalPages);assertTrue(notes.twoPageLayout);assertTrue(notes.continuousPages)
            assertEquals(before,notes.notebook)
            notes.createNotebook("Other layout")
            assertFalse(notes.horizontalPages);assertFalse(notes.twoPageLayout)
            notes.openNotebook(book)
            assertTrue(notes.horizontalPages);assertTrue(notes.twoPageLayout)
        }
        compose.onNodeWithText("Vertical").performClick()
        compose.onNodeWithText("Single page").performClick()
        compose.runOnIdle {assertFalse(notes.horizontalPages);assertFalse(notes.twoPageLayout);assertEquals(before,notes.notebook)}
    }
    @Test fun stickerPanelIsCompactSearchableAndInsertsIntoTheNote() {
        var open by mutableStateOf(true)
        val before=notes.document.strokes
        val guitar=builtInStickers.first {it.name=="Guitar"}
        compose.setContent {MaterialTheme {if(open) StickerPanel(notes) {open=false}}}
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNode(isPopup()).assertExists()
        compose.onNode(hasSetTextAction()).performTextInput("Guitar")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        val guitarCard=hasText("Guitar") and hasClickAction() and hasSetTextAction().not()
        compose.onNode(guitarCard).performClick()
        compose.runOnIdle {
            assertEquals(before.size+1,notes.document.strokes.size)
            assertEquals(InkTool.IMAGE,notes.document.strokes.last().tool)
            assertEquals(guitar.id,notes.recentStickerIds.first())
        }
        compose.onNodeWithText("Recent").performClick()
        compose.onNode(guitarCard).assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()
        compose.runOnIdle {assertFalse(open);notes.undo();assertEquals(before,notes.document.strokes)}
    }
    @Test fun cropToolbarStaysInsideNarrowCanvasAtAllEdges() {
        var pan by mutableStateOf(androidx.compose.ui.geometry.Offset.Zero)
        compose.runOnIdle {
            notes.add(Ink(objectPoints(.6f,.6f,.95f,.95f), 0, 1f, InkTool.IMAGE, image = "test"))
        }
        val index=notes.document.strokes.lastIndex
        compose.setContent {MaterialTheme {BoxWithConstraints(Modifier.size(260.dp,300.dp).testTag("Crop canvas")) {
            InPlaceImageCrop(notes,index,PageViewport(constraints.maxWidth.toFloat(),constraints.maxHeight.toFloat(),
                panX=pan.x,panY=pan.y)) {}
        }}}
        for(at in listOf(androidx.compose.ui.geometry.Offset(1000f,1000f),
            androidx.compose.ui.geometry.Offset(-1000f,-1000f),androidx.compose.ui.geometry.Offset.Zero)) {
            compose.runOnIdle {pan=at}
            val canvas=compose.onNodeWithTag("Crop canvas").fetchSemanticsNode().boundsInRoot
            val bar=compose.onNodeWithContentDescription("Image crop toolbar").fetchSemanticsNode().boundsInRoot
            assertTrue("Crop menu outside canvas: $bar / $canvas",bar.left>=canvas.left && bar.top>=canvas.top &&
                bar.right<=canvas.right+1f && bar.bottom<=canvas.bottom+1f)
            compose.onNodeWithContentDescription("Circle crop").performClick()
            compose.onNodeWithContentDescription("Rectangle crop").performClick()
        }
    }
    @Test fun cropToolbarRestoresTheOriginalInOneUndoStep() {
        val original = builtInStickers.first().imageInk(notes.document.pageSize)
        val edited = original.withImageEdit(original.image, ImageCrop(left = .25f))
        compose.runOnIdle { notes.add(edited) }
        val index = notes.document.strokes.lastIndex
        var open by mutableStateOf(true)
        compose.setContent { MaterialTheme { BoxWithConstraints(Modifier.fillMaxSize()) {
            if (open) InPlaceImageCrop(notes, index, PageViewport(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())) {
                open = false
            }
        } } }
        compose.onNodeWithContentDescription("Restore original image").performClick()
        compose.runOnIdle {
            assertFalse(open)
            val restored = notes.document.strokes[index]
            assertEquals(original.image, restored.image)
            assertNull(restored.imageEditSource)
            notes.undo()
            assertEquals(edited, notes.document.strokes[index])
        }
    }

    @Test fun folderActionsAreAvailableInListView() {
        compose.runOnIdle { notes.addFolder("Project files"); notes.showNotebooks() }
        compose.setContent { MaterialTheme { WithFileActions(notes) { NotebookLibraryScreen(notes) } } }
        compose.onNodeWithContentDescription("Switch to list view").performClick()
        compose.onNodeWithContentDescription("Folder actions").performClick()
        compose.onNodeWithText("Rename").assertIsDisplayed()
        compose.onNodeWithText("Change colour").assertIsDisplayed()
        compose.onNodeWithText("Move folder to trash").assertIsDisplayed()
    }

    @Test fun imageOpacityMenuAppliesAnUndoableChange() {
        val original = builtInStickers.first().imageInk(notes.document.pageSize)
        compose.runOnIdle { notes.add(original); notes.select(setOf(notes.document.strokes.lastIndex)) }
        val index = notes.document.strokes.lastIndex
        compose.setContent { MaterialTheme { BoxWithConstraints(Modifier.fillMaxSize()) {
            ImageQuickMenu(notes, index, PageViewport(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()), onCrop = {})
        } } }
        compose.onNodeWithContentDescription("Image opacity").performClick()
        compose.onNodeWithContentDescription("Opacity").performSemanticsAction(SemanticsActions.SetProgress) { it(sliderPercent(.45f, 0.01f..1f)) }
        compose.onNodeWithText("45%").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(.45f, notes.document.strokes[index].opacity, .005f)
            notes.undo()
            assertEquals(original.opacity, notes.document.strokes[index].opacity, 0f)
        }
    }
    @Test fun imagePanelUsesCompactPopupAndGalleryActionClosesIt() {
        var open by mutableStateOf(true)
        var gallery=false
        val before=notes.notebook
        compose.setContent {MaterialTheme {if(open) ImagePanel(notes,{gallery=true},{},{open=false})}}
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNode(isPopup()).assertExists()
        compose.onNodeWithText("Gallery").performClick()
        compose.runOnIdle {assertTrue(gallery);assertFalse(open);assertEquals(before,notes.notebook)}
    }
    private class IsolatedApplication(private val context: Context, private val directory: File) : Application() {
        private val prefix = "time-saving-extra-${UUID.randomUUID()}-"
        private val names = mutableSetOf<String>()
        init { attachBaseContext(context) }
        override fun getFilesDir(): File = directory
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            names += prefix + name; return context.getSharedPreferences(prefix + name, mode)
        }
        fun cleanPreferences() { names.forEach(context::deleteSharedPreferences) }
    }
}
