package com.opennote.app

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.createBitmap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private const val TILE_EDGE = 512
private const val MAX_VISIBLE_TILES = 36
internal data class RenderedPageTile(val offset: IntOffset, val image: ImageBitmap)

/** Raster tiles are tied to page coordinates, so a scroll can reuse the pixels that stay visible. */
internal class VisiblePageCache {
    private var key: CommittedPageKey? = null
    private val images = LinkedHashMap<IntOffset, ImageBitmap>(MAX_VISIBLE_TILES, .75f, true)

    fun obtain(page: NoteDocument, view: PageViewport, visible: Rect,
        density: Density, direction: LayoutDirection): List<RenderedPageTile>? {
        val width = view.width.roundToInt()
        val height = view.height.roundToInt()
        if (width <= 0 || height <= 0 || visible.width <= 0f || visible.height <= 0f) return null
        val next = CommittedPageKey(page.strokes, page.template, page.paperStyle, view, width, height)
        if (key?.matches(next) != true) {
            images.clear()
            key = next
        }
        val left = floor(visible.left / TILE_EDGE).toInt().coerceAtLeast(0)
        val top = floor(visible.top / TILE_EDGE).toInt().coerceAtLeast(0)
        val right = ceil(visible.right / TILE_EDGE).toInt()
        val bottom = ceil(visible.bottom / TILE_EDGE).toInt()
        if ((right - left) * (bottom - top) > MAX_VISIBLE_TILES) return null
        val result = ArrayList<RenderedPageTile>((right - left) * (bottom - top))
        for (row in top until bottom) for (column in left until right) {
            val offset = IntOffset(column * TILE_EDGE, row * TILE_EDGE)
            val tileWidth = minOf(TILE_EDGE, width - offset.x)
            val tileHeight = minOf(TILE_EDGE, height - offset.y)
            if (tileWidth <= 0 || tileHeight <= 0) continue
            val image = images[offset] ?: runCatching {
                val nextImage = createBitmap(tileWidth, tileHeight, Bitmap.Config.ARGB_8888).asImageBitmap()
                CanvasDrawScope().draw(density, direction, Canvas(nextImage), Size(tileWidth.toFloat(), tileHeight.toFloat())) {
                    // Use tile-local coordinates so translucent ink also gets tile-local layer bounds.
                    drawCommittedPage(page, view.copy(panX = view.panX - offset.x, panY = view.panY - offset.y))
                }
                nextImage
            }.getOrNull()?.also {
                if (images.size >= MAX_VISIBLE_TILES) images.remove(images.keys.first())
                images[offset] = it
            } ?: return null
            result += RenderedPageTile(offset, image)
        }
        return result
    }
}
