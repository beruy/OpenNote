package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class NotebookLinkTest {
    @Test fun pageTargetSurvivesReorderSaveAndDuplication() {
        val anchor = "6d0197e4-a187-44a2-805b-02cfe8da4078"
        val bookId = "a58e103e-00cf-4d70-bfd0-8d485d9cb04d"
        val link = "opennote://notebook/$bookId#$anchor"
        assertEquals(bookId, notebookLinkId(link))
        assertEquals(anchor, notebookLinkAnchor(link))
        assertEquals(link, canvasLinkAddress(link))
        val original = Notebook(listOf(NoteDocument(linkAnchor = anchor), NoteDocument()))
        val moved = original.movePage(0, 1).duplicatePage(1)
        val bytes = java.io.ByteArrayOutputStream().also { NotebookCodec.write(moved, it) }.toByteArray()
        val restored = NotebookCodec.read(bytes.inputStream())
        assertEquals(1, restored.pages.indexOfFirst { it.linkAnchor == anchor })
        assertEquals(1, restored.pages.count { it.linkAnchor == anchor })
        assertNull(restored.pages[2].linkAnchor)
        assertEquals(1, original.insertPages(1, listOf(original.pages[0])).pages.count { it.linkAnchor == anchor })
        assertTrue(restored.deletePages(setOf(1)).pages.none { it.linkAnchor == anchor })
        assertNull(canvasLinkAddress("opennote://notebook/$bookId#invalid"))
        assertNull(canvasLinkAddress("$link#extra"))
    }
    @Test fun syncKeepsAnAnchorWhileAnotherDeviceAddsInk() {
        val anchor = "6d0197e4-a187-44a2-805b-02cfe8da4078"
        val base = NotebookLibrary(listOf(NamedNotebook("book", "Book", Notebook())), "book")
        val local = base.update(Notebook(listOf(NoteDocument(linkAnchor = anchor))))
        val remote = base.update(Notebook(listOf(NoteDocument().add(Ink(listOf(InkPoint(.1f,.1f),InkPoint(.2f,.2f)),0,3f)))))
        val merged = reconcileCloudLibrary(local, remote, base)
        assertEquals(1, merged.books.size)
        assertEquals(anchor, merged.selected!!.notebook.page.linkAnchor)
        assertEquals(1, merged.selected!!.notebook.page.strokes.size)
    }
    @Test fun notebookLinksSurviveSavingAndRemainTappable() {
        val link = "opennote://notebook/a58e103e-00cf-4d70-bfd0-8d485d9cb04d"
        val ink = Ink(objectPoints(.2f, .2f, .4f, .4f), 0, 20f, InkTool.TEXT, text = "Notes", linkUrl = link)
        val page = NoteDocument().add(ink)
        val bytes = java.io.ByteArrayOutputStream().also { NoteCodec.write(page, it) }.toByteArray()
        val restored = NoteCodec.read(bytes.inputStream())
        assertEquals(link, restored.strokes.single().linkUrl)
        assertEquals(link, restored.readingLinkAt(InkPoint(.3f, .3f)))
    }
    @Test fun internalLinksRequireAnExactNotebookIdentifier() {
        val id = "a58e103e-00cf-4d70-bfd0-8d485d9cb04d"
        val link = "opennote://notebook/$id"
        assertEquals(id, notebookLinkId(link))
        assertEquals(link, canvasLinkAddress(link))
        listOf("$link/1", "$link?redirect=https://example.com", "opennote://notebook/invalid",
            "opennote://other/$id", "javascript:alert(1)").forEach { assertNull(canvasLinkAddress(it)) }
        assertEquals("https://example.com", canvasLinkAddress("https://example.com"))
    }
}
