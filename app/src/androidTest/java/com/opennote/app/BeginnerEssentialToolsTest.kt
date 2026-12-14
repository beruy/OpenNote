package com.opennote.app

import android.graphics.BitmapFactory
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class BeginnerEssentialToolsTest {
    @get:Rule val compose = createComposeRule()
    @Test fun brushDropdownShowsEveryRenderedStyleAndSelectsIt() {
        var style by mutableStateOf(PenStyle.BRUSH)
        compose.setContent { MaterialTheme { DrawingStylePicker(style) { style = it } } }
        drawingStyles(true).forEach { candidate ->
            compose.onNodeWithContentDescription("Choose brush type").performClick()
            compose.onNode(hasText(candidate.label) and hasAnyAncestor(isPopup())).performScrollTo().performClick()
            compose.runOnIdle { assertEquals(candidate,style) }
        }
        compose.onNodeWithContentDescription("Choose brush type").performClick()
        val bitmap = compose.onNode(isPopup()).captureToImage().asAndroidBitmap()
        try {
            File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir,"beginner-brush-menu.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
            }
        } finally { bitmap.recycle() }
    }
    @Test fun tipChoicesHaveVisibleSelectionAndChangeBothDirections() {
        var square by mutableStateOf(false)
        compose.setContent { MaterialTheme { HighlighterTipPicker(square) { square = it } } }
        compose.onNodeWithContentDescription("Round highlighter tip").assertIsSelected()
        compose.onNodeWithContentDescription("Square highlighter tip").performClick().assertIsSelected()
        compose.runOnIdle { assertTrue(square) }
        compose.onNodeWithContentDescription("Round highlighter tip").performClick().assertIsSelected()
        compose.runOnIdle { assertFalse(square) }
    }
    @Test fun exportedSingleAndMultiPointHighlightersKeepTheirTipAndOpacity() {
        for (single in listOf(true,false)) {
            val ink = Ink(if (single) listOf(InkPoint(.4f,.5f)) else listOf(InkPoint(.4f,.5f),InkPoint(.6f,.5f)),
                0x80FF0000.toInt(),100f,InkTool.HIGHLIGHTER)
            fun pixel(square: Boolean): Int {
                val bytes = ByteArrayOutputStream().also {
                    NoteFiles.exportPng(NoteDocument(strokes=listOf(ink.copy(highlighterSquareTip=square)),pageSize=PageSize(1000f,1000f)),it)
                }.toByteArray()
                val bitmap = BitmapFactory.decodeByteArray(bytes,0,bytes.size)
                return try { bitmap.getPixel((bitmap.width*.355f).toInt(),(bitmap.height*.455f).toInt()) }
                finally { bitmap.recycle() }
            }
            assertEquals(android.graphics.Color.WHITE,pixel(false))
            val square = pixel(true)
            assertEquals(255,android.graphics.Color.red(square))
            assertTrue(android.graphics.Color.green(square) in 115..140)
        }
    }
}
