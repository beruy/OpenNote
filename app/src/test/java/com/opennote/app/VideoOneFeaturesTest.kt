package com.opennote.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Features from the "Your Ultimate Note-Taking Companion" walkthrough. */
class VideoOneFeaturesTest {
    @Test fun freeformCropKeepsTheOutlineBoundingBox() {
        val crop = ImageCrop.freeform(listOf(InkPoint(0.2f, 0.3f), InkPoint(0.7f, 0.25f), InkPoint(0.6f, 0.9f), InkPoint(1.4f, 0.5f)))!!
        assertEquals(CropShape.FREEFORM, crop.shape)
        assertEquals(0.2f, crop.left, 0f); assertEquals(1f, crop.right, 0f)
        assertEquals(0.25f, crop.top, 0f); assertEquals(0.9f, crop.bottom, 0f)
        assertNull(ImageCrop.freeform(listOf(InkPoint(0.5f, 0.5f), InkPoint(0.505f, 0.5f), InkPoint(0.5f, 0.51f))))
    }

    @Test fun droppedObjectIsCentredAtTheDropPointAndStaysOnThePage() {
        val ink = Ink(objectPoints(0.1f, 0.1f, 0.3f, 0.2f), 0, 1f, InkTool.IMAGE)
        val moved = ink.centeredAt(InkPoint(0.5f, 0.5f))
        assertEquals(0.4f, moved.points[0].x, 1e-5f); assertEquals(0.45f, moved.points[0].y, 1e-5f)
        val edge = ink.centeredAt(InkPoint(0.99f, 0.99f))
        assertEquals(1f, edge.points[2].x, 1e-5f); assertEquals(1f, edge.points[2].y, 1e-5f)
    }

    @Test fun selectedPagesAreDuplicatedTogetherInOrder() {
        val pages = List(4) { NoteDocument(strokes = listOf(Ink(listOf(InkPoint(0.1f * (it + 1), 0.5f)), 0, 2f))) }
        val book = Notebook(pages).duplicatePages(setOf(2, 0))
        assertEquals(6, book.pages.size)
        assertEquals(pages[0].strokes, book.pages[3].strokes)
        assertEquals(pages[2].strokes, book.pages[4].strokes)
        assertEquals(3, book.current)
    }

    @Test fun newPaperTemplatesSurviveSaving() {
        for (template in listOf(PageTemplate.HEXAGON, PageTemplate.ISOMETRIC)) {
            val bytes = ByteArrayOutputStream().also { NoteCodec.write(NoteDocument(template = template), it) }.toByteArray()
            assertEquals(template, NoteCodec.read(ByteArrayInputStream(bytes)).template)
        }
    }

    @Test fun rotationSnapsNearMultiplesOfFifteen() {
        assertEquals(45f, snapSelectionAngle(47.5f), 0f)
        assertEquals(52f, snapSelectionAngle(52f), 0f)
        assertTrue(snapSelectionAngle(-89f) == -90f)
    }
}
