package com.opennote.app

import android.graphics.BitmapFactory
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CustomStickerDeviceTest {
    @get:Rule val compose = createComposeRule()
    private fun sticker(name: String): LibraryElement {
        val page = PageSize(1000f, 1000f)
        val black = Ink(listOf(InkPoint(.3f, .3f), InkPoint(.5f, .5f)), 0xFF000000.toInt(), 19f, penStyle = PenStyle.OIL)
        val blue = black.copy(color = 0xFF77AADD.toInt(), penStyle = PenStyle.WATERCOLOR)
        return elementFromSelection(name, NoteDocument(strokes = listOf(black, blue), pageSize = page), setOf(0, 1))!!.asSticker()
    }

    @Test fun customGalleryUsesFilteredIndexForInsertRenameAndDelete() {
        val elements = mutableStateOf(listOf(sticker("Flower"), sticker("Cat")))
        var inserted = -1
        compose.setContent { MaterialTheme {
            CustomStickerGallery(elements.value, "Cat", Modifier.height(380.dp), { inserted = it },
                { index, name -> elements.value = elements.value.mapIndexed { i, item -> if (i == index) item.copy(name = name) else item } },
                { index -> elements.value = elements.value.filterIndexed { i, _ -> i != index } })
        } }
        compose.onNodeWithContentDescription("Insert sticker Cat").performClick()
        compose.runOnIdle { assertEquals(1, inserted) }
        compose.onNodeWithText("Rename").performClick()
        compose.onNodeWithText("Sticker name").performTextReplacement("Cat with book")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithContentDescription("Insert sticker Cat with book").assertExists()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(2, elements.value.size) }
        compose.onNodeWithText("Delete").performClick()
        compose.onNode(hasText("Delete") and hasAnyAncestor(isDialog())).performClick()
        compose.runOnIdle { assertEquals(listOf("Flower"), elements.value.map { it.name }) }
    }

    @Test fun customBrushStickerExportsWithTransparentCorners() {
        val element = sticker("Cat")
        val bytes = ByteArrayOutputStream().also { NoteFiles.exportSelectionPng(element.content, it) }.toByteArray()
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        try {
            assertTrue(bitmap.hasAlpha())
            assertEquals(0, android.graphics.Color.alpha(bitmap.getPixel(0, 0)))
            assertTrue(android.graphics.Color.alpha(bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)) > 0)
        } finally { bitmap.recycle() }
    }
}
