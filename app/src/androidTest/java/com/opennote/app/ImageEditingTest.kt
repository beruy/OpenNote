package com.opennote.app

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class ImageEditingTest {
    private fun image(): Bitmap = Bitmap.createBitmap(100,60,Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.RED)
        android.graphics.Canvas(this).drawRect(50f,0f,100f,60f,android.graphics.Paint().apply { color = Color.BLUE })
    }
    @Test fun cropChangesPixelsAndFrameAndUndoRestoresOriginalPayload() {
        val source = image()
        val bytes = ByteArrayOutputStream().also { source.compress(Bitmap.CompressFormat.PNG,100,it) }.toByteArray()
        source.recycle()
        val original = Ink(objectPoints(0.2f,0.2f,0.8f,0.6f),0,1f,InkTool.IMAGE,
            image = Base64.encodeToString(bytes,Base64.NO_WRAP))
        val cropped = NoteFiles.cropImage(original,ImageCrop(left = 0.5f))
        val decoded = Base64.decode(cropped.image,Base64.NO_WRAP)
        val bitmap = android.graphics.BitmapFactory.decodeByteArray(decoded,0,decoded.size)
        try {
            assertEquals(50,bitmap.width);assertEquals(60,bitmap.height)
            assertEquals(Color.BLUE,bitmap.getPixel(25,30))
            assertEquals(0.5f,cropped.points[0].x,0.00001f)
        } finally { bitmap.recycle() }
        val document = NoteDocument().add(original)
        val edited = document.replace(mapOf(0 to cropped))
        assertEquals(document.strokes,edited.undoLast().strokes)
        assertThrows(IllegalArgumentException::class.java) { NoteFiles.cropImage(original.copy(locked = true),ImageCrop()) }
    }
    @Test fun exifOrientationRotatesAndMirrorsPixelsBeforeFraming() {
        val source = image()
        try {
            val normal = orientImage(source,1)
            assertSame(source,normal)
            val rotated = orientImage(source,6)
            try {
                assertEquals(60,rotated.width);assertEquals(100,rotated.height)
                assertEquals(Color.RED,rotated.getPixel(30,20))
                assertEquals(Color.BLUE,rotated.getPixel(30,80))
            } finally { rotated.recycle() }
            val flipped = orientImage(source,2)
            try {
                assertEquals(Color.BLUE,flipped.getPixel(20,30))
                assertEquals(Color.RED,flipped.getPixel(80,30))
            } finally { flipped.recycle() }
        } finally { source.recycle() }
    }
}
