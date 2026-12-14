package com.opennote.app

import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class PlanningUpgradeDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun horizontalSpreadsShowNeighboursAndNavigateToAnOddLastPage() {
        var notebook by mutableStateOf(Notebook(List(5) { NoteDocument() }))
        var reset by mutableIntStateOf(0)
        compose.setContent { MaterialTheme {
            ContinuousPageSheets(notebook, reset, true, false, "test", { notebook = notebook.goTo(it) },
                { _, _ -> }, Modifier.fillMaxSize().testTag("sheets"), horizontal = true, twoPages = true) { index, modifier ->
                Box(modifier.background(ComposeColor.White).testTag("page-$index")) { Text("Page $index") }
            }
        } }
        val left = compose.onNodeWithTag("page-0").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val right = compose.onNodeWithTag("page-1").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(left.top, right.top, 1f)
        assertTrue(right.left >= left.right)
        compose.onNodeWithTag("sheets").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(notebook.current >= 2) }
        compose.runOnIdle { notebook = notebook.goTo(4); reset++ }
        compose.onNodeWithTag("page-4").assertIsDisplayed()
        val last = compose.onNodeWithTag("page-4").fetchSemanticsNode().boundsInRoot
        assertEquals(left.width, last.width, 1f)
    }

    @Test fun verticalSpreadsJumpToThePairContainingTheRightHandPage() {
        val notebook = Notebook(List(4) { NoteDocument() }, current = 3)
        compose.setContent { MaterialTheme {
            ContinuousPageSheets(notebook, 0, true, false, "test", {}, { _, _ -> },
                Modifier.fillMaxSize(), twoPages = true) { index, modifier ->
                Box(modifier.testTag("page-$index")) { Text("Page $index") }
            }
        } }
        compose.onNodeWithTag("page-2").assertIsDisplayed()
        compose.onNodeWithTag("page-3").assertIsDisplayed()
    }

    @Test fun stickerIsTransparentImageAndSurvivesNoteSaveAndUndo() {
        val sticker = builtInStickers.first { it.name == "Guitar" }
        val original = NoteDocument()
        val ink = sticker.imageInk(original.pageSize)
        val page = original.add(ink)
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(page, it) }.toByteArray()
        val restored = NoteCodec.read(ByteArrayInputStream(bytes)).strokes.single()
        assertEquals(InkTool.IMAGE, restored.tool)
        assertEquals(ink.image, restored.image)
        val bitmap = imageBitmap(restored.image)!!
        assertEquals(0, Color.alpha(bitmap.getPixel(0, 0)))
        var hasArtwork = false
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
            if (Color.alpha(bitmap.getPixel(x, y)) > 0) hasArtwork = true
        }
        assertTrue(hasArtwork)
        assertEquals(original.strokes, page.undoLast().strokes)
    }
}
