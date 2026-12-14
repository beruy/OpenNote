package com.opennote.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ShapePanelTest {
    @get:Rule val compose = createComposeRule()

    @Test fun galleryTapKeepsDraftOpenUntilUseShape() {
        var chosen: ShapeKind? = null
        var applied: ShapeStyle? = null
        compose.setContent {
            MaterialTheme {
                ShapePanel(ShapeKind.RECTANGLE, ShapeStyle(), null, 0.5f, 5, 0f, {}, { kind, style, _, _, _ ->
                    chosen = kind; applied = style
                })
            }
        }
        compose.onNodeWithContentDescription("Choose line type", useUnmergedTree = true).performScrollTo().performClick()
        compose.onNodeWithContentDescription("Dashed line", useUnmergedTree = true).performClick()
        compose.onNodeWithContentDescription("Star", useUnmergedTree = true).performScrollTo().performClick()
        compose.runOnIdle { assertNull(chosen) }
        compose.onNodeWithText("Use shape").performClick()
        compose.runOnIdle {
            assertEquals(ShapeKind.STAR, chosen)
            assertEquals(ShapeLineStyle.DASHED, applied!!.line)
        }
    }

    @Test fun cancellingDoesNotApplyDraftChanges() {
        var cancelled = false
        var applied = false
        val spec = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(0.2f, 0.2f), InkPoint(0.6f, 0.5f)))
        compose.setContent {
            MaterialTheme {
                ShapePanel(ShapeKind.RECTANGLE, ShapeStyle(), spec, 0.5f, 5, 0f,
                    { cancelled = true }, { _, _, _, _, _ -> applied = true })
            }
        }
        compose.onNodeWithContentDescription("Choose line type", useUnmergedTree = true).performScrollTo().performClick()
        compose.onNodeWithContentDescription("Dashed line", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Cancel", useUnmergedTree = true).performClick()
        compose.runOnIdle { assertTrue(cancelled); assertFalse(applied) }
    }

    @Test fun editShapeGalleryTapWaitsForApply() {
        var chosen: ShapeKind? = null
        val spec = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(.2f,.2f),InkPoint(.6f,.5f)))
        compose.setContent { MaterialTheme {
            ShapePanel(ShapeKind.RECTANGLE,ShapeStyle(),spec,.5f,5,0f,{},
                { kind, _, _, _, _ -> chosen = kind })
        } }
        compose.onNodeWithContentDescription("Triangle",useUnmergedTree=true).performClick()
        compose.runOnIdle { assertNull(chosen) }
        compose.onNodeWithText("Apply").performClick()
        compose.runOnIdle { assertEquals(ShapeKind.TRIANGLE,chosen) }
    }

    @Test fun everyGalleryPagePassesTheTappedKindRatherThanDefaultRectangle() {
        var chosen: ShapeKind? = null
        compose.setContent {
            MaterialTheme {
                ShapePanel(ShapeKind.RECTANGLE, ShapeStyle(), null, 0.5f, 5, 0f, {}, { kind, _, _, _, _ -> chosen = kind })
            }
        }
        shapeGalleryPages.forEachIndexed { page, kinds ->
            compose.onNodeWithContentDescription("Shape page ${page + 1}", useUnmergedTree = true).performClick()
            compose.waitForIdle()
            kinds.forEach { kind ->
                compose.onNodeWithContentDescription(kind.label, useUnmergedTree = true).performClick()
                compose.onNodeWithText("Use shape").performClick()
                compose.runOnIdle { assertEquals(kind, chosen) }
            }
        }
    }
    @Test fun moreOptionsRevealsControlsAndFewerOptionsCollapsesThem() {
        compose.setContent { MaterialTheme {
            ShapePanel(ShapeKind.SPHERE,ShapeStyle(),null,.5f,5,0f,{}, {_,_,_,_,_->})
        } }
        compose.onNodeWithText("Advanced shape options").assertDoesNotExist()
        compose.onNodeWithContentDescription("Toggle advanced shape options").assertIsDisplayed().performClick()
        compose.onNodeWithText("Advanced shape options").assertIsDisplayed()
        compose.onNodeWithText("Square line caps").assertIsDisplayed()
        compose.onNodeWithText("Rotation: 50% (0°)").assertIsDisplayed()
        compose.onNodeWithContentDescription("Toggle advanced shape options").assertIsDisplayed().performClick()
        compose.onNodeWithText("Advanced shape options").assertDoesNotExist()
        compose.onNodeWithText("Square line caps").assertDoesNotExist()
        compose.onNodeWithText("More shape options").assertIsDisplayed()
    }
}
