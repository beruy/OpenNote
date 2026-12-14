package com.opennote.app

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class ExternalContentTest {
    @Test fun pdfMimeAndFileNamesAreRoutedSeparatelyFromImages() {
        assertEquals(ExternalContentKind.PDF, externalContentKind("application/pdf"))
        assertEquals(ExternalContentKind.PDF, externalContentKind("application/octet-stream", "Lecture.PDF"))
        assertEquals(ExternalContentKind.IMAGE, externalContentKind("image/png"))
        assertEquals(ExternalContentKind.TEXT, externalContentKind("text/plain; charset=utf-8"))
        assertEquals(ExternalContentKind.TEXT, externalContentKind(null, "Notes.md"))
        assertEquals(ExternalContentKind.UNSUPPORTED, externalContentKind("application/zip", "backup.zip"))
    }

    @Test fun mixedOrOversizedBatchesFailBeforeImport() {
        validateExternalBatch(List(20) { ExternalContentKind.IMAGE })
        validateExternalBatch(listOf(ExternalContentKind.PDF))
        assertThrows(IllegalArgumentException::class.java) { validateExternalBatch(listOf(ExternalContentKind.PDF, ExternalContentKind.IMAGE)) }
        assertThrows(IllegalArgumentException::class.java) { validateExternalBatch(List(21) { ExternalContentKind.IMAGE }) }
        assertThrows(IllegalArgumentException::class.java) { validateExternalBatch(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { validateExternalBatch(listOf(ExternalContentKind.UNSUPPORTED)) }
    }

    @Test fun sharedTextIsBoundedAndRetainsItsOriginalContent() {
        val text = "Shared lecture\nHücre 🧠\nhttps://example.com"
        assertEquals(text, externalText(text))
        assertThrows(IllegalArgumentException::class.java) { externalText(" ") }
        assertThrows(IllegalArgumentException::class.java) { externalText("x".repeat(16001)) }
    }

    @Test fun sharedTextNotebookIsPreparedCompletelyAndSurvivesReload() {
        val book = externalTextNotebook("Lecture notes\nImportant concept")
        assertEquals("Lecture notes\nImportant concept", book.page.strokes.single().text)
        assertTrue(book.page.strokes.single().points.all { it.x in 0f..1f && it.y in 0f..1f })
        val bytes = ByteArrayOutputStream().also { NotebookCodec.write(book, it) }.toByteArray()
        assertEquals(book, NotebookCodec.read(bytes.inputStream()))
    }
}
