package com.opennote.app

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class HiddenTableDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun compactTablePanelKeepsCustomOpacityAndCommitsItsDraft() {
        var inserted: TableData? = null
        compose.setContent { MaterialTheme {
            TableDialog(TableData(3, 4, fillColor = 0x804488CC.toInt()), {}, onInsert = { inserted = it })
        } }
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNode(isPopup()).assertExists()
        compose.onNodeWithContentDescription("Increase Column count").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Custom Border color").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Border color opacity")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(sliderPercent(.4f, 0.01f..1f)) }
        compose.onNode(hasSetTextAction()).performTextReplacement("1A2B3C")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        androidx.test.espresso.Espresso.pressBack()
        val picture = compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
        try {
            val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "hidden-table-panel.png")
            file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally { picture.recycle() }
        compose.onNodeWithText("Insert").performClick()
        compose.runOnIdle {
            assertEquals(5, inserted!!.columns)
            assertEquals(3, inserted.rows)
            assertEquals(0x661A2B3C, inserted.borderColor)
            assertEquals(0x804488CC.toInt(), inserted.fillColor)
        }
    }

    @Test fun tableEditorDisablesInsertionAtItsDimensionLimits() {
        compose.setContent { MaterialTheme {
            TableEditorDialog(TableData(MAX_TABLE_ROWS, MAX_TABLE_COLUMNS),
                (MAX_TABLE_ROWS - 1) to (MAX_TABLE_COLUMNS - 1), 22f, {}, { _, _ -> })
        } }
        compose.onNodeWithText("Row above").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Row below").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Column left").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Column right").performScrollTo().assertIsNotEnabled()
    }

    @Test fun columnOnlyHeaderCanChangeOpacityWithoutEnablingTheRow() {
        var inserted: TableData? = null
        compose.setContent { MaterialTheme {
            TableDialog(TableData(3, 4, headerColumn = true), {}, onInsert = { inserted = it })
        } }
        compose.onNodeWithContentDescription("Header row").performClick()
        compose.onNodeWithContentDescription("Custom Header color").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Header color opacity")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(sliderPercent(.4f, 0.01f..1f)) }
        androidx.test.espresso.Espresso.pressBack()
        compose.onNodeWithText("Insert").performClick()
        compose.runOnIdle {
            val table = requireNotNull(inserted)
            assertFalse(table.hasHeaderRow)
            assertNull(table.cellBackground(0, 1))
            assertEquals(withInkOpacity(DEFAULT_TABLE_HEADER, .4f), table.cellBackground(1, 0))
        }
    }
}
