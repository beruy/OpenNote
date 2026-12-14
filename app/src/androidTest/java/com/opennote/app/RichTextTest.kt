package com.opennote.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import java.io.ByteArrayOutputStream
import android.graphics.BitmapFactory
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class RichTextTest {
    @get:Rule val compose = createComposeRule()

    @Test fun formatTextAndApplyRetainsAllChosenStyles() {
        var result: TextStyleSpec? = null
        compose.setContent {
            MaterialTheme { TextEditorDialog(null,{}, { _,_,_,style -> result = style }) }
        }
        compose.onNode(hasSetTextAction()).performTextInput("Styled note")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Bold",useUnmergedTree = true).performScrollTo().performClick()
        compose.onNodeWithText("Italic",useUnmergedTree = true).performScrollTo().performClick()
        compose.onNodeWithText("Underline",useUnmergedTree = true).performScrollTo().performClick()
        compose.onNodeWithText("Mono",useUnmergedTree = true).performScrollTo().performClick()
        compose.onNodeWithText("Center",useUnmergedTree = true).performScrollTo().performClick()
        compose.onNodeWithText("Yellow",useUnmergedTree = true).performScrollTo().performClick()
        compose.onNodeWithText("Apply",useUnmergedTree = true).performClick()
        compose.runOnIdle {
            assertTrue(result!!.bold);assertTrue(result.italic);assertTrue(result.underline)
            assertEquals(TextFont.MONO,result.font);assertEquals(TextAlignment.CENTER,result.alignment)
            assertEquals(0xFFFFF3B0.toInt(),result.background)
        }
    }
    @Test fun paperAndTextBackgroundAreActuallyRenderedInPng() {
        val paper = PaperStyle(0xFFEAF4EB.toInt())
        val text = Ink(objectPoints(0.2f,0.2f,0.8f,0.5f),0xFF000000.toInt(),32f,InkTool.TEXT,
            text = "Rich text",textStyle = TextStyleSpec(bold = true,background = 0xFFFFFF00.toInt()))
        val bytes = ByteArrayOutputStream().also { NoteFiles.exportPng(NoteDocument(paperStyle = paper).add(text),it) }.toByteArray()
        val bitmap = BitmapFactory.decodeByteArray(bytes,0,bytes.size)
        try {
            assertEquals(paper.color,bitmap.getPixel(20,20))
            assertEquals(0xFFFFFF00.toInt(),bitmap.getPixel(400,900))
        } finally { bitmap.recycle() }
    }
    @Test fun rotatedImageIsRenderedUsingItsTransformedCorners() {
        val source = android.graphics.Bitmap.createBitmap(100,100,android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(source)
        canvas.drawColor(android.graphics.Color.RED)
        canvas.drawRect(50f,0f,100f,100f,android.graphics.Paint().apply { color = android.graphics.Color.BLUE })
        val image = ByteArrayOutputStream().also { source.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }.toByteArray()
        source.recycle()
        val ink = Ink(objectPoints(0.25f,0.25f,0.65f,0.55f),0,1f,InkTool.IMAGE,
            image = android.util.Base64.encodeToString(image,android.util.Base64.NO_WRAP))
        val rotated = NoteDocument().add(ink).rotateObjects(setOf(0),90f)
        val png = ByteArrayOutputStream().also { NoteFiles.exportPng(rotated,it) }.toByteArray()
        val bitmap = BitmapFactory.decodeByteArray(png,0,png.size)
        try {
            assertEquals(android.graphics.Color.RED,bitmap.getPixel(720,750))
            assertEquals(android.graphics.Color.BLUE,bitmap.getPixel(720,1050))
        } finally { bitmap.recycle() }
    }
}
