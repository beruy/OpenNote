package com.opennote.app

import java.io.ByteArrayOutputStream
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class PdfSourceTest {
    @Test fun rotatedCropCoordinatesUseTheDisplayedTopLeftOrigin() {
        val point = InkPoint(.25f, .75f, .4f)
        val expected = listOf(InkPoint(60f, 120f, .4f), InkPoint(160f, 120f, .4f),
            InkPoint(160f, 320f, .4f), InkPoint(60f, 320f, .4f))
        listOf(0,90,180,270).forEachIndexed { index, rotation ->
            assertEquals(expected[index], pdfOriginalPoint(point, 10f, 20f, 200f, 400f, rotation))
        }
    }

    @Test fun pdfReferenceAndPressureSensitiveAnnotationsRoundTripWithUndoAndRedo() {
        val source = PdfSource(UUID.randomUUID().toString(), 42)
        val background = Ink(objectPoints(0f,0f,1f,1f),0,1f,InkTool.IMAGE,image=source.encode(),locked=true,isBackground=true)
        val note = NoteDocument(strokes=listOf(background),undo=emptyList()).add(Ink(listOf(
            InkPoint(.2f,.3f,.25f),InkPoint(.6f,.8f,.9f)),0xFF123456.toInt(),3f))
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(note,it) }.toByteArray()
        val restored = NoteCodec.read(bytes.inputStream())
        assertEquals(note,restored)
        assertEquals(source,restored.pdfSource())
        assertEquals(note.strokes,restored.undoLast().redoLast().strokes)
        val view = PageViewport(1440f,900f,zoom=4f,panX=137f,panY=-105f,pageSize=PageSize(800f,1200f))
        val original = InkPoint(255f,750f)
        val roundTrip = view.toPage(view.toScreen(original))
        assertEquals(original.x,roundTrip.x,.001f); assertEquals(original.y,roundTrip.y,.001f)
    }
}
