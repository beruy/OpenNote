package com.opennote.app

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

internal data class ContinuousSheet(val page: Int, val x: Float, val y: Float, val width: Float, val height: Float)
internal data class ContinuousSpread(val width: Float, val height: Float, val sheets: List<ContinuousSheet>)

/** Physical screen pixels before zoom. The between-spread gap stays fixed when pages grow. */
internal class ContinuousLayout(
    pages: List<PageSize>, val viewport: IntSize, val horizontal: Boolean, twoPages: Boolean,
    val gap: Int, val endPadding: Int
) {
    private val slots = if (twoPages) 2 else 1
    val mainViewport = if (horizontal) viewport.width else viewport.height
    val crossViewport = if (horizontal) viewport.height else viewport.width
    val spreads = pageSpreads(pages.size, twoPages).map { indices ->
        val tallest = indices.maxOf { pages[it].height / pages[it].width }
        val availableWidth = (viewport.width - gap * (slots - 1) - if (horizontal) 2 * gap else 0).coerceAtLeast(1)
        val fitWidth = availableWidth.toFloat() / slots
        val width = if (horizontal) minOf(fitWidth, (viewport.height - gap).coerceAtLeast(1) / tallest)
            else minOf(fitWidth, 30_000f / MAX_PAGE_ZOOM / tallest)
        val spreadWidth = width * slots + gap * (slots - 1)
        val spreadHeight = width * tallest
        val cellWidth = if (horizontal) viewport.width.toFloat() else spreadWidth
        val cellHeight = if (horizontal) viewport.height.toFloat() else spreadHeight
        val sheets = indices.mapIndexed { slot, index ->
            val height = width * pages[index].height / pages[index].width
            ContinuousSheet(index, (cellWidth - spreadWidth) / 2 + slot * (width + gap),
                if (horizontal) (cellHeight - height) / 2 else 0f, width, height)
        }
        ContinuousSpread(cellWidth, cellHeight, sheets)
    }
    val crossExtent: Float = spreads.maxOfOrNull { if (horizontal) it.height else it.width } ?: 0f
    private val pageGroups = IntArray(pages.size).also { mapping ->
        spreads.forEachIndexed { group, spread -> spread.sheets.forEach { mapping[it.page] = group } }
    }
    fun groupFor(page: Int): Int = pageGroups[page]
    fun sheetFor(page: Int): ContinuousSheet = spreads[groupFor(page)].sheets.first { it.page == page }
    fun mainSize(group: Int, zoom: Float): Int = (zoom * spreads[group].let {
        if (horizontal) it.width else it.height
    }).roundToInt().coerceAtLeast(1)

    fun axis(zoom: Float): ContinuousAxis {
        val starts = IntArray(spreads.size)
        for (i in 1 until starts.size) starts[i] = starts[i - 1] + mainSize(i - 1, zoom) + gap
        val total = starts.last() + mainSize(starts.lastIndex, zoom) + endPadding
        return ContinuousAxis(starts, (total - mainViewport).coerceAtLeast(0))
    }

    fun crossPan(pan: Float, zoom: Float): Float {
        val limit = ((crossExtent * zoom - crossViewport) / 2).coerceAtLeast(0f)
        return pan.coerceIn(-limit, limit)
    }
    fun crossOrigin(group: Int, zoom: Float, pan: Float): Float {
        val cross = if (horizontal) spreads[group].height else spreads[group].width
        return (crossViewport - cross * zoom) / 2 + crossPan(pan, zoom)
    }

    fun focalScroll(old: ContinuousAxis, next: ContinuousAxis, oldZoom: Float, newZoom: Float,
        scroll: Float, previousFocus: Float, focus: Float): Float {
        val position = scroll + previousFocus
        val i = old.itemAt(position)
        val size = mainSize(i, oldZoom)
        val relative = position - old.starts[i]
        // A gap is measured in screen pixels. Do not stretch it as if it were paper.
        val offset = if (relative > size) mainSize(i, newZoom) + relative - size
            else relative / size * mainSize(i, newZoom)
        return (next.starts[i] + offset - focus).coerceIn(0f, next.maxScroll.toFloat())
    }

    fun sheetBounds(page: Int, zoom: Float, pan: Float, scroll: Float): Pair<IntOffset, IntSize> {
        val group = groupFor(page)
        val sheet = sheetFor(page)
        val main = axis(zoom).starts[group] - scroll
        val cross = crossOrigin(group, zoom, pan)
        val origin = if (horizontal) Offset(main, cross) else Offset(cross, main)
        return IntOffset((origin.x + sheet.x * zoom).roundToInt(), (origin.y + sheet.y * zoom).roundToInt()) to
            IntSize((sheet.width * zoom).roundToInt().coerceAtLeast(1), (sheet.height * zoom).roundToInt().coerceAtLeast(1))
    }
}

internal class ContinuousAxis(val starts: IntArray, val maxScroll: Int) {
    fun itemAt(position: Float): Int {
        val match = starts.binarySearch(kotlin.math.floor(position).toInt())
        return (if (match >= 0) match else -match - 2).coerceIn(starts.indices)
    }
    fun scrollPosition(item: Int, offset: Int) = starts[item.coerceIn(starts.indices)] + offset
    fun anchor(scroll: Float): Pair<Int, Int> {
        val position = scroll.roundToInt().coerceIn(0, maxScroll)
        val i = itemAt(position.toFloat())
        // Lazy lists accept an offset within the item, including its following spacing.
        return i to (position - starts[i])
    }
}

