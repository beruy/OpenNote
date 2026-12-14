package com.opennote.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged

/** Each visible sheet is a real editor, backed by that page's document and history. */
@Composable
fun ContinuousPages(notes: NoteViewModel,modifier: Modifier = Modifier,
    readOnly: Boolean = false, onZoomChange: (Float) -> Unit = {},
    canvas: @Composable (Int,Modifier) -> Unit) {
    key(notes.library.selectedId, notes.horizontalPages, notes.twoPageLayout) {
        ContinuousPageSheets(notes.notebook, notes.viewResetVersion, notes.stylusOnly, notes.recordingAudio,
            notes.library.selectedId, notes::activateCanvasPage, notes::appendPageAfterPull, modifier,
            notes.horizontalPages, notes.twoPageLayout, notes.movingSelection, { notes.movePointer },
            jumpVersion = notes.continuousPageJump, lockedLevel = notes.lockedZoomLevel,
            zoomRequest = notes.zoomRequest, onZoomHandled = notes::finishZoomRequest, onZoomChange = onZoomChange,
            oneFingerPan = notes.stylusOnly || readOnly, palmRejection = notes.palmRejection,
            scrollHint = !notes.stylusOnly && !notes.scrollHintDismissed, onDismissScrollHint = notes::dismissScrollHint,
            reservedTouch = { point ->
                notes.sheetAt(point)?.let { (page, area) ->
                    val at = point - area.origin
                    page == notes.notebook.current && notes.drawingInstruments.any {
                        it.contains(area.viewport.toPage(InkPoint(at.x, at.y)), area.viewport.pageSize)
                    }
                } == true
            }, canvas = canvas)
    }
}

