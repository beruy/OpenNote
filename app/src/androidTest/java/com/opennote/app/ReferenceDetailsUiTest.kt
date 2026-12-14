package com.opennote.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.opennote.app.ui.theme.OpenNoteTheme
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ReferenceDetailsUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun narrowToolbarKeepsNavigationAndPinnedButtonsVisibleWhileToolsScroll() {
        compose.setContent { OpenNoteTheme { Box(Modifier.width(340.dp).fillMaxHeight()) {
            PinnedToolbarLayout(navigation = {
                listOf(ToolbarIcon.BACK, ToolbarIcon.PAGES, ToolbarIcon.QUICK_SWITCH, ToolbarIcon.NAVIGATION_MENU).forEach {
                    ToolbarButton(it, it.name, size = 36.dp) {}
                }
            }, pinned = {
                listOf(ToolbarIcon.UNDO, ToolbarIcon.REDO, ToolbarIcon.HAND).forEach {
                    ToolbarButton(it, it.name, size = 36.dp) {}
                }
            }, tools = {
                repeat(18) { index -> ToolbarButton(ToolbarIcon.PEN, "Tool $index", size = 36.dp) {} }
            }, trailing = {
                ToolbarButton(ToolbarIcon.VIEW, "VIEW", size = 36.dp) {}
                ToolbarButton(ToolbarIcon.MORE, "MORE", size = 36.dp) {}
            }, quickToggle = { ToolbarButton(ToolbarIcon.QUICK_CONTROLS, "QUICK", size = 36.dp) {} })
        } } }
        val fixed = listOf("BACK", "PAGES", "QUICK_SWITCH", "NAVIGATION_MENU", "UNDO", "REDO", "HAND", "VIEW", "MORE", "QUICK")
        val before = fixed.associateWith { compose.onNodeWithContentDescription(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        compose.onNodeWithContentDescription("Drawing tools").performTouchInput { swipeLeft() }
        fixed.forEach { label ->
            assertEquals(before[label], compose.onNodeWithContentDescription(label).assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        }
    }

    @Test fun customSizeLocksRatioSwapsAndAppliesOnlyOnConfirmation() {
        var applied: PageSize? = null
        compose.setContent { MaterialTheme {
            CustomPageSizeDialog(PageSize.millimeters(100f, 200f), {}, { applied = it })
        } }
        compose.onNode(isToggleable()).performClick()
        compose.onNodeWithText("Width (mm)").performTextReplacement("150")
        compose.onNodeWithText("300.00").assertExists()
        compose.runOnIdle { assertNull(applied) }
        compose.onNodeWithText("Swap width and height").performClick()
        compose.onNodeWithText("Use size").performClick()
        compose.runOnIdle {
            assertEquals(300f, applied!!.widthMm, .01f)
            assertEquals(150f, applied.heightMm, .01f)
        }
    }

    @Test fun opacityMinimumRemainsVisibleAndPreservesRgb() {
        var color by mutableIntStateOf(0xFF123456.toInt())
        compose.setContent { MaterialTheme { OpacityControl(color) { color = it } } }
        compose.onNodeWithContentDescription("Opacity").performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        compose.onNodeWithText("0%").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(0x123456, color and 0xFFFFFF)
            assertEquals(3, color ushr 24)
        }
    }
}
