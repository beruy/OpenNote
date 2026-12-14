package com.opennote.app

import org.junit.Assert.*
import org.junit.Test

class PdfAreaCleanupTest {
    private val white = 0xFFFFFFFF.toInt()
    private val gridColor = 0xFFC0CCD8.toInt()
    private val area = objectPoints(.25f,.25f,.75f,.75f)
    private fun grid() = IntArray(64 * 64) { index -> if (index % 64 % 8 == 0 || index / 64 % 8 == 0) gridColor else white }

    @Test fun removesBakedInBlackScribbleAndRestoresContinuousGrid() {
        val paper = grid(); val marked = paper.copyOf()
        for (x in 20..42) for (dy in -1..1) marked[(x + dy) * 64 + x] = 0xFF000000.toInt()
        val restored = cleanPaperPixels(marked,64,64,area,PdfCleanupMode.REMOVE_MARKS,white)
        assertArrayEquals(paper, restored)
        assertNotEquals(marked[32 * 64 + 32], restored[32 * 64 + 32])
    }
    @Test fun emptyGridDoesNotCreateAnEdit() {
        val paper = grid()
        assertSame(paper, cleanPaperPixels(paper,64,64,area,PdfCleanupMode.REMOVE_MARKS,white))
    }
    @Test fun clearModeRemovesBackgroundInsideSelectionAndLeavesEveryOutsidePixelUntouched() {
        val marked = grid().also { it[32 * 64 + 32] = 0xFF000000.toInt(); it[8 * 64 + 8] = 0xFF000000.toInt() }
        val result = cleanPaperPixels(marked,64,64,area,PdfCleanupMode.CLEAR_AREA,white)
        for (y in 0..63) for (x in 0..63) assertEquals(if (x in 16..47 && y in 16..47) white else marked[y*64+x], result[y*64+x])
    }
    @Test fun freeformOutlineDoesNotClearItsEntireBoundingRectangle() {
        val pixels = IntArray(64*64) { 0xFF000000.toInt() }
        val triangle = listOf(InkPoint(.25f,.25f), InkPoint(.75f,.25f), InkPoint(.25f,.75f))
        val result = cleanPaperPixels(pixels,64,64,triangle,PdfCleanupMode.CLEAR_AREA,white)
        assertEquals(white, result[20*64+20]); assertEquals(pixels[44*64+44], result[44*64+44])
    }
    @Test fun lightColoredPaperIsRestoredWithoutTurningItWhite() {
        val tan = 0xFFFFEBCD.toInt(); val pixels = IntArray(64*64) { tan }
        pixels[32*64+32] = 0xFF000000.toInt()
        assertEquals(tan, cleanPaperPixels(pixels,64,64,area,PdfCleanupMode.REMOVE_MARKS,white)[32*64+32])
    }
    @Test fun faintAntialiasAndCompressionFringesAreCleanedWithoutTouchingMatchingPaper() {
        val pixels = IntArray(64*64) { white }
        pixels[32*64+32] = 0xFF000000.toInt(); pixels[32*64+33] = 0xFFE6E6E6.toInt()
        pixels[32*64+34] = 0xFFF0F0F0.toInt()
        val result = cleanPaperPixels(pixels,64,64,area,PdfCleanupMode.REMOVE_MARKS,white)
        assertEquals(white, result[32*64+33]); assertEquals(white, result[32*64+34])
        assertEquals(pixels[32*64+35], result[32*64+35])
    }
    @Test fun darkBackgroundRequiresExplicitClearMode() {
        val pixels = IntArray(64*64) { 0xFF777777.toInt() }
        assertThrows(IllegalArgumentException::class.java) { cleanPaperPixels(pixels,64,64,area,PdfCleanupMode.REMOVE_MARKS,white) }
        assertEquals(white, cleanPaperPixels(pixels,64,64,area,PdfCleanupMode.CLEAR_AREA,white)[32*64+32])
    }
    @Test fun whollyOutsidePolygonDoesNotChangeImage() {
        val pixels = grid()
        assertSame(pixels, cleanPaperPixels(pixels,64,64,objectPoints(2f,2f,3f,3f),PdfCleanupMode.CLEAR_AREA,white))
    }
    @Test fun pixelsOutsideSelectionAndOriginalInputRemainExact() {
        val pixels = grid(); val original = pixels.copyOf()
        pixels[32*64+32] = 0xFF000000.toInt(); val marked = pixels.copyOf()
        val result = cleanPaperPixels(pixels,64,64,area,PdfCleanupMode.REMOVE_MARKS,white)
        assertArrayEquals(marked,pixels)
        for (y in 0..63) for (x in 0..63) if (x !in 16..47 || y !in 16..47) assertEquals(original[y*64+x],result[y*64+x])
    }
}
