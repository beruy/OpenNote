package com.opennote.app

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class QuickSwitchDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pinAndUnpinKeepNotesAccessibleAndOpenSelectedNote() {
        val library = NotebookLibrary(listOf(NamedNotebook("a", "Physics", Notebook()),
            NamedNotebook("b", "Lecture PDF", Notebook())), "a")
        var opened = ""
        compose.setContent {
            var pins by remember { mutableStateOf(emptySet<String>()) }
            MaterialTheme { Box {
                QuickSwitchMenu(library.quickSwitchNotes(listOf("a", "b"), pins), "a",
                    onDismiss = {}, onOpen = { opened = it },
                    onPin = { pins = if (it in pins) pins - it else pins + it }, onSplit = {})
            } }
        }
        compose.onNodeWithText("Pin your notes for quick access").assertIsDisplayed()
        compose.onNodeWithContentDescription("Quick switch options for Lecture PDF").performClick()
        compose.onNodeWithText("Pin note").performClick()
        compose.onNodeWithText("Pinned").assertIsDisplayed()
        compose.onAllNodesWithText("Lecture PDF").assertCountEquals(1)
        val preview = compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        java.io.File(context.filesDir, "quick-switch-preview.png").outputStream().use {
            preview.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        compose.onNodeWithContentDescription("Quick switch options for Lecture PDF").performClick()
        compose.onNodeWithText("Unpin note").performClick()
        compose.onNodeWithText("Pin your notes for quick access").assertIsDisplayed()
        compose.onNodeWithText("Lecture PDF").performClick()
        compose.runOnIdle { assertEquals("b", opened) }
    }

    @Test fun splitMenuTargetsTheChosenNote() {
        var split = ""
        val note = NamedNotebook("b", "Lecture PDF", Notebook())
        compose.setContent { MaterialTheme { Box {
            QuickSwitchMenu(QuickSwitchNotes(listOf(note), emptyList()), "a",
                onDismiss = {}, onOpen = {}, onPin = {}, onSplit = { split = it })
        } } }
        compose.onNodeWithContentDescription("Quick switch options for Lecture PDF").performClick()
        compose.onNodeWithText("Open in split view").performClick()
        compose.runOnIdle { assertEquals("b", split) }
    }
}
