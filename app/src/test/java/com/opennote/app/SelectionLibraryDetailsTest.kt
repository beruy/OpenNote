package com.opennote.app

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.*
import org.junit.Test

class SelectionLibraryDetailsTest {
    @Test fun tagsPersistAndLegacyElementsOpenWithoutTags() {
        val content = NoteDocument()
        val element = LibraryElement("Brain", content, " Anatomy, anatomy, Biology ")
        val bytes = ByteArrayOutputStream().also { ElementLibraryCodec.write(listOf(element), it) }.toByteArray()
        assertEquals(listOf(element.copy(tags = "Anatomy, Biology")), ElementLibraryCodec.read(bytes.inputStream()))
        val note = ByteArrayOutputStream().also { NoteCodec.write(content, it) }.toByteArray()
        val old = ByteArrayOutputStream().also { out -> DataOutputStream(out).apply {
            writeInt(0x4F4E454C); writeInt(1); writeInt(1); writeUTF("Old sticker")
            writeInt(note.size); write(note)
        } }.toByteArray()
        assertEquals(listOf(LibraryElement("Old sticker", content)), ElementLibraryCodec.read(old.inputStream()))
    }

    @Test fun tagFiltersKeepOriginalIndicesAndNormalizeDuplicates() {
        val elements = listOf(LibraryElement("Cat", NoteDocument(), "Art"),
            LibraryElement("Brain", NoteDocument(), "Anatomy, anatomy"), LibraryElement("Heart", NoteDocument(), "ANATOMY, Biology"))
        assertEquals(listOf(1, 2), filteredLibraryElements(elements, " anatomy ").map { it.index })
        assertEquals(2, elementTagCatalog(elements).single { notebookTagKey(it.name) == "anatomy" }.count)
        assertEquals(elements.indices.toList(), filteredLibraryElements(elements, null).map { it.index })
        assertEquals("", normalizeElementTags(" , , "))
        assertEquals(20, notebookTags(normalizeElementTags((1..30).joinToString(",") { "Tag $it" })).size)
    }

    @Test fun selectionRgbPreservesPerObjectOpacityAndSkipsLockedAndUnsupportedObjects() {
        val pen = Ink(listOf(InkPoint(.2f,.3f), InkPoint(.4f,.5f)), 0x44123456, 4f)
        val text = pen.copy(tool = InkTool.TEXT, color = 0x99123456.toInt(), text = "Brain")
        val locked = pen.copy(locked = true)
        val image = pen.copy(tool = InkTool.IMAGE)
        val page = NoteDocument(strokes = listOf(pen, text, locked, image))
        val recolored = page.recolorSelectedInk(setOf(0, 1, 2, 3, 99), rgb = 0xFFAABBCC.toInt())
        assertEquals(0x44AABBCC, recolored.strokes[0].color)
        assertEquals(0x99AABBCC.toInt(), recolored.strokes[1].color)
        assertEquals(locked, recolored.strokes[2]); assertEquals(image, recolored.strokes[3])
        assertEquals(page.strokes, recolored.undoLast().strokes)
        val faded = recolored.recolorSelectedInk(setOf(0, 1), opacity = .5f)
        assertEquals(128, faded.strokes[0].color ushr 24)
        assertEquals(0xAABBCC, faded.strokes[1].color and 0xFFFFFF)
    }

    @Test fun menusStayOnCanvasForOffscreenAndFullPageSelections() {
        for (bounds in listOf(listOf(450f, 250f, 700f, 550f), listOf(-100f, -300f, 700f, 900f), listOf(20f, 10f, 80f, 100f))) {
            val p = selectionMenuPosition(bounds[0], bounds[1], bounds[2], bounds[3], 600f, 800f, 280f, 96f, 8f, 56f)
            assertTrue(p.x >= 8f && p.x + 280f <= 592f)
            assertTrue(p.y >= 0f && p.y + 96f <= 800f)
        }
        assertEquals(148f, selectionMenuPosition(100f,300f,400f,500f,600f,800f,280f,96f,8f,56f).y, .001f)
    }
}
