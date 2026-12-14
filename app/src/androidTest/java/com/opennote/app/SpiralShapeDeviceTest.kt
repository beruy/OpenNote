package com.opennote.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SpiralShapeDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun gallerySelectsSpiralAndAppliesEditedTurnCount() {
        var selected: ShapeKind? = null
        var turns = 0
        compose.setContent { MaterialTheme {
            ShapePanel(ShapeKind.SPIRAL, ShapeStyle(), null, .5f, 5, 0f, {},
                { kind, _, _, corners, _ -> selected = kind; turns = spiralTurns(corners) })
        } }
        compose.onNodeWithContentDescription("Spiral", useUnmergedTree = true).performClick()
        compose.runOnIdle { assertNull(selected) }
        compose.onNodeWithContentDescription("Spiral turns", useUnmergedTree = true).performScrollTo()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(sliderPercent(6f, 1f..10f)) }
        compose.onNodeWithText("Turns: 56% (6)", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Use shape", useUnmergedTree = true).performClick()
        compose.runOnIdle { assertEquals(ShapeKind.SPIRAL, selected); assertEquals(6, turns) }
    }
}
