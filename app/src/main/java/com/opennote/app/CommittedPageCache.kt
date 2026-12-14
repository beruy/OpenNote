package com.opennote.app

import androidx.core.graphics.createBitmap
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/** Immutable committed content only; selection and live ink never enter this key. */
data class CommittedPageKey(val strokes: List<Ink>, val template: PageTemplate,
    val paper: PaperStyle, val view: PageViewport, val width: Int, val height: Int) {
    fun matches(other: CommittedPageKey): Boolean = strokes === other.strokes &&
        template == other.template && paper == other.paper && view == other.view &&
        width == other.width && height == other.height

    fun canAppend(other: CommittedPageKey): Boolean = matches(other.copy(strokes = strokes)) &&
        other.strokes.size > strokes.size && strokes.indices.all { strokes[it] === other.strokes[it] } &&
        other.strokes.drop(strokes.size).all { it.tool == InkTool.PEN || it.tool == InkTool.HIGHLIGHTER }
}

fun DrawScope.drawCommittedPage(page: NoteDocument, view: PageViewport, skipBackground: Boolean = false, transparentPaper: Boolean = false) {
    if (!transparentPaper) drawRect(Color(page.paperStyle.color), Offset(view.left, view.top),
        Size(view.pageSize.width * view.scale, view.pageSize.height * view.scale))
    clipRect(view.left, view.top, view.left + view.pageSize.width * view.scale,
        view.top + view.pageSize.height * view.scale) {
        drawPageTemplate(page.template, view, page.paperStyle)
        val background = page.strokes.firstOrNull().takeIf { skipBackground }
        page.shownStrokes().forEach { if (it !== background) drawPageInk(it, view) }
    }
}

/** One screen-resolution bitmap per visible page, with a bounded allocation and full-draw fallback. */
class CommittedPageCache {
    private var key: CommittedPageKey? = null
    var image: ImageBitmap? = null
        private set
    var builds = 0
        private set

    fun obtain(page: NoteDocument, view: PageViewport, width: Int, height: Int,
        density: Density, direction: LayoutDirection): ImageBitmap? {
        if (width <= 0 || height <= 0 || width.toLong() * height > 8_000_000L) return null
        val next = CommittedPageKey(page.strokes, page.template, page.paperStyle, view, width, height)
        if (key?.matches(next) == true) return image
        val previous = image
        val previousKey = key
        val append = previous != null && previousKey?.canAppend(next) == true
        val result = runCatching {
            val bitmap = createBitmap(width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
            CanvasDrawScope().draw(density, direction, Canvas(bitmap), Size(width.toFloat(), height.toFloat())) {
                if (append) {
                    // Copy the stable raster once; do not mutate a bitmap still used by the GPU
                    // while a previous frame is displayed. Only newly committed ink is rasterized.
                    drawImage(requireNotNull(previous))
                    clipRect(view.left, view.top, view.left + view.pageSize.width * view.scale,
                        view.top + view.pageSize.height * view.scale) {
                        val hidden = hiddenByFoldedStickies(page.strokes)
                        for (index in requireNotNull(previousKey).strokes.size until page.strokes.size)
                            if (index !in hidden) drawPageInk(page.strokes[index], view)
                    }
                } else drawCommittedPage(page, view)
            }
            bitmap
        }.getOrNull() ?: return null
        // Do not recycle: an earlier display list may still reference it.
        image = result; key = next; builds++
        return result
    }
}