internal val LocalContinuousZoom = staticCompositionLocalOf<ContinuousZoomState?> { null }

internal class ContinuousZoomState(private val list: LazyListState, initialZoom: Float) {
    var zoom by mutableFloatStateOf(initialZoom)
        private set
    var pan by mutableFloatStateOf(0f)
        private set
    var origin = Offset.Zero
    var layout: ContinuousLayout? = null
    var locked = false
    private var pending: Float? = null
    private var lastLayoutInfo = list.layoutInfo

    fun stopFling() {
        if (!list.isScrollInProgress) return
        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
    }

    fun panAcross(delta: Float) {
        layout?.let { pan = it.crossPan(pan + delta, zoom) }
    }

    private fun currentScroll(axis: ContinuousAxis): Float {
        if (lastLayoutInfo !== list.layoutInfo) {
            pending = null
            lastLayoutInfo = list.layoutInfo
        }
        return pending ?: axis.scrollPosition(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset).toFloat()
    }

    fun transform(previous: Offset, focus: Offset, factor: Float) {
        val layout = layout ?: return
        if (!factor.isFinite() || factor <= 0f) return
        val next = if (locked) zoom else (zoom * factor).coerceIn(MIN_PAGE_ZOOM, MAX_PAGE_ZOOM)
        val oldAxis = layout.axis(zoom)
        val scroll = currentScroll(oldAxis)
        val oldMain = if (layout.horizontal) previous.x else previous.y
        val newMain = if (layout.horizontal) focus.x else focus.y
        val oldCross = if (layout.horizontal) previous.y else previous.x
        val newCross = if (layout.horizontal) focus.y else focus.x
        val crossCentre = layout.crossViewport / 2f
        val nextPan = newCross - crossCentre - (oldCross - crossCentre - pan) * next / zoom
        pan = layout.crossPan(nextPan, next)
        val nextAxis = if (next == zoom) oldAxis else layout.axis(next)
        val target = layout.focalScroll(oldAxis, nextAxis, zoom, next, scroll, oldMain, newMain)
        val relayout = next != zoom || (target - scroll).let { kotlin.math.abs(it) >= .5f }
        zoom = next
        if (relayout) applyScroll(nextAxis, target)
    }

    private fun applyScroll(axis: ContinuousAxis, target: Float) {
        val (index, offset) = axis.anchor(target)
        pending = target
        lastLayoutInfo = list.layoutInfo
        list.requestScrollToItem(index, offset)
    }

    fun showPage(page: Int, resetTo: Float? = null, content: SelectionBounds? = null, level: Float? = null) {
        val layout = layout ?: return
        val sheet = layout.sheetFor(page)
        val group = layout.groupFor(page)
        if (resetTo != null) {
            zoom = resetTo
            pan = 0f
        }
        if (content != null && !locked) {
            val width = (content.maxX - content.minX).coerceAtLeast(.001f) * sheet.width
            val height = (content.maxY - content.minY).coerceAtLeast(.001f) * sheet.height
            zoom = minOf(layout.viewport.width * .9f / width, layout.viewport.height * .9f / height)
                .coerceIn(MIN_PAGE_ZOOM, MAX_PAGE_ZOOM)
        } else if (level != null && !locked) {
            val (origin, size) = layout.sheetBounds(page, zoom, pan, currentScroll(layout.axis(zoom)))
            val visible = Rect(origin.x.toFloat(), origin.y.toFloat(), (origin.x + size.width).toFloat(),
                (origin.y + size.height).toFloat()).intersect(Rect(0f, 0f, layout.viewport.width.toFloat(), layout.viewport.height.toFloat()))
            val centre = if (visible.width > 0f && visible.height > 0f) visible.center
                else Offset(layout.viewport.width / 2f, layout.viewport.height / 2f)
            transform(centre, centre, level / zoom)
            return
        }
        val axis = layout.axis(zoom)
        var target = axis.starts[group].toFloat()
        if (content != null) {
            val x = (sheet.x + sheet.width * (content.minX + content.maxX) / 2) * zoom
            val y = (sheet.y + sheet.height * (content.minY + content.maxY) / 2) * zoom
            target += (if (layout.horizontal) x else y) - layout.mainViewport / 2f
            val cross = if (layout.horizontal) y else x
            pan = layout.crossPan(layout.crossViewport / 2f - layout.crossOrigin(group, zoom, 0f) - cross, zoom)
        } else if (layout.horizontal && sheet.x * zoom >= layout.mainViewport) {
            // At high zoom the right-hand page can be entirely beyond the start of its spread.
            target += sheet.x * zoom
        } else if (!layout.horizontal) {
            val left = layout.crossOrigin(group, zoom, pan) + sheet.x * zoom
            if (left >= layout.crossViewport || left + sheet.width * zoom <= 0f)
                pan = layout.crossPan(pan + layout.crossViewport / 2f - left - sheet.width * zoom / 2f, zoom)
        }
        applyScroll(axis, target.coerceIn(0f, axis.maxScroll.toFloat()))
    }
}
