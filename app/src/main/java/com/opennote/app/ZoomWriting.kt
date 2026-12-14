package com.opennote.app

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

fun fitWritingWindow(window: SelectionBounds, page: PageSize, width: Float, height: Float): SelectionBounds {
    val w = (window.maxX - window.minX).coerceIn(0.15f, 0.8f)
    val h = (w * page.width * height / width.coerceAtLeast(1f) / page.height).coerceIn(0.01f, 0.95f)
    val left = window.minX.coerceIn(0f, 1f - w); val top = window.minY.coerceIn(0f, 1f - h)
    return SelectionBounds(left, top, left + w, top + h)
}

fun writingViewport(window: SelectionBounds, page: PageSize, width: Float, height: Float): PageViewport {
    val base = PageViewport(width, height, pageSize = page)
    val scale = width.coerceAtLeast(1f) / ((window.maxX - window.minX) * page.width).coerceAtLeast(1f)
    return base.copy(zoom = scale / base.fitScale,
        panX = -window.minX * page.width * scale - (width - page.width * scale) / 2,
        panY = -window.minY * page.height * scale - (height - page.height * scale) / 2)
}

fun moveWritingWindow(window: SelectionBounds, dx: Float, dy: Float): SelectionBounds {
    val (x, y) = window.clampTranslation(dx, dy)
    return window.translated(x, y)
}

