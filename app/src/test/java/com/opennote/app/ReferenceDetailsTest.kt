package com.opennote.app

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class ReferenceDetailsTest {
    @Test fun lockedDimensionsPreserveRatioAndRejectInvalidOrOversizedPages() {
        val page = PageSize.millimeters(100f, 200f)
        val resized = resizedPageDimension(page, 150f, width = true, keepRatio = true)!!
        assertEquals(150f, resized.widthMm, .001f)
        assertEquals(300f, resized.heightMm, .001f)
        val byHeight = resizedPageDimension(page, 300f, width = false, keepRatio = true)!!
        assertEquals(resized, byHeight)
        assertEquals(200f, resizedPageDimension(page, 150f, true, false)!!.heightMm, .001f)
        for (value in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY, 2101f, 2000f)) {
            assertNull(resizedPageDimension(page, value, true, true))
        }
    }

    @Test fun newPresetsPersistWithTheirPhysicalDimensionsAndOrientation() {
        for ((name, dimensions) in listOf("A6" to (105f to 148f), "A7" to (74f to 105f), "Legal" to (215.9f to 355.6f))) {
            val page = PAGE_SIZE_PRESETS.single { it.first == name }.second
            assertEquals(dimensions.first, page.widthMm, .001f)
            assertEquals(dimensions.second, page.heightMm, .001f)
            val document = NoteDocument(pageSize = page.landscape())
            val bytes = ByteArrayOutputStream().also { NoteCodec.write(document, it) }.toByteArray()
            assertEquals(document, NoteCodec.read(bytes.inputStream()))
        }
    }

    @Test fun seventyTwoPointStarRetainsOutlineAndDefinitionAfterReload() {
        val spec = ShapeSpec(ShapeKind.STAR, listOf(InkPoint(.2f, .2f), InkPoint(.8f, .8f)), corners = 72)
        val outline = spec.outline(4f)
        assertEquals(145, outline.size)
        assertEquals(outline.first(), outline.last())
        val document = NoteDocument().add(Ink(outline, 0xFF123456.toInt(), 4f, InkTool.SHAPE, spec))
        val bytes = ByteArrayOutputStream().also { NoteCodec.write(document, it) }.toByteArray()
        assertEquals(document, NoteCodec.read(bytes.inputStream()))
    }
}
