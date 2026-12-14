package com.opennote.app

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomTemplateTest {
    private val page = templatePageFromImage("aW1hZ2U=", 1.5f)
    private val stroke = Ink(listOf(InkPoint(0.2f, 0.2f), InkPoint(0.4f, 0.4f)), 123, 3f)

    @Test fun imagePageKeepsProportions() {
        assertEquals(1.5f, page.pageSize.height / page.pageSize.width, 1e-3f)
        assertTrue(page.templateBackground!!.isBackground)
    }

    @Test fun codecRoundTripsAndReadsOnlyTheFirstPage() {
        val pages = listOf(page, templatePageFromImage("c2Vjb25k", 1f))
        val bytes = ByteArrayOutputStream().also { CustomTemplateCodec.write("Planner", 42L, pages, it) }.toByteArray()
        val file = java.io.File("unused")
        val (meta, firstOnly) = CustomTemplateCodec.read(bytes.inputStream(), file, 1)
        assertEquals("Planner", meta.name); assertEquals(2, meta.pageCount); assertEquals(1, firstOnly.size)
        assertEquals(pages.map { it.strokes }, CustomTemplateCodec.read(bytes.inputStream(), file).second.map { it.strokes })
    }

    @Test fun templateGoesUnderInkAndUndoes() {
        val note = NoteDocument().add(stroke).copy(template = PageTemplate.GRID)
        val dressed = note.withTemplatePage(page)
        assertTrue(dressed.strokes.first().isBackground)
        assertEquals(PageTemplate.BLANK, dressed.template)
        assertEquals(page.pageSize, dressed.pageSize)
        assertEquals(2, dressed.strokes.size)
        assertTrue(dressed.undoLast().strokes.none { it.isBackground })
    }

    @Test fun newTemplateReplacesOldBackground() {
        val other = templatePageFromImage("b3RoZXI=", 1.5f)
        val twice = NoteDocument().add(stroke).withTemplatePage(page).withTemplatePage(other)
        assertEquals(1, twice.strokes.count { it.isBackground })
        assertEquals("b3RoZXI=", twice.templateBackground!!.image)
        assertNull(twice.withBackground(null).templateBackground)
    }

    @Test fun storeAddsListsRenamesAndDeletes() {
        val store = CustomTemplateStore(Files.createTempDirectory("templates").toFile())
        val added = store.add("Calendar", listOf(page, page))
        assertEquals(listOf("Calendar"), store.list().map { it.name })
        store.rename(store.list().single(), "Year")
        assertEquals("Year", store.list().single().name)
        assertEquals(2, store.pages(store.list().single()).size)
        store.delete(store.list().single())
        assertTrue(store.list().isEmpty()); assertEquals(2, added.pageCount)
    }

    @Test fun newTemplatesKeepOldOrdinals() {
        assertEquals(7, PageTemplate.ISOMETRIC.ordinal)
        assertTrue(TEMPLATE_GROUPS.flatMap { it.second }.toSet() == PageTemplate.entries.toSet())
    }
}
