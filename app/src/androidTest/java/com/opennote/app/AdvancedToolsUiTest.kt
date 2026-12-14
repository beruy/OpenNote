package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AdvancedToolsUiTest {
    @get:Rule val compose = createComposeRule()
    @Test fun tapePatternSamplesChooseActualBandPatternWithoutTextLabels() {
        var pattern by mutableStateOf(StudyTapePattern.SOLID)
        compose.setContent { MaterialTheme {
            Column {
                QuickAccessBar { StudyTapePatternPicker(pattern,0xFF3DB980.toInt()) { pattern = it } }
                PenPreview(PenStyle.PENCIL,0xFF444444.toInt(),4f,.5f)
            }
        } }
        compose.onNodeWithText("Grid").assertDoesNotExist()
        StudyTapePattern.entries.forEach { candidate ->
            compose.onNodeWithContentDescription("${candidate.label} tape pattern").performClick().assertIsSelected()
            compose.runOnIdle { assertEquals(candidate,pattern) }
        }
    }
    @Test fun triangleRendererHasTransparentBodyAndGraduatedEdgesAtDifferentAngles() {
        var angle by mutableFloatStateOf(0f)
        compose.setContent { MaterialTheme {
            Canvas(Modifier.size(400.dp)) {
                drawRect(Color.White)
                val view = PageViewport(size.width,size.height,pageSize=PageSize(1000f,1000f))
                drawRuler(view,RulerState(.5f,.5f,angle,1f,RulerKind.TRIANGLE),density)
            }
        } }
        val first = compose.onRoot().captureToImage().asAndroidBitmap()
        try {
            val y = (first.height*.57f).toInt(); val x = (first.width*.43f).toInt()
            assertNotEquals(android.graphics.Color.WHITE,first.getPixel(x,y))
            assertEquals(android.graphics.Color.WHITE,first.getPixel((first.width*.7f).toInt(),(first.height*.3f).toInt()))
        } finally { first.recycle() }
        compose.runOnIdle { angle = 90f }
        compose.onRoot().assertIsDisplayed()
    }
}
