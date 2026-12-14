package com.opennote.app

import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class FreehandCurveRenderingTest {
    @Test fun editableCurvePreservesTheNaturalPenAppearanceOpacityAndPressure() {
        val size = PageSize()
        val source = Ink(List(161) { i -> InkPoint(.15f+.65f*i/160,
            .5f+.12f*sin(i*PI/80).toFloat(), .1f+.8f*i/160) }, 0x663864DE, 20f)
        val curve = requireNotNull(completePenShape(source, size, SnapOptions(), true))
        fun render(ink: Ink) = ByteArrayOutputStream().use { output ->
            NoteFiles.exportPng(NoteDocument(strokes = listOf(ink)), output)
            val bytes = output.toByteArray()
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 2 })
        }
        val actual = render(curve)
        val pen = render(curve.copy(tool = InkTool.PEN, shape = null))
        val flat = render(curve.copy(points = curve.points.map { it.copy(pressure = .5f) }))
        try {
            File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "freehand-curve-export.png")
                .outputStream().use { actual.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            var changed = 0
            for (y in 0 until actual.height) for (x in 0 until actual.width) {
                val a = actual.getPixel(x,y); val b = pen.getPixel(x,y)
                for (shift in 0..24 step 8)
                    assertTrue("Curve rendering changed pen opacity", abs((a ushr shift and 255)-(b ushr shift and 255)) <= 2)
                if (a != flat.getPixel(x,y)) changed++
            }
            assertTrue("Pressure variation was lost", changed > 100)
        } finally { actual.recycle(); pen.recycle(); flat.recycle() }
    }
}
