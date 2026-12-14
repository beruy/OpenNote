package com.opennote.app

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class ClipboardHistoryTest {
    private fun item(name: String) = LibraryElement(name, NoteDocument(strokes = listOf(
        Ink(objectPoints(.1f,.2f,.8f,.5f), 0x44123456, 20f, InkTool.TEXT, text = name))))
    @Test fun newestItemsAreDeduplicatedBoundedAndKeepEditableContent() {
        val history = (1..12).fold(emptyList<LibraryElement>()) { list, i -> updatedClipboardHistory(list, item("Text $i")) }
        assertEquals(8, history.size)
        assertEquals("Text 12", history.first().name)
        val promoted = updatedClipboardHistory(history, history[3])
        assertEquals("Text 9", promoted.first().name)
        assertEquals(8, promoted.map { it.content }.distinct().size)
        assertEquals(0x44123456, promoted.first().content.strokes.single().color)
        val bytes = ByteArrayOutputStream().also { ElementLibraryCodec.write(promoted, it) }.toByteArray()
        assertEquals(promoted, ElementLibraryCodec.read(bytes.inputStream()))
    }
    @Test fun dragSourcesKeepHistorySeparateFromSavedLibraryAndLegacyClipboard() {
        for (i in 0 until MAX_CLIPBOARD_ITEMS) assertEquals(i, clipboardHistoryIndex(clipboardHistorySource(i)))
        assertNull(clipboardHistoryIndex(-1)); assertNull(clipboardHistoryIndex(0))
    }
    @Test fun screenshotRectangleUsesBoundsAndCanReturnToOriginalFreeform() {
        val triangle = listOf(InkPoint(.5f,.2f), InkPoint(.2f,.8f), InkPoint(.8f,.8f))
        assertEquals(objectPoints(.2f,.2f,.8f,.8f), screenshotOutline(triangle, true))
        assertEquals(triangle, screenshotOutline(triangle, false))
    }
}
