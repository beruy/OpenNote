package com.opennote.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CreativeNotes33UiTest {
    @get:Rule val compose = createComposeRule()
    @Test fun textBackgroundControlsApplyCustomFillPaddingAndCorners() {
        val format = mutableStateOf(TextFormat())
        compose.setContent { MaterialTheme {
            Row(Modifier.horizontalScroll(rememberScrollState())) { TextFormatBar(format.value, { format.value = it }, {}) }
        } }
        compose.onNodeWithText("Text background").performScrollTo().performClick()
        compose.onNodeWithText("Custom fill (#RRGGBB)").performTextReplacement("77AADD")
        compose.onNodeWithContentDescription("Text background corner radius")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(73f) }
        compose.onNodeWithContentDescription("Text background padding")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(62.5f) }
        compose.runOnIdle {
            assertEquals(0xFF77AADD.toInt(), format.value.style.background)
            assertEquals(.73f, format.value.style.backgroundRounding)
            assertEquals(25f, format.value.style.padding)
        }
    }
}
