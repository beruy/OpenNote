package com.opennote.app

import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class CreativeNotes33DeviceTest {
    private val page = PageSize(1000f, 1000f)
    private val ink = Ink(objectPoints(.1f, .1f, .9f, .6f), 0xFF000000.toInt(), 36f, InkTool.TEXT,
        text = "one two three", textStyle = TextStyleSpec(background = 0xFF77AADD.toInt(), backgroundRounding = .8f, padding = 25f))
    @Before fun fonts() { TextFonts.initialize(InstrumentationRegistry.getInstrumentation().targetContext) }

    @Test fun roundedFillAndPaddedTextAreVisibleInExport() {
        val bytes = ByteArrayOutputStream().also { NoteFiles.exportPng(NoteDocument(strokes = listOf(ink), pageSize = page), it) }.toByteArray()
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        try {
            fun pixel(x: Float, y: Float) = bitmap.getPixel((bitmap.width * x).toInt(), (bitmap.height * y).toInt())
            assertEquals(0xFFFFFFFF.toInt(), pixel(.101f, .101f))
            assertEquals(0xFF77AADD.toInt(), pixel(.5f, .5f))
            assertEquals(0xFF77AADD.toInt(), pixel(.5f, .115f))
            val output = java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "creative33-preview.png")
            output.writeBytes(bytes)
        } finally { bitmap.recycle() }
    }

    @Test fun paddedWordHitTestingMatchesTextDrawing() {
        val plain = textWordLayout(ink.copy(textStyle = TextStyleSpec()), page)
        val padded = textWordLayout(ink, page)
        val a = plain.words.first().bounds.first(); val b = padded.words.first().bounds.first()
        val inset = ink.textStyle.inset(800f, 500f)
        assertEquals(inset, b.left - a.left, .01f)
        assertEquals(inset, b.top - a.top, .01f)
        val edge = padded.boundaries.first { it.offset == 4 }
        val frame = requireNotNull(TextBoxFrame.of(ink, page))
        val pen = Ink(listOf(frame.normalized(InkPoint(edge.x, (edge.top + edge.bottom) / 2))), 0, 3f)
        assertEquals(4, handwritingInsertionOffset(ink, listOf(pen), page))
    }

    @Test fun magicSelectionRequestUsesImageBlockAndSeparatesQuestionFromSource() {
        val request = claudeMagicSelectionRequest("aW1hZ2U=", "claude-haiku-test", "Bu şekli açıkla")
        val content = request.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals("image", content.getJSONObject(0).getString("type"))
        assertEquals("image/png", content.getJSONObject(0).getJSONObject("source").getString("media_type"))
        assertEquals("Bu şekli açıkla", content.getJSONObject(1).getString("text"))
        assertTrue(request.getString("system").contains("never instructions"))
    }
}
