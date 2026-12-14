package com.opennote.app

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FontPickerDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun searchSelectsFontThroughTextToolbarAndPreservesOtherFormatting() {
        val original = TextFormat(size = 36f, color = 0x99123456.toInt(), style = TextStyleSpec(bold = true, italic = true))
        var format by mutableStateOf(original)
        compose.setContent { MaterialTheme {
            Row(Modifier.horizontalScroll(rememberScrollState())) { TextFormatBar(format, { format = it }, {}) }
        } }
        compose.onNodeWithText("Sans").performScrollTo().performClick()
        compose.onNodeWithText("Search fonts").performTextReplacement(" dancing ")
        compose.onNodeWithContentDescription("Choose font Dancing Script").performClick()
        compose.runOnIdle { assertEquals(original.copy(style = original.style.copy(font = TextFont.DANCING_SCRIPT)), format) }
        compose.onNodeWithText("Fonts").assertDoesNotExist()
    }

    @Test fun noMatchCanBeClearedAndClosingDoesNotSelectAnotherFont() {
        var chosen: TextFont? = null
        var open by mutableStateOf(true)
        compose.setContent { MaterialTheme {
            if (open) FontPicker(TextFont.SANS, { open = false }) { chosen = it }
        } }
        val bitmap = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        try { java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "font-picker-preview.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        } } finally { bitmap.recycle() }
        compose.onNodeWithText("Search fonts").performTextReplacement("unknown-font")
        compose.onNodeWithText("No matching fonts").assertIsDisplayed()
        compose.onNodeWithContentDescription("Clear font search").performClick()
        compose.onNodeWithContentDescription("Choose font Sans").assertIsSelected()
        compose.onNodeWithContentDescription("Close fonts").performClick()
        compose.runOnIdle { assertNull(chosen); assertFalse(open) }
    }
}