/** Shared scrolling surface; callbacks keep notebook mutations in the view model. */
@Composable
internal fun ContinuousPageSheets(notebook: Notebook, viewResetVersion: Int, stylusOnly: Boolean,
    recordingAudio: Boolean, bookId: String?, onActivate: (Int) -> Unit,
    onAppend: (String?, Int) -> Unit, modifier: Modifier = Modifier,
    horizontal: Boolean = false, twoPages: Boolean = false,
    /** A selection is being dragged: the list scrolls when [movePointer] (root coordinates) nears its edges. */
    moving: Boolean = false, movePointer: () -> Offset? = { null },
    jumpVersion: Int = 0, lockedLevel: Float? = null, zoomRequest: NoteViewModel.PageZoomRequest? = null,
    onZoomHandled: (NoteViewModel.PageZoomRequest) -> Unit = {}, onZoomChange: (Float) -> Unit = {},
    oneFingerPan: Boolean = stylusOnly, palmRejection: Boolean = true, reservedTouch: (Offset) -> Boolean = { false },
    /** The one-finger scrolling tip above the pages, and what its close button does. */
    scrollHint: Boolean = !stylusOnly, onDismissScrollHint: () -> Unit = {},
    canvas: @Composable (Int, Modifier) -> Unit) {
    val latestActivate by rememberUpdatedState(onActivate)
    val latestAppend by rememberUpdatedState(onAppend)
    val latestBookId by rememberUpdatedState(bookId)
    val latestPageCount by rememberUpdatedState(notebook.pages.size)
    val latestRecording by rememberUpdatedState(recordingAudio)
    val latestMoving by rememberUpdatedState(moving)
    val latestPointer by rememberUpdatedState(movePointer)
    val latestZoomCallback by rememberUpdatedState(onZoomChange)
    val latestOneFinger by rememberUpdatedState(oneFingerPan)
    val latestPalmRejection by rememberUpdatedState(palmRejection)
    val latestReservedTouch by rememberUpdatedState(reservedTouch)
    var listBounds by remember { mutableStateOf(Rect.Zero) }
    val groupSize = if (twoPages) 2 else 1
    val state = rememberLazyListState(initialFirstVisibleItemIndex = notebook.current / groupSize)
    val controller = remember(state) { ContinuousZoomState(state, lockedLevel ?: 1f) }
    LaunchedEffect(controller) { snapshotFlow { controller.zoom }.collect { latestZoomCallback(it) } }
    LaunchedEffect(state) {
        // The page in the middle of the view is the current one, so pasted and inserted content lands in view.
        snapshotFlow { centreItemIndex(state) }.distinctUntilChanged().collect { index ->
            if (state.isScrollInProgress && !latestRecording && !latestMoving) latestActivate(index * groupSize)
        }
    }
    val edge = with(LocalDensity.current) { 56.dp.toPx() }
    val maxStep = with(LocalDensity.current) { 22.dp.toPx() }
    LaunchedEffect(moving, horizontal) {
        if (!moving) return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            val p = latestPointer() ?: continue
            val b = listBounds
            val step = if (horizontal) edgeScrollSpeed(p.x, b.left, b.right, edge, maxStep)
                else edgeScrollSpeed(p.y, b.top, b.bottom, edge, maxStep)
            if (step != 0f) state.scrollBy(step)
        }
    }
    val threshold = with(LocalDensity.current) { 88.dp.toPx() }
    val pull = remember(threshold) { PullToAddPage(threshold) }
    var progress by remember { mutableFloatStateOf(0f) }
    val connection = remember(state, pull) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val delta = if (horizontal) available.x else available.y
                if (source != NestedScrollSource.UserInput || delta <= 0f || pull.distance == 0f) return Offset.Zero
                val consumed = pull.scroll(delta, !state.canScrollForward)
                progress = pull.progress
                return if (horizontal) Offset(consumed, 0f) else Offset(0f, consumed)
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                val used = pull.scroll(if (horizontal) available.x else available.y, !state.canScrollForward)
                progress = pull.progress
                return if (horizontal) Offset(used, 0f) else Offset(0f, used)
            }
        }
    }
    Column(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (scrollHint) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Turn on S Pen only (⋯ menu) to scroll with one finger. Pinch to zoom pages.",
                Modifier.weight(1f).padding(start = 16.dp, top = 6.dp, bottom = 6.dp), style = MaterialTheme.typography.bodySmall)
            IconButton(onClick = onDismissScrollHint) { AppGlyph(AppIcon.CLOSE, description = "Hide this tip") }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
            val endPadding = with(LocalDensity.current) { 72.dp.roundToPx() }
            val sizes = remember(notebook.pages) { notebook.pages.map { it.pageSize } }
            val geometry = remember(sizes, constraints.maxWidth, constraints.maxHeight, horizontal, twoPages, gap, endPadding) {
                ContinuousLayout(sizes, IntSize(constraints.maxWidth, constraints.maxHeight), horizontal, twoPages, gap, endPadding)
            }
            SideEffect {
                controller.layout = geometry
                controller.locked = lockedLevel != null
            }
            // Decode PDF page images of the sheets around the visible one before they scroll or jump into view.
            LaunchedEffect(geometry, notebook.pages) {
                snapshotFlow { centreItemIndex(state) }.collect { group ->
                    val reach = if (imageCacheHasRoomForNeighbours()) 1 else 0
                    for (near in listOf(group) + (1..reach).flatMap { listOf(group + it, group - it) }) {
                        geometry.spreads.getOrNull(near)?.sheets?.forEach { sheet ->
                            notebook.pages.getOrNull(sheet.page)?.strokes?.firstOrNull()
                                ?.takeIf { it.isBackground && it.tool == InkTool.IMAGE }?.let { prefetchImageBitmap(it.image) }
                        }
                    }
                }
            }
            LaunchedEffect(viewResetVersion) { controller.showPage(notebook.current, resetTo = lockedLevel ?: 1f) }
            LaunchedEffect(jumpVersion) {
                if (jumpVersion != 0) controller.showPage(notebook.current)
            }
            LaunchedEffect(zoomRequest, geometry) {
                val request = zoomRequest ?: return@LaunchedEffect
                if (request.book == bookId && request.page == notebook.current) {
                    controller.showPage(request.page, content = request.content, level = request.level)
                    onZoomHandled(request)
                }
            }
            val listModifier = Modifier.fillMaxSize().clipToBounds().nestedScroll(connection)
                .testTag("continuous pages")
                .onGloballyPositioned {
                    listBounds = it.boundsInRoot()
                    controller.origin = it.positionInRoot()
                }
                .pointerInput(pull, horizontal) {
                    // The list sees both fingers even when they land on separate pages or in a gap.
                    awaitPointerEventScope {
                        var tracking = false
                        var gestureBookId: String? = null
                        var pageCount = 0
                        var reserved = false
                        var transformed = false
                        var firstAt = Offset.Zero
                        var stylusAt = Long.MIN_VALUE / 2
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val pressed = event.changes.filter { it.pressed }
                                if (event.changes.any { it.type == PointerType.Stylus })
                                    stylusAt = android.os.SystemClock.uptimeMillis()
                                if (!tracking && pressed.isNotEmpty()) {
                                    tracking = true
                                    gestureBookId = latestBookId
                                    pageCount = latestPageCount
                                    firstAt = pressed.first().position
                                    reserved = pressed.first().type != PointerType.Touch ||
                                        latestReservedTouch(controller.origin + firstAt)
                                    transformed = false
                                    pull.begin(pressed.size == 1 && pressed.single().type == PointerType.Touch)
                                }
                                if (pressed.size > 1 || event.changes.any { it.type != PointerType.Touch }) {
                                    pull.cancel(); progress = 0f
                                }
                                val palm = latestPalmRejection &&
                                    android.os.SystemClock.uptimeMillis() - stylusAt < PALM_WINDOW_MS
                                if (!palm && !reserved && !latestMoving && pressed.all { it.type == PointerType.Touch }) {
                                    val pair = pressed.filter { it.previousPressed }
                                    if (pressed.size >= 2 && pair.size < 2) controller.stopFling()
                                    if (pair.size >= 2) {
                                        val a = pair[0]
                                        val b = pair[1]
                                        val before = (a.previousPosition + b.previousPosition) / 2f
                                        val after = (a.position + b.position) / 2f
                                        val oldDistance = (a.previousPosition - b.previousPosition).getDistance()
                                        val distance = (a.position - b.position).getDistance()
                                        val factor = pinchFactor(oldDistance, distance, viewConfiguration.touchSlop * 2f)
                                        val moved = (after - before).getDistance()
                                        val scaling = factor != 1f && (transformed || kotlin.math.abs(distance - oldDistance) >= .5f)
                                        if (event.changes.none { it.pressed != it.previousPressed } &&
                                            (moved >= .5f || scaling)) {
                                            controller.transform(before, after, factor)
                                            transformed = true
                                        }
                                    } else if (pressed.size == 1 && pair.size == 1 && latestOneFinger && !transformed) {
                                        val finger = pair[0]
                                        val delta = finger.position - finger.previousPosition
                                        val drift = finger.position - firstAt
                                        val cross = if (horizontal) delta.y else delta.x
                                        if (kotlin.math.abs(if (horizontal) drift.y else drift.x) > viewConfiguration.touchSlop)
                                            controller.panAcross(cross)
                                    }
                                    if (transformed) event.changes.filter { it.type == PointerType.Touch }.forEach { it.consume() }
                                }
                                if (tracking && pressed.isEmpty()) {
                                    awaitPointerEvent(PointerEventPass.Final)
                                    val add = pull.release()
                                    progress = 0f; tracking = false
                                    if (add && !state.canScrollForward) latestAppend(gestureBookId, pageCount)
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            pull.cancel(); progress = 0f
                            throw cancelled
                        }
                    }
                }
            val sheets: LazyListScope.() -> Unit = {
                items(geometry.spreads.size) { group ->
                    val spread = geometry.spreads[group]
                    Layout(content = {
                        spread.sheets.forEach { sheet ->
                            Box(propagateMinConstraints = true) { canvas(sheet.page, Modifier.fillMaxSize()) }
                        }
                    }) { measurables, _ ->
                        val zoom = controller.zoom
                        val main = geometry.mainSize(group, zoom)
                        val width = if (horizontal) main else geometry.viewport.width
                        val height = if (horizontal) geometry.viewport.height else main
                        val pages = measurables.mapIndexed { i, measurable ->
                            val sheet = spread.sheets[i]
                            measurable.measure(Constraints.fixed((sheet.width * zoom).roundToInt().coerceAtLeast(1),
                                (sheet.height * zoom).roundToInt().coerceAtLeast(1)))
                        }
                        layout(width, height) {
                            val cross = geometry.crossOrigin(group, zoom, controller.pan)
                            pages.forEachIndexed { i, page ->
                                val sheet = spread.sheets[i]
                                page.place((sheet.x * zoom + if (horizontal) 0f else cross).roundToInt(),
                                    (sheet.y * zoom + if (horizontal) cross else 0f).roundToInt())
                            }
                        }
                    }
                }
            }
            CompositionLocalProvider(LocalContinuousZoom provides controller) {
                if (horizontal) LazyRow(state = state, modifier = listModifier,
                    horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(end = 72.dp), content = sheets)
                else LazyColumn(state = state, modifier = listModifier,
                    verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 72.dp), content = sheets)
            }
            if (!state.canScrollForward || progress > 0f) Column(
                Modifier.align(if (horizontal) Alignment.CenterEnd else Alignment.BottomCenter).padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxSize())
                    Text("+", style = MaterialTheme.typography.headlineSmall)
                }
                Text(if (progress >= 1f) "Release to add page" else if (horizontal) "Pull left to add page" else "Pull up to add page",
                    style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** The list item under the middle of the viewport (or the first visible one). */
private fun centreItemIndex(state: androidx.compose.foundation.lazy.LazyListState): Int {
    val info = state.layoutInfo
    val centre = (info.viewportStartOffset + info.viewportEndOffset) / 2
    return info.visibleItemsInfo.firstOrNull { it.offset <= centre && centre < it.offset + it.size }?.index
        ?: state.firstVisibleItemIndex
}
