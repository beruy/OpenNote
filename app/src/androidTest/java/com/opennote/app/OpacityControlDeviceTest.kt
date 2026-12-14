package com.opennote.app

import android.graphics.BitmapFactory
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream

class OpacityControlDeviceTest {
    @get:Rule val compose = createComposeRule()
    @Test fun opacitySliderKeepsColorAndUpdatesPercentage() {
        var color by mutableIntStateOf(0xFF123456.toInt())
        compose.setContent { MaterialTheme { OpacityControl(color) { color = it } } }
        compose.onNodeWithContentDescription("Opacity").performSemanticsAction(SemanticsActions.SetProgress) { it(sliderPercent(.44f, 0.01f..1f)) }
        compose.onNodeWithText("43%").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0x70123456,color) }
    }
    @Test fun translucentPenAndHighlighterExportTheChosenAlpha() {
        for (tool in listOf(InkTool.PEN,InkTool.HIGHLIGHTER)) {
            val ink = Ink(listOf(InkPoint(.25f,.5f),InkPoint(.75f,.5f)),withInkOpacity(0xFFFF0000.toInt(),.44f),40f,tool,penStyle=PenStyle.BALL)
            val output = ByteArrayOutputStream().also { NoteFiles.exportPng(NoteDocument(strokes=listOf(ink),pageSize=PageSize(1000f,1000f)),it) }.toByteArray()
            val bitmap = BitmapFactory.decodeByteArray(output,0,output.size)
            try {
                val pixel = bitmap.getPixel(bitmap.width/2,bitmap.height/2)
                assertEquals(255,android.graphics.Color.red(pixel))
                assertTrue(android.graphics.Color.green(pixel) in 140..146)
                val start = bitmap.getPixel(bitmap.width / 4, bitmap.height / 2)
                assertEquals(android.graphics.Color.green(pixel).toDouble(), android.graphics.Color.green(start).toDouble(), 2.0)
            } finally { bitmap.recycle() }
        }
    }
    @Test fun creativeBrushTextureRespectsOpacityAtOverlapsAndAtZero() {
        val points = listOf(InkPoint(.2f, .5f), InkPoint(.8f, .5f), InkPoint(.2f, .5f))
        for (style in listOf(PenStyle.OIL, PenStyle.PENCIL)) {
            for (alpha in listOf(0, 102)) {
                val ink = Ink(points, alpha shl 24, 40f, penStyle = style)
                val page = NoteDocument(strokes = listOf(ink), pageSize = PageSize(1000f, 1000f))
                val bytes = ByteArrayOutputStream().also { NoteFiles.exportPng(page, it) }.toByteArray()
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                try {
                    val row = (bitmap.width / 4..bitmap.width * 3 / 4).map { x ->
                        android.graphics.Color.red(bitmap.getPixel(x, bitmap.height / 2))
                    }
                    assertTrue("$style at $alpha exceeded its chosen opacity", row.min() >= 255 - alpha - 2)
                    if (alpha > 0) assertTrue("$style should leave a visible stroke", row.min() < 220)
                } finally { bitmap.recycle() }
            }
        }
    }
    @Test fun thumbStaysInsideTheGradientAtBothLimits() {
        var color by mutableIntStateOf(0xFF00884A.toInt())
        compose.setContent { MaterialTheme { OpacityControl(color) {color=it} } }
        for(value in listOf(.01f,.5f,1f)) {
            compose.onNodeWithContentDescription("Opacity").performSemanticsAction(SemanticsActions.SetProgress) {it(sliderPercent(value, 0.01f..1f))}
            val track=compose.onNodeWithTag("Opacity gradient",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            val thumb=compose.onNodeWithTag("Opacity thumb",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            assertTrue("Thumb escaped at $value: $thumb / $track",thumb.left>=track.left-.5f && thumb.right<=track.right+.5f &&
                thumb.top>=track.top-.5f && thumb.bottom<=track.bottom+.5f)
        }
    }

    @Test fun repeatedStationarySamplesExportTheSameNibMarkAsASingleTap() {
        val point = InkPoint(.5f, .5f, .7f)
        for (style in listOf(PenStyle.NATURAL, PenStyle.BALL, PenStyle.CALLIGRAPHY, PenStyle.BRUSH, PenStyle.GLOW, PenStyle.PENCIL)) {
            for (pattern in listOf(ShapeLineStyle.SOLID, ShapeLineStyle.DOTTED)) {
                val ink = Ink(listOf(point), 0x80123456.toInt(), 36f, penStyle = style, lineStyle = pattern)
                fun export(stroke: Ink) = ByteArrayOutputStream().also {
                    NoteFiles.exportPng(NoteDocument(strokes = listOf(stroke), pageSize = PageSize(1000f, 1000f)), it)
                }.toByteArray()
                val single = export(ink)
                val repeated = export(ink.copy(points = listOf(point, point.copy(pressure = .1f), point)))
                val bitmap = BitmapFactory.decodeByteArray(single, 0, single.size)
                try {
                    val centerX = bitmap.width / 2
                    val centerY = bitmap.height / 2
                    assertTrue("$style / $pattern left no visible mark",
                        (centerX - 12..centerX + 12).any { x ->
                            (centerY - 12..centerY + 12).any { y ->
                                android.graphics.Color.red(bitmap.getPixel(x, y)) < 245
                            }
                        })
                } finally { bitmap.recycle() }
                assertArrayEquals("$style / $pattern", single, repeated)
            }
        }
    }
}
