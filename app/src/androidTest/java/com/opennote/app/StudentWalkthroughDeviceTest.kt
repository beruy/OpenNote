package com.opennote.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class StudentWalkthroughDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun scopeChoicesAreExplicitAndSwitchInBothDirections() {
        var all by mutableStateOf(false)
        compose.setContent { MaterialTheme { PageScopeSelector(all) { all = it } } }
        compose.onNodeWithText("Current page").assertIsSelected()
        compose.onNodeWithText("Whole notebook").performClick().assertIsSelected()
        compose.runOnIdle { assertTrue(all) }
        compose.onNodeWithText("Current page").performClick().assertIsSelected()
        compose.runOnIdle { assertFalse(all) }
    }

    @Test fun brushGalleryHasItsOwnStylesAndDoesNotOfferPenTypes() {
        var style by mutableStateOf(PenStyle.BRUSH)
        compose.setContent { MaterialTheme { DrawingStylePicker(style) { style = it } } }
        compose.onNodeWithText("Fountain").assertDoesNotExist()
        compose.onNodeWithText("Calligraphy").assertDoesNotExist()
        compose.onNodeWithContentDescription("Choose brush type").performClick()
        compose.onNodeWithText("Dots").performClick()
        compose.onNodeWithText("Dots").assertIsDisplayed()
        compose.runOnIdle { assertEquals(PenStyle.DOTS, style); style = PenStyle.NATURAL }
        compose.onNodeWithText("Fountain").assertIsSelected()
        compose.onNodeWithText("Brush").assertDoesNotExist()
    }

    @Test fun confirmedJpegsBecomeOrderedWritablePagesAndExportWithCorrectAspect() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val files = mutableListOf<File>()
        try {
            val colors = listOf(Color.RED, Color.BLUE)
            val uris = colors.map { color ->
                val bitmap = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                val file = File.createTempFile("scan-page-", ".jpg", context.cacheDir).also { files += it }
                try { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) } } finally { bitmap.recycle() }
                Uri.fromFile(file)
            }
            val notebook = imageNotebook(uris) { NoteFiles.image(context, it) }
            assertEquals(2, notebook.pages.size)
            notebook.pages.forEachIndexed { index, page ->
                assertEquals(.5f, page.pageSize.height / page.pageSize.width, .0001f)
                assertTrue(page.strokes.single().isBackground && page.strokes.single().locked)
                val output = ByteArrayOutputStream().also { NoteFiles.exportPng(page, it) }.toByteArray()
                val bitmap = BitmapFactory.decodeByteArray(output, 0, output.size)
                try {
                    val pixel = bitmap.getPixel(bitmap.width/2, bitmap.height/2)
                    if (index == 0) assertTrue(Color.red(pixel) > 200 && Color.blue(pixel) < 30)
                    else assertTrue(Color.blue(pixel) > 200 && Color.red(pixel) < 30)
                } finally { bitmap.recycle() }
                val ink = Ink(listOf(InkPoint(.2f, .2f), InkPoint(.6f, .6f)), Color.BLACK, 4f)
                assertEquals(page.strokes, page.add(ink).undoLast().strokes)
            }
        } finally { files.forEach { it.delete() } }
    }
}
