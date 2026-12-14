package com.opennote.app

import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class SelectionExportTest {
    @Test fun trimsThickInkAndOmitsPaperWithoutChangingSource() {
        val ink = Ink(listOf(InkPoint(0.3f, 0.4f), InkPoint(0.6f, 0.4f)), Color.BLUE, 20f, penStyle = PenStyle.BALL)
        val page = NoteDocument(strokes = listOf(ink), paperStyle = PaperStyle(Color.YELLOW))
        val png = ByteArrayOutputStream().also { NoteFiles.exportSelectionPng(page, it) }.toByteArray()
        val bitmap = BitmapFactory.decodeByteArray(png, 0, png.size)
        try {
            assertTrue(bitmap.width > bitmap.height)
            assertTrue(bitmap.width < 1000)
            assertTrue(bitmap.height > 20)
            assertEquals(0, Color.alpha(bitmap.getPixel(0, 0)))
            assertEquals(Color.BLUE, bitmap.getPixel(bitmap.width / 2, bitmap.height / 2))
            assertEquals(listOf(ink), page.strokes)
        } finally { bitmap.recycle() }
    }

    @Test fun reciprocalExportLeavesTheAsymptoteGapTransparent() {
        val spec = ShapeSpec(ShapeKind.RECIPROCAL,listOf(InkPoint(.2f,.2f),InkPoint(.8f,.8f)))
        val page = NoteDocument(strokes=listOf(Ink(spec.outline(4f),Color.BLUE,4f,InkTool.SHAPE,shape=spec)))
        val png=ByteArrayOutputStream().also { NoteFiles.exportSelectionPng(page,it) }.toByteArray()
        val bitmap=BitmapFactory.decodeByteArray(png,0,png.size)
        try {
            for (dy in -8..8) for (dx in -8..8)
                assertEquals(0,Color.alpha(bitmap.getPixel(bitmap.width/2+dx,bitmap.height/2+dy)))
        } finally { bitmap.recycle() }
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptySelectionIsRejected() {
        NoteFiles.exportSelectionPng(NoteDocument(strokes = emptyList()), ByteArrayOutputStream())
    }
}
