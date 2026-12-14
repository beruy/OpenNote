package com.opennote.app

import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Real Android font/layout checks complement the pure word-editing unit tests. */
class TextBoxLayoutInstrumentedTest {
    private val page = PageSize(1000f, 1000f)
    private val box = Ink(objectPoints(0.1f, 0.1f, 0.9f, 0.8f), 0xFF000000.toInt(), 36f,
        InkTool.TEXT, text = "one two three")
    @Before fun fonts() { TextFonts.initialize(InstrumentationRegistry.getInstrumentation().targetContext) }

    @Test fun handwritingFindsTheActualMiddleWordBoundaryForEveryBundledFontAndAlignment() {
        for (font in TextFont.entries.filter { it.resId != null }) for (alignment in TextAlignment.entries) {
            val ink = box.copy(textStyle = TextStyleSpec(font = font, alignment = alignment))
            val layout = textWordLayout(ink, page)
            assertEquals(3, layout.words.size)
            val edge = layout.boundaries.first { it.offset == 4 }
            val frame = requireNotNull(TextBoxFrame.of(ink, page))
            val pen = Ink(listOf(frame.normalized(InkPoint(edge.x, (edge.top + edge.bottom) / 2))), 0, 3f)
            assertEquals("$font $alignment", 4, handwritingInsertionOffset(ink, listOf(pen), page))
            val outside = pen.copy(points = listOf(InkPoint(0.95f, 0.95f)))
            assertNull(handwritingInsertionOffset(ink, listOf(outside), page))
        }
    }
    @Test fun scratchingTheRealMiddleWordPreservesItsNeighborsAndUndo() {
        val ink = box.copy(textStyle = TextStyleSpec(font = TextFont.DANCING_SCRIPT, bold = true, alignment = TextAlignment.RIGHT))
        val middle = textWordLayout(ink, page).words[1].bounds.single()
        val frame = requireNotNull(TextBoxFrame.of(ink, page))
        val points = List(49) { i -> frame.normalized(InkPoint(
            if (i % 2 == 0) middle.left + 1f else middle.right - 1f,
            (middle.top + middle.bottom) / 2 + (i % 3 - 1))) }
        assertTrue(isScribble(points, page))
        val document = NoteDocument(pageSize = page).add(ink)
        val next = scribbleChanges(document, points, 0f) { textWordLayout(it, page) }.applyTo(document)
        assertEquals("one three", next.strokes.single().text)
        assertEquals(document.strokes, next.undoLast().strokes)
    }
    @Test fun wrappedWordsHaveSeparateLineBoundsAndInvisibleOverflowIsNotHit() {
        val ink = box.copy(points = objectPoints(0.1f, 0.1f, 0.2f, 0.8f), text = "extraordinarilylongword another",
            textStyle = TextStyleSpec(font = TextFont.PACIFICO))
        val words = textWordLayout(ink, page).words
        assertTrue(words.first().bounds.size > 1)
        assertTrue(words.flatMap { it.bounds }.all { it.left >= 0 && it.right <= 100.01f && it.bottom <= 700.01f })
        val clipped = ink.copy(points = objectPoints(0.1f, 0.1f, 0.2f, 0.12f))
        assertTrue(textWordLayout(clipped, page).words.drop(1).all { it.bounds.isEmpty() })
    }
    @Test fun nativeExportsUseDifferentBundledTypefacesAndProducePdf() {
        val fonts = listOf(TextFont.SANS) + TextFont.entries.filter { it.resId != null }
        val hashes = fonts.map { font ->
            val ink = box.copy(text = "Hematology Hücre", textStyle = TextStyleSpec(font = font))
            val bytes = ByteArrayOutputStream().also { NoteFiles.exportImage(NoteDocument(pageSize = page).add(ink), it, true, 0.25f) }.toByteArray()
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        }
        assertEquals(fonts.size, hashes.toSet().size)
        val pdf = ByteArrayOutputStream().also {
            NoteFiles.exportPdf(Notebook(listOf(NoteDocument().add(box.copy(textStyle = TextStyleSpec(font = TextFont.CAVEAT))))), it)
        }.toByteArray()
        assertTrue(pdf.toString(Charsets.ISO_8859_1).startsWith("%PDF"))
    }
}
