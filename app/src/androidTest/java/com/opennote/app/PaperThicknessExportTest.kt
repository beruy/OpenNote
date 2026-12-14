package com.opennote.app
import android.graphics.BitmapFactory
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
class PaperThicknessExportTest {
    @Test fun thickerGridSurvivesPngExport() {
        fun darkPixels(width: Float): Int {
            val page=NoteDocument(template=PageTemplate.GRID,paperStyle=PaperStyle(rulingColor=0xFF000000.toInt(),lineWidth=width))
            val bytes=ByteArrayOutputStream().also { NoteFiles.exportPng(page,it) }.toByteArray()
            val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size)
            try {
                var count=0
                for (y in 100 until 300) for(x in 100 until 300)
                    if ((bitmap.getPixel(x,y) and 255)<200) count++
                return count
            } finally {bitmap.recycle()}
        }
        assertTrue(darkPixels(3f)>darkPixels(1f)*2)
    }
}
