package com.opennote.app

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class PdfOutlineSearchTest {
    private val source = "0d944063-9712-4db6-8cb1-c906de4dbf62"

    private fun page() = NoteDocument(strokes = listOf(Ink(
        objectPoints(0f, 0f, 1f, 1f), 0, 1f, InkTool.IMAGE, locked = true, isBackground = true,
        text = encodePdfPage(emptyList(), emptyList(), listOf(
            PdfBookmark(source, 1, null, "Circulation chapter"),
            PdfBookmark(source, 2, 1, "Pulmonary vessels")
        ))
    )))

    @Test fun importedOutlineTitlesAreSearchableWithoutOcrOrNativeText() {
        val book = Notebook(listOf(NoteDocument(), page()))
        val result = book.searchText("  PULMONARY  ").single()
        assertEquals(1, result.pageIndex)
        assertEquals(-1, result.objectIndex)
        assertTrue(result.excerpt.contains("Pulmonary vessels"))
        val hit = requireNotNull(notebookSearchHit(NamedNotebook("pdf", "Lecture", book), "circulation"))
        assertEquals(1, hit.pageIndex)
        assertTrue(hit.excerpt.contains("Circulation chapter"))
    }

    @Test fun savedAndReorderedOutlineSearchKeepsTheCurrentPageTarget() {
        val original = Notebook(listOf(NoteDocument(), page())).movePage(1, 0)
        val bytes = ByteArrayOutputStream().also { NotebookCodec.write(original, it) }.toByteArray()
        val restored = NotebookCodec.read(bytes.inputStream())
        assertEquals(0, restored.searchText("vessels").single().pageIndex)
        val named = NamedNotebook("pdf", "Lecture", restored)
        assertEquals(0, notebookSearchHit(named, "vessels")?.pageIndex)
        val deleted = restored.deletePages(setOf(0))
        assertTrue(deleted.searchText("vessels").isEmpty())
        assertNull(notebookSearchHit(named.copy(notebook = deleted), "vessels"))
    }

    @Test fun searchNeverExposesPdfMetadataOrErasedHeadings() {
        val hidden = page().strokes.single()
        val book = Notebook(listOf(page(), NoteDocument(undo = listOf(
            InkEdit(removed = listOf(IndexedInk(0, hidden)))
        ))))
        listOf(source, "pdfbookmarks:v1", "Q2lyY3VsYXRpb24gY2hhcHRlcg==").forEach { query ->
            assertTrue(book.searchText(query).isEmpty())
            assertNull(notebookSearchHit(NamedNotebook("pdf", "Lecture", book), query))
        }
        assertEquals(1, book.searchText("vessels").size)
    }
}
