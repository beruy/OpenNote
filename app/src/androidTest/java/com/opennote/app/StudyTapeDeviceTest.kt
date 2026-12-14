package com.opennote.app

import android.graphics.BitmapFactory
import android.graphics.Color
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class StudyTapeDeviceTest {
    @Test fun tapeCoversAndRevealsRealHandwritingInExport() {
        val size = PageSize(1000f, 1000f)
        val writing = Ink(listOf(InkPoint(.25f, .5f), InkPoint(.75f, .5f)), Color.BLACK, 10f)
        val tape = studyTape(writing.points, Color.YELLOW, 60f)
        fun centre(cover: Ink): Int {
            val output = ByteArrayOutputStream()
            NoteFiles.exportPng(NoteDocument(strokes = listOf(writing, cover), pageSize = size), output)
            val bytes = output.toByteArray()
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            return try { bitmap.getPixel(bitmap.width / 2, bitmap.height / 2) } finally { bitmap.recycle() }
        }
        assertEquals(Color.YELLOW, centre(tape))
        val revealed = centre(tape.toggledStudyTape())
        assertTrue(Color.red(revealed) < 80 && Color.green(revealed) < 80)
    }
}
