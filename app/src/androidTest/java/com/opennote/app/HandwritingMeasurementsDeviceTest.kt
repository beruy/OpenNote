package com.opennote.app

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.*
import org.junit.Test

class HandwritingMeasurementsDeviceTest {
    private fun measurementPixels(ink: Ink, guided: Boolean = false, arc: ProtractorState? = null): Int {
        val bitmap = Bitmap.createBitmap(800, 1000, Bitmap.Config.ARGB_8888)
        try {
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(android.graphics.Canvas(bitmap)), Size(800f, 1000f)) {
                drawInkMeasurements(ink, PageViewport(800f, 1000f), arc, guided)
            }
            val pixels = IntArray(800 * 1000)
            bitmap.getPixels(pixels, 0, 800, 0, 0, 800, 1000)
            return pixels.count { it ushr 24 != 0 }
        } finally { bitmap.recycle() }
    }

    private fun stroke(tool: InkTool) = Ink(listOf(InkPoint(.2f, .3f), InkPoint(.4f, .5f), InkPoint(.7f, .4f)),
        0xFF18243B.toInt(), 3f, tool)

    @Test fun normalHandwritingAndHighlightingRenderNoMeasurementPixels() {
        // Covers the shared renderer used by both the main canvas and Zoom writing.
        assertEquals(0, measurementPixels(stroke(InkTool.PEN)))
        assertEquals(0, measurementPixels(stroke(InkTool.HIGHLIGHTER)))
    }

    @Test fun geometryAndInstrumentStrokesKeepTheirMeasurements() {
        val pen = stroke(InkTool.PEN)
        assertTrue(measurementPixels(pen, guided = true) > 0)
        assertTrue(measurementPixels(pen, arc = ProtractorState(.5f, .5f, 0f)) > 0)
        val shape = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(.2f, .3f), InkPoint(.7f, .6f)))
        assertTrue(measurementPixels(pen.copy(shape = shape)) > 0)
    }
}
