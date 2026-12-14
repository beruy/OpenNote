package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import org.junit.Assert.*
import org.junit.Test

class ImageEditTest {
    private val picture = Ink(objectPoints(.15f, .2f, .85f, .8f), 0, 1f, InkTool.IMAGE,
        image = "original", opacity = .45f)

    @Test fun nestedEditsKeepTheFirstImageAndItsMirroredFrame() {
        val first = picture.withImageEdit("cutout", ImageCrop(.2f, .1f, .8f, .9f))
        val next = first.withImageEdit("cropped", ImageCrop(.25f, .25f, .75f, .75f)).flippedImage(true)
        val restored = next.originalImage()
        val crop = next.imageEditSource!!.bounds
        assertEquals(.35f, crop.left, .0001f)
        assertEquals(.7f, crop.bottom, .0001f)
        assertEquals(picture.image, restored.image)
        assertEquals(picture.opacity, restored.opacity)
        assertNull(restored.imageEditSource)
        picture.flippedImage(true).points.zip(restored.points).forEach { (expected, actual) ->
            assertEquals(expected.x, actual.x, .0001f)
            assertEquals(expected.y, actual.y, .0001f)
        }
    }

    @Test fun editedAndRestoredPicturesSurviveSaveAndUndo() {
        val before = NoteDocument().add(picture)
        val edited = before.replace(mapOf(0 to picture.withImageEdit("trim", ImageCrop(left = .25f))))
        val restored = edited.replace(mapOf(0 to edited.strokes.single().originalImage()))
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(restored, it) }.toByteArray()
        val loaded = NoteCodec.read(ByteArrayInputStream(bytes))
        assertEquals(restored, loaded)
        assertEquals(edited.strokes, loaded.undoLast().strokes)
        assertEquals(before.strokes, loaded.undoLast().undoLast().strokes)
    }

    @Test fun ordinaryPicturesStillUseThePreviousPageFormat() {
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(NoteDocument().add(picture), it) }.toByteArray()
        val input = DataInputStream(ByteArrayInputStream(bytes))
        input.readInt()
        assertEquals(19, input.readInt())
    }

    @Test fun restoringACutoutMovedToTheEdgeFitsTheOriginalOnThePage() {
        val cut = picture.withImageEdit("cutout", ImageCrop(.2f, .1f, .8f, .9f))
        val atEdge = cut.centeredAt(InkPoint(1f, 1f))
        val restored = atEdge.originalImage()
        assertTrue(restored.points.all { it.x in 0f..1f && it.y in 0f..1f })
        assertEquals(.7f, restored.points[1].x - restored.points[0].x, .0001f)
        assertEquals(.6f, restored.points[3].y - restored.points[0].y, .0001f)
    }

    @Test fun aFreeformLineDoesNotCreateAnEmptyPicture() {
        assertNull(ImageCrop.freeform(listOf(InkPoint(.1f, .1f), InkPoint(.2f, .2f), InkPoint(.3f, .3f))))
        assertNotNull(ImageCrop.freeform(listOf(InkPoint(.1f, .1f), InkPoint(.2f, .2f), InkPoint(.3f, .1f))))
    }

    @Test fun changingPaperFormatReframesTheOriginalAndEditedImageTogether() {
        val cropped = picture.withImageEdit("cutout", ImageCrop(.2f, .1f, .8f, .9f))
        val format = PageSize(1200f, 800f)
        val expected = NoteDocument().add(picture).withPageSize(format).strokes.single()
        val restored = NoteDocument().add(cropped).withPageSize(format).strokes.single().originalImage()
        expected.points.zip(restored.points).forEach { (a, b) ->
            assertEquals(a.x, b.x, .0001f)
            assertEquals(a.y, b.y, .0001f)
        }
    }
}
