package com.opennote.app

import android.graphics.BitmapFactory
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class StickyPlanningDeviceTest {
    @Test fun transparentPaperIncludesTheHeaderCornerAndFoldedMarker() {
        val size = PageSize()
        val paper = stickyNote(InkPoint(.5f, .5f), size).copy(fillColor = 0x00FF0000)
        fun render(ink: Ink) = ByteArrayOutputStream().use { output ->
            NoteFiles.exportPng(NoteDocument(strokes = listOf(ink), paperStyle = PaperStyle(color = 0xFF204060.toInt())), output)
            val bytes = output.toByteArray()
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
        for (note in listOf(paper, paper.foldedSticky(size))) {
            val bitmap = render(note)
            try {
                val area = selectionBounds(listOf(note), setOf(0))!!
                for (y in (area.minY * bitmap.height).toInt()..(area.maxY * bitmap.height).toInt())
                    for (x in (area.minX * bitmap.width).toInt()..(area.maxX * bitmap.width).toInt())
                        assertEquals("The transparent paper left opaque decoration at $x,$y", 0xFF204060.toInt(), bitmap.getPixel(x,y))
            } finally { bitmap.recycle() }
        }
    }

    @Test fun authorIsVisibleInPngExportAndHiddenWhenCollapsed() {
        val sticky = stickyNote(InkPoint(.5f, .5f), PageSize())
        fun render(ink: Ink) = ByteArrayOutputStream().use { output ->
            NoteFiles.exportPng(NoteDocument(strokes = listOf(ink)), output)
            val bytes = output.toByteArray()
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
        fun differentPixels(a: Ink, b: Ink): Int {
            val first = render(a); val second = render(b)
            try {
                var count = 0
                for (y in 0 until first.height) for (x in 0 until first.width) {
                    if (first.getPixel(x, y) != second.getPixel(x, y)) count++
                }
                return count
            } finally { first.recycle(); second.recycle() }
        }
        val authored = sticky.withStickyAuthor("Berna Çağrı")
        assertTrue(differentPixels(sticky, authored) > 20)
        assertEquals(0, differentPixels(sticky.foldedSticky(PageSize()), authored.foldedSticky(PageSize())))
        assertTrue(differentPixels(sticky, authored.foldedSticky(PageSize()).unfoldedSticky()) > 20)
    }
}
