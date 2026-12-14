package com.opennote.app
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
class BackgroundRemovalTest {
    @Test fun referencePhotoProducesAVisibleTransparentCutout() {
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val photo = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("segmentationPhoto")
        assumeTrue("Pass a reference photo in the segmentationPhoto argument", !photo.isNullOrBlank())
        val original = Ink(objectPoints(.1f, .2f, .9f, .8f), 0, 1f, InkTool.IMAGE, image = photo!!)
        val cutout = NoteFiles.removeBackground(instrumentation.targetContext, original)
        val bitmap = imageBitmap(cutout.image)!!
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        assertTrue(pixels.any { Color.alpha(it) == 0 })
        assertTrue(pixels.any { Color.alpha(it) > 200 })
        assertEquals(original.image, cutout.originalImage().image)
    }
    @Test fun largeCutoutKeepsTransparencyWithinStorageLimit() {
        val bitmap = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888)
        try {
            val random = java.util.Random(42)
            val pixels = IntArray(bitmap.width * bitmap.height) {
                (128 shl 24) or random.nextInt(0x1000000)
            }
            bitmap.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val original = Ink(objectPoints(.1f, .2f, .9f, .8f), 0, 1f, InkTool.IMAGE, image = "original")
            val cut = NoteFiles.trimBackgroundResult(original, bitmap)
            val bytes = Base64.decode(cut.image, Base64.NO_WRAP)
            assertTrue(bytes.size <= 3 * 1024 * 1024)
            assertArrayEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10), bytes.take(8).toByteArray())
            val decoded = imageBitmap(cut.image)!!
            assertTrue(decoded.hasAlpha())
            assertEquals(128, Color.alpha(decoded.getPixel(decoded.width / 2, decoded.height / 2)))
            assertEquals(original.points, cut.points)
            assertEquals(1024, bitmap.width)
            assertFalse(bitmap.isRecycled)
        } finally { bitmap.recycle() }
    }
    @Test fun cutoutKeepsSoftEdgesPlacementAndUndo() {
        val bitmap=Bitmap.createBitmap(100,100,Bitmap.Config.ARGB_8888)
        try {
            for(y in 30..69) for(x in 20..79) bitmap.setPixel(x,y,Color.RED)
            bitmap.setPixel(19,30,0x04FF0000)
            val original=Ink(objectPoints(.1f,.2f,.9f,.8f),0,1f,InkTool.IMAGE,image="original")
            val cut=NoteFiles.trimBackgroundResult(original,bitmap)
            val decoded=imageBitmap(cut.image)!!
            assertEquals(61,decoded.width);assertEquals(40,decoded.height)
            assertEquals(4,Color.alpha(decoded.getPixel(0,0)))
            assertEquals(.252f,cut.points[0].x,.00001f)
            assertEquals(.38f,cut.points[0].y,.00001f)
            assertEquals(original.image, cut.originalImage().image)
            val page=NoteDocument().add(original)
            assertEquals(page.strokes,page.replace(mapOf(0 to cut)).undoLast().strokes)
            assertFalse(bitmap.isRecycled)
        } finally {bitmap.recycle()}
    }
    @Test fun ellipseCropHasSoftEdgesAndCanRevealTheSourceForAnotherCrop() {
        val bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.RED)
            val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            val image = Ink(objectPoints(.1f, .2f, .9f, .8f), 0, 1f, InkTool.IMAGE,
                image = Base64.encodeToString(bytes, Base64.NO_WRAP), opacity = .6f)
            val cropped = NoteFiles.cropImage(image, ImageCrop(.2f, .2f, .8f, .8f, CropShape.ELLIPSE))
            val pixels = imageBitmap(cropped.image)!!
            assertEquals(0, Color.alpha(pixels.getPixel(0, 0)))
            assertEquals(255, Color.alpha(pixels.getPixel(30, 30)))
            assertTrue((0 until pixels.width).any { Color.alpha(pixels.getPixel(it, 3)) in 1..254 })
            val restored = cropped.originalImage()
            assertEquals(image.image, restored.image)
            assertEquals(.6f, restored.opacity, 0f)
            val recropped = NoteFiles.cropImage(restored, ImageCrop(right = .15f))
            assertEquals(Color.RED, imageBitmap(recropped.image)!!.getPixel(0, 0))
        } finally { bitmap.recycle() }
    }
    @Test fun emptyResultFailsWithoutReplacingOriginal() {
        val bitmap=Bitmap.createBitmap(10,10,Bitmap.Config.ARGB_8888)
        try {
            val original=Ink(objectPoints(.1f,.1f,.5f,.5f),0,1f,InkTool.IMAGE,image="original")
            assertThrows(IllegalArgumentException::class.java) { NoteFiles.trimBackgroundResult(original,bitmap) }
            assertEquals("original",original.image)
        } finally {bitmap.recycle()}
    }
}