/** A second writing viewport edits the same page through the normal ViewModel change path. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun ZoomWritingPanel(notes: NoteViewModel, tool: EditorTool) {
    val page = notes.document
    val width = if (tool == EditorTool.HIGHLIGHTER) notes.highlighterWidthSetting else notes.penWidth
    val color = if (tool == EditorTool.HIGHLIGHTER) page.highlighterColor else notes.penColor
    val window = notes.writingWindow
    val cache = remember { CommittedPageCache() }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }
    var active by remember { mutableStateOf<Ink?>(null) }
    val view = writingViewport(window, page.pageSize, canvasSize.width.toFloat(), canvasSize.height.toFloat())
    val owner = LocalView.current
    val accent = MaterialTheme.colorScheme.primary
    LaunchedEffect(page.pageSize, canvasSize) { notes.fitWritingArea(canvasSize.width.toFloat(), canvasSize.height.toFloat()) }
    Surface(tonalElevation = 4.dp) {
        Column {
            Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Zoom writing", Modifier.padding(horizontal = 12.dp).weight(1f), style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = { notes.moveWritingArea(0f, -(window.maxY - window.minY) * 0.8f) }) { Text("Previous line") }
                TextButton(onClick = { notes.moveWritingArea(0f, (window.maxY - window.minY) * 0.8f) }) { Text("Next line") }
                IconButton(onClick = { notes.moveWritingArea(-(window.maxX - window.minX) * 0.8f, 0f) }) { AppGlyph(AppIcon.BACK, description = "Previous writing area") }
                IconButton(onClick = { notes.moveWritingArea((window.maxX - window.minX) * 0.8f, 0f) }) { AppGlyph(AppIcon.NEXT, description = "Next writing area") }
                IconButton(onClick = notes::toggleZoomWriting) { AppGlyph(AppIcon.CLOSE, description = "Close zoom writing") }
            }
            if (tool != EditorTool.PEN && tool != EditorTool.HIGHLIGHTER) Text("Choose Pen or Highlighter to write here.", Modifier.padding(8.dp))
            Canvas(Modifier.fillMaxWidth().height(180.dp).testTag("zoom writing canvas").onSizeChanged {
                canvasSize = it; notes.fitWritingArea(it.width.toFloat(), it.height.toFloat())
            }.motionEventSpy { requestImmediateStylusInput(it, owner, notes.lowLatencyInk, tool) }
                .pointerInput(tool, window, canvasSize, page.pageSize, notes.stylusOnly, notes.penStyle, width,
                    color, notes.stabilization, notes.penLineStyle, notes.straightHighlighter, notes.highlighterSquareTip) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (tool !in setOf(EditorTool.PEN, EditorTool.HIGHLIGHTER) || notes.stylusOnly && down.type != PointerType.Stylus) return@awaitEachGesture
                        val original = notes.document; val bookId = notes.library.selectedId; val pageIndex = notes.notebook.current
                        val pen = tool == EditorTool.PEN
                        val style = if (pen) notes.penStyle else PenStyle.NATURAL
                        val usesPressure = pen && style.usesPressure && down.type == PointerType.Stylus
                        val sensitivity = notes.pressureSensitivity
                        var pressure = if (usesPressure) adjustPressure(down.pressure, sensitivity) else 1f
                        var holdAnchor = down.position
                        var holdDeadline: Long? = SystemClock.uptimeMillis() + HOLD_TO_SHAPE_MS
                        var completed = false
                        fun point(x: Float, y: Float, p: Float) = view.normalized(InkPoint(x, y)).copy(pressure = p)
                        active = Ink(listOf(point(down.position.x, down.position.y, pressure)),
                            color,
                            if (pen) width * 2 * style.widthScale else highlighterWidth(width),
                            if (pen) InkTool.PEN else InkTool.HIGHLIGHTER, penStyle = style,
                            lineStyle = if (tool == EditorTool.PEN) notes.penLineStyle else ShapeLineStyle.SOLID,
                            highlighterSquareTip = tool == EditorTool.HIGHLIGHTER && notes.highlighterSquareTip)
                        down.consume()
                        try {
                            while (true) {
                                val canHold = if (pen) notes.holdToShape
                                    else notes.holdHighlighter && !notes.straightHighlighter
                                val wait = holdDeadline?.takeIf {
                                    canHold && !completed && (active?.points?.size ?: 0) >= 4
                                }?.minus(SystemClock.uptimeMillis())
                                val event = when {
                                    wait == null -> awaitPointerEvent()
                                    wait <= 0 -> null
                                    else -> withTimeoutOrNull(wait) { awaitPointerEvent() }
                                }
                                if (event == null) {
                                    holdDeadline = null
                                    val shape = active?.let {
                                        if (tool == EditorTool.HIGHLIGHTER) completeHighlighterShape(it, original.pageSize, notes.snapOptions)
                                        else completePenShape(it, original.pageSize, notes.snapOptions, held = true)
                                    }
                                    if (shape != null) {
                                        active = shape
                                        completed = true
                                    }
                                    continue
                                }
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (change.isConsumed) break
                                if ((change.position - holdAnchor).getDistance() > HOLD_SLOP_DP * density ||
                                    holdDeadline == null && change.position != change.previousPosition) {
                                    holdAnchor = change.position
                                    holdDeadline = SystemClock.uptimeMillis() + HOLD_TO_SHAPE_MS
                                }
                                val raw = if (usesPressure) adjustPressure(change.pressure, sensitivity) else 1f
                                val nextPressure = if (change.pressed) pressure + (raw - pressure) * 0.5f else pressure
                                val samples = change.historical.mapIndexed { index, h ->
                                    point(h.position.x, h.position.y, pressure + (nextPressure - pressure) * (index + 1) / (change.historical.size + 1))
                                } + point(change.position.x, change.position.y, nextPressure)
                                if (!completed) active = active?.let { it.copy(points = if (tool == EditorTool.HIGHLIGHTER && notes.straightHighlighter)
                                    listOf(it.points.first(), samples.last()) else it.points + samples) }
                                pressure = nextPressure; change.consume()
                                if (!change.pressed) {
                                    if (notes.library.selectedId == bookId && notes.notebook.current == pageIndex) active?.let { stroke ->
                                        val freehand = stroke.tool == InkTool.PEN && stroke.shape == null && !completed
                                        val erased = freehand && !stroke.penStyle.isBrush && notes.scribbleToErase && isScribble(stroke.points, original.pageSize) &&
                                            notes.scratchOut(stroke.points, stroke.width / 2)
                                        if (!erased) {
                                            val ink = if (freehand) stroke.copy(points = stabilizeStroke(stroke.points, notes.stabilization)) else stroke
                                            val recognized = if (freehand && notes.autoShapes)
                                                completePenShape(ink, original.pageSize, notes.snapOptions, held = false) else null
                                            val result = recognized ?: ink
                                            notes.add(result)
                                            val index = notes.document.strokes.lastIndex
                                            notes.onPenStroke(index)
                                            if (result.shape != null && notes.autoEditPenShape) notes.select(setOf(index))
                                        }
                                    }
                                    break
                                }
                            }
                        } finally { active = null }
                    }
                }) {
                drawRect(Color.White)
                val bitmap = cache.obtain(page, view, size.width.toInt(), size.height.toInt(), this, layoutDirection)
                if (bitmap != null) drawImage(bitmap) else drawCommittedPage(page, view)
                active?.let {
                    val preview = if (it.tool == InkTool.PEN && it.shape == null) it.copy(points = stabilizeStroke(it.points, notes.stabilization)) else it
                    drawPageInk(preview, view)
                    drawInkMeasurements(preview, view)
                }
                drawRect(accent, size = Size(size.width, 1.dp.toPx()))
            }
        }
    }
}
