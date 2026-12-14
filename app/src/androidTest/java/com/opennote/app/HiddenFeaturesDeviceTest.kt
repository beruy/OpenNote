package com.opennote.app

import android.graphics.BitmapFactory
import android.graphics.Color
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class HiddenFeaturesDeviceTest {
    @Test fun lassoScreenshotKeepsTransparentBackgroundAndFullResolutionFile() {
        val size = PageSize(1000f, 1000f)
        val shape = ShapeSpec(ShapeKind.RECTANGLE, listOf(InkPoint(.3f, .3f), InkPoint(.7f, .7f)))
        val ink = Ink(shape.outline(3f, size), Color.RED, 3f, InkTool.FILLED_SHAPE, shape, fillColor = Color.RED)
        val page = NoteDocument(strokes = listOf(ink), pageSize = size,
            paperStyle = PaperStyle(color = Color.CYAN))
        val region = ScreenshotRegion.create(objectPoints(.1f, .1f, .9f, .9f), size, 1f)
        fun screenshot(background: Boolean) {
            val output = ByteArrayOutputStream()
            val preview = NoteFiles.screenshot(page, region, background, output)
            val bytes = output.toByteArray()
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            try {
                assertEquals(region.width, decoded.width)
                assertEquals(region.height, decoded.height)
                assertTrue(preview.width <= 900 && preview.height <= 900)
                assertEquals(Color.RED, decoded.getPixel(decoded.width / 2, decoded.height / 2))
                if (background) assertEquals(Color.CYAN, decoded.getPixel(10, 10))
                else assertEquals(0, Color.alpha(decoded.getPixel(10, 10)))
            } finally { preview.recycle(); decoded.recycle() }
        }
        screenshot(false)
        screenshot(true)
    }
}
