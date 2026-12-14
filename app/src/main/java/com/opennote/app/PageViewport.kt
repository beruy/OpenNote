package com.opennote.app

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import kotlin.math.max
import kotlin.math.min

/** All ink uses this fixed page coordinate system, independent of screen orientation. */
const val PAGE_WIDTH = 1000f
const val PAGE_HEIGHT = 1414f
internal const val MIN_PAGE_ZOOM = .5f
internal const val MAX_PAGE_ZOOM = 6f

/** A visible editor sheet, measured in the same root coordinates as a dragged library item. */
data class CanvasDropArea(val origin: Offset, val visible: Rect, val viewport: PageViewport) {
    fun normalizedAt(position: Offset): InkPoint? {
        if (!visible.contains(position)) return null
        val local = position - origin
        val at = InkPoint(local.x, local.y)
        return if (viewport.contains(at)) viewport.normalized(at) else null
    }
}

data class PageViewport(
    val width: Float,
    val height: Float,
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val pageSize: PageSize = PageSize(),
    /** Continuous sheets already have their own page separation and fill their measured area. */
    val edgeToEdge: Boolean = false,
    /** The editor page starts just below the toolbar instead of floating in the middle of a tall screen. */
    val alignTop: Boolean = false
) {
    val fitScale: Float get() = min(width.coerceAtLeast(1f) / pageSize.width, height.coerceAtLeast(1f) / pageSize.height) * if (edgeToEdge) 1f else 0.96f
    val scale: Float get() = fitScale * zoom
    val left: Float get() = (width - pageSize.width * scale) / 2 + panX
    val top: Float get() = restTop + panY

    private val centeredTop: Float get() = (height - pageSize.height * scale) / 2

    /** Page top at zero pan: centred, or a small margin below the top edge when [alignTop] is set. */
    internal val restTop: Float get() =
        if (alignTop && !edgeToEdge) min(width, height).coerceAtLeast(0f) * 0.02f else centeredTop

    fun toPage(screen: InkPoint) = InkPoint((screen.x - left) / scale, (screen.y - top) / scale)
    fun toScreen(page: InkPoint) = InkPoint(left + page.x * scale, top + page.y * scale)
    fun contains(screen: InkPoint): Boolean = toPage(screen).let { it.x in 0f..pageSize.width && it.y in 0f..pageSize.height }
    fun normalized(screen: InkPoint): InkPoint = toPage(screen).let {
        InkPoint((it.x / pageSize.width).coerceIn(0f, 1f), (it.y / pageSize.height).coerceIn(0f, 1f))
    }

    fun resized(newWidth: Float, newHeight: Float): PageViewport {
        if (newWidth <= 0f || newHeight <= 0f) return this
        if (width <= 0f || height <= 0f) return copy(width = newWidth, height = newHeight)
        if (newWidth == width && newHeight == height) return this
        val focus = toPage(InkPoint(width / 2, height / 2))
        val next = copy(width = newWidth, height = newHeight)
        return next.withPan((pageSize.width / 2 - focus.x) * next.scale,
            next.height / 2 - focus.y * next.scale - next.restTop)
    }

    private fun withPan(x: Float, y: Float): PageViewport {
        val limitX = max(0f, (pageSize.width * scale - width) / 2 + width * 0.1f)
        val limitY = max(0f, (pageSize.height * scale - height) / 2 + height * 0.1f)
        // Bound the page top around the centred position, always allowing the resting top-aligned position.
        val lowestTop = min(centeredTop - limitY, restTop)
        val highestTop = max(centeredTop + limitY, restTop)
        return copy(panX = x.coerceIn(-limitX, limitX), panY = (restTop + y).coerceIn(lowestTop, highestTop) - restTop)
    }

    fun transform(previousCenter: InkPoint, center: InkPoint, zoomFactor: Float): PageViewport {
        if (!zoomFactor.isFinite() || zoomFactor <= 0f) return this
        val anchor = toPage(previousCenter)
        val next = copy(zoom = (zoom * zoomFactor).coerceIn(MIN_PAGE_ZOOM, MAX_PAGE_ZOOM))
        // Keep the page point under the fingers fixed while zooming and translating.
        val x = center.x - anchor.x * next.scale - (width - pageSize.width * next.scale) / 2
        val y = center.y - anchor.y * next.scale - next.restTop
        return next.withPan(x, y)
    }

    fun zoomTo(level: Float, visible: Rect = Rect(0f, 0f, width, height)): PageViewport {
        val center = InkPoint(visible.center.x, visible.center.y)
        return transform(center, center, level / zoom)
    }

    fun fitContent(bounds: SelectionBounds, visible: Rect = Rect(0f, 0f, width, height)): PageViewport {
        val contentWidth = (bounds.maxX - bounds.minX) * pageSize.width
        val contentHeight = (bounds.maxY - bounds.minY) * pageSize.height
        val level = min(visible.width * .9f / contentWidth.coerceAtLeast(1f),
            visible.height * .9f / contentHeight.coerceAtLeast(1f)) / fitScale
        val next = copy(zoom = level.coerceIn(MIN_PAGE_ZOOM, MAX_PAGE_ZOOM), panX = 0f, panY = 0f)
        val target = next.toScreen(InkPoint((bounds.minX + bounds.maxX) * pageSize.width / 2,
            (bounds.minY + bounds.maxY) * pageSize.height / 2))
        return next.withPan(visible.center.x - target.x, visible.center.y - target.y)
    }
}
