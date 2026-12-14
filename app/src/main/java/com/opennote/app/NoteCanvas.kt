package com.opennote.app

import android.os.SystemClock
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import kotlin.math.abs
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.delay
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.PinnableContainer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntRect

enum class EditorTool { PEN, HIGHLIGHTER, ERASER, LASSO, SHAPE, LASER, HAND, TEXT, TAPE }

/**
 * How long the pen must stay still before a stroke is turned into a shape. Long enough that a
 * short pause while writing does not count as a hold.
 */
internal const val HOLD_TO_SHAPE_MS = 600L
internal const val HOLD_SLOP_DP = 6f
private const val LASER_HOLD_MS = 1500L
private const val ROTATE_HANDLE_DP = 34f
/** Tools that show a selected shape's handles and menu (a shape drawn with the pen stays editable). */
private val SHAPE_MENU_TOOLS = setOf(EditorTool.SHAPE, EditorTool.LASSO, EditorTool.PEN, EditorTool.HIGHLIGHTER)
private const val LASER_FADE_MS = 450
/** After the S Pen was last seen (touching or hovering), single touches are treated as a resting palm. */
internal const val PALM_WINDOW_MS = 500L

private val SelectionColor = Color(0xFF2456D9)
private data class StickyEditTap(val paper: Ink, val position: Offset, val uptime: Long, val type: PointerType)
private data class ReadingTap(val pointer: PointerId, val position: Offset, val uptime: Long)
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun NoteCanvas(
    notes: NoteViewModel,
    tool: EditorTool,
    stylusOnly: Boolean,
    penWidth: Float,
    onZoomChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    shapeKind: ShapeKind = ShapeKind.LINE,
    shapeDetail: Float = 0.5f,
    shapeCorners: Int = 5,
    shapeRotation: Float = 0f,
    onEditShape: () -> Unit = {},
    onEraseFinished: () -> Unit = {},
    pageIndex: Int? = null,
    /** Text tool tap: the normalized point and the text box or table under it, if any. */
    onTextTap: (InkPoint, Int?) -> Unit = { _, _ -> },
    /** An object not drawn because it is being edited on top of the page (inline text). */
    hiddenIndex: Int? = null,
    /** Active inline editor bounds in this canvas's coordinates; its input belongs to the IME. */
    editorBounds: TextBounds? = null,
    /** Lets canvas menus switch tools, for example the shape menu's lasso button. */
    onToolChange: (EditorTool) -> Unit = {},
    /** The image being cropped in place on this page, if any. */
    croppingIndex: Int? = null,
    onCropImage: (Int) -> Unit = {},
    onCropFinished: () -> Unit = {},
    /** "Add to library" in the lasso selection menu. */
    onSaveToLibrary: () -> Unit = {},
    /** A link on an imported PDF page was tapped with Lasso. */
    onOpenLink: (String) -> Unit = {},
    onExternalDrop: ((android.view.DragEvent, InkPoint) -> Boolean)? = null,
    onDropAreaChanged: ((CanvasDropArea?) -> Unit)? = null,
    /** Drawn over the current page with its viewport, so it lines up in continuous pages too. */
    overlay: @Composable BoxScope.(PageViewport) -> Unit = {},
) {
    val currentEditorBounds by rememberUpdatedState(editorBounds)
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val canvasDocument = pageIndex?.let { notes.notebook.pages.getOrNull(it) } ?: notes.document
    val pageSize = canvasDocument.pageSize
    val isCurrent = pageIndex == null || pageIndex == notes.notebook.current
    val cropImage = if (isCurrent) croppingIndex?.let { canvasDocument.strokes.getOrNull(it) }
        ?.takeIf { it.tool == InkTool.IMAGE && !it.locked && it.points.size == 4 } else null
    val cropSource = remember(cropImage) { cropImage?.originalImage() }
    // Draw a selection from the same composition as its strokes. A save can add selected ink before the next frame.
    val canvasSelection = if (isCurrent && cropSource == null) notes.selection else emptySet()
    val configuration = LocalViewConfiguration.current
    var stickyTextPaper by remember(notes.library.selectedId, pageIndex) { mutableStateOf<Ink?>(null) }
    val sharedZoom = LocalContinuousZoom.current.takeIf { pageIndex != null }
    val localViewport = remember(pageIndex,pageSize,notes.viewResetVersion,sharedZoom) {
        mutableStateOf(PageViewport(canvasSize.width.toFloat(), canvasSize.height.toFloat(),
            zoom = if (sharedZoom == null) notes.lockedZoomLevel ?: 1f else 1f, pageSize = pageSize, edgeToEdge = pageIndex != null))
    }
    var viewport by if (pageIndex == null) notes.viewportState else localViewport
    SideEffect {
        if (viewport.pageSize != pageSize) viewport = viewport.copy(pageSize = pageSize)
    }
    val lockedLevel = notes.lockedZoomLevel
    LaunchedEffect(lockedLevel) {
        if (pageIndex != null && sharedZoom == null && lockedLevel != null && viewport.zoom != lockedLevel) {
            viewport = viewport.zoomTo(lockedLevel)
        }
    }
    // Laser strokes stay while you keep presenting and fade out together after a short pause.
    var laserTrails by remember { mutableStateOf(emptyList<Ink>()) }
    val laserFade = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(laserTrails) {
        if (laserTrails.isEmpty()) return@LaunchedEffect
        laserFade.snapTo(1f)
        delay(LASER_HOLD_MS)
        laserFade.animateTo(0f, androidx.compose.animation.core.tween(LASER_FADE_MS))
        laserTrails = emptyList()
        laserFade.snapTo(1f)
    }
    var circleSelection by remember(pageIndex, notes.library.selectedId, notes.notebook.current) { mutableStateOf(false) }
    var active by remember { mutableStateOf<Ink?>(null) }
    var activeStabilization by remember { mutableIntStateOf(0) }
    var fragments by remember { mutableStateOf(emptyMap<Int, List<Ink>>()) }
    var erased by remember { mutableStateOf(emptySet<Int>()) }
    var eraserPosition by remember { mutableStateOf<Offset?>(null) }
    var lasso by remember { mutableStateOf<List<InkPoint>?>(null) }
    var drag by remember { mutableStateOf<SelectionDrag?>(null) }
    // Single-page view: the selection held at the top or bottom edge chooses the previous or next page.
    var edgeHold by remember { mutableStateOf<EdgeHold?>(null) }
    // Continuous view: keeps this sheet alive while a selection dragged from it scrolls it off screen.
    val pinnable = LocalPinnableContainer.current
    var imageOpacityPreview by remember { mutableStateOf<Pair<Int, Float>?>(null) }
    var selectionOpacityPreview by remember { mutableStateOf<Float?>(null) }
    var shapeOpacityPreview by remember { mutableStateOf<Pair<Int, Ink>?>(null) }
    var handlePreview by remember { mutableStateOf<Pair<Int, Ink>?>(null) }
    var shapeGuide by remember { mutableStateOf<ShapePointSnap?>(null) }
    var handleEqualGuides by remember { mutableStateOf(EqualGuides()) }
    var stylusSnapDisabled by remember { mutableStateOf(false) }
    val paperGrid = remember(canvasDocument.template, canvasDocument.paperStyle, pageSize, notes.snapToPaperGrid, notes.shapeSnapAlign) {
        if (notes.snapToPaperGrid && notes.shapeSnapAlign) paperSnapGeometry(canvasDocument.template, canvasDocument.paperStyle, pageSize) else null
    }
    var measuringArc by remember { mutableStateOf<ProtractorState?>(null) }
    var measuringWithInstrument by remember { mutableStateOf(false) }
    var movingInstrument by remember { mutableStateOf<InstrumentKind?>(null) }
    val density = LocalDensity.current.density
    val erasing = tool == EditorTool.ERASER
    val color = if (tool == EditorTool.PEN) notes.penColor else notes.document.color
    val highlighterColor = notes.document.highlighterColor
    if (sharedZoom == null && isCurrent) {
        val reportedZoom = viewport.zoom
        LaunchedEffect(reportedZoom) { onZoomChange(reportedZoom) }
    }

    val ownerView = LocalView.current
    val stats = remember { DrawStats() }
    val pageCache = remember { CommittedPageCache() }
    val visiblePageCache = remember(sharedZoom) { sharedZoom?.let { VisiblePageCache() } }
    val graphicsLayer = rememberGraphicsLayer()
    val committedLayer = remember(graphicsLayer) { CommittedPageLayer(graphicsLayer) }
    val displayedPdf = remember(canvasDocument.strokes) { canvasDocument.pdfSource() }
    DisposableEffect(displayedPdf?.id, displayedPdf?.page) {
        displayedPdf?.let(PdfTiles::retain)
        onDispose { displayedPdf?.let(PdfTiles::release) }
    }
    var canvasOrigin by remember { mutableStateOf(Offset.Zero) }
    var pageOrigin by remember { mutableStateOf(Offset.Zero) }
    var visibleCanvas by remember { mutableStateOf<Rect?>(null) }
    val reportDropArea by rememberUpdatedState(onDropAreaChanged)
    val dropArea = visibleCanvas?.takeIf { cropSource == null && it.width > 0f && it.height > 0f }?.let {
        CanvasDropArea(pageOrigin, it.translate(pageOrigin.x, pageOrigin.y), viewport)
    }
    val canvasBook = notes.library.selectedId
    val canvasPage = pageIndex ?: notes.notebook.current
    SideEffect {
        reportDropArea?.invoke(dropArea)
        if (isCurrent) notes.updateVisibleCanvas(canvasBook, canvasPage, dropArea)
        notes.updateSheetArea(canvasBook, canvasPage, dropArea)
    }
    DisposableEffect(canvasBook, canvasPage) {
        onDispose {
            reportDropArea?.invoke(null)
            notes.updateVisibleCanvas(canvasBook, canvasPage, null)
            notes.updateSheetArea(canvasBook, canvasPage, null)
        }
    }
    // Re-evaluate against the sheets moving underneath a stationary finger during auto-scroll.
    var refreshMove by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(notes.movingSelection, pageIndex) {
        if (pageIndex == null || !notes.movingSelection) return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            refreshMove?.invoke()
        }
    }
    LaunchedEffect(edgeHold) {
        val hold = edgeHold ?: return@LaunchedEffect
        delay(EDGE_HOLD_MS)
        val move = drag ?: return@LaunchedEffect
        if (move.resize || move.rotate || move.target != null) return@LaunchedEffect
        val box = selectionBounds(canvasDocument.strokes, canvasSelection) ?: return@LaunchedEffect
        val target = notes.notebook.current + hold.direction * (hold.steps + 1)
        if (target !in notes.notebook.pages.indices) return@LaunchedEffect
        // The selection keeps its column and enters the chosen page from the edge it was held at.
        drag = move.copy(transferPage = target, transferLeft = box.minX,
            transferTop = if (hold.direction > 0) 0.03f else 0.97f - (box.maxY - box.minY))
        edgeHold = hold.copy(steps = hold.steps + 1)
    }
    val zoomRequest = notes.zoomRequest
    LaunchedEffect(zoomRequest, isCurrent, canvasSize, visibleCanvas) {
        if (sharedZoom == null && zoomRequest != null && isCurrent && viewport.width > 0f && viewport.height > 0f &&
            zoomRequest.book == notes.library.selectedId && zoomRequest.page == notes.notebook.current) {
            val visible = visibleCanvas?.takeIf { it.width > 0f && it.height > 0f }
                ?: Rect(0f, 0f, viewport.width, viewport.height)
            viewport = zoomRequest.content?.let { viewport.fitContent(it, visible) }
                ?: zoomRequest.level?.let { viewport.zoomTo(it, visible) } ?: viewport
            notes.finishZoomRequest(zoomRequest)
        }
    }
    val latestDrop by rememberUpdatedState(onExternalDrop)
    val target = remember(notes) {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                if (!notes.ready || notes.operationBusy) return false
                val drag = event.toAndroidDragEvent()
                val at = InkPoint(drag.x - pageOrigin.x, drag.y - pageOrigin.y)
                if (!viewport.contains(at)) return false
                return latestDrop?.invoke(drag, viewport.normalized(at)) == true
            }
        }
    }
    val dropModifier = if (onExternalDrop == null || cropSource != null) Modifier else Modifier
        .dragAndDropTarget(shouldStartDragAndDrop = { event ->
            notes.ready && !notes.operationBusy && event.mimeTypes().any {
                it.startsWith("image/") || it.startsWith("text/") || it == "application/octet-stream" || it in DOCUMENT_IMPORT_MIMES
            }
        }, target = target)
    Box(modifier.then(dropModifier).semantics { contentDescription = "Note page" }) {
    Canvas(Modifier.fillMaxSize().background(Color(0xFFE2E5EA)).onSizeChanged {
        canvasSize = it
        viewport = viewport.resized(it.width.toFloat(), it.height.toFloat())
    }.onGloballyPositioned { coordinates ->
        val origin = coordinates.positionInWindow()
        if (origin.x.isFinite() && origin.y.isFinite()) canvasOrigin = origin
        if (origin.x.isFinite() && origin.y.isFinite())
            visibleCanvas = coordinates.boundsInWindow().translate(-origin.x, -origin.y)
        if (sharedZoom != null || onExternalDrop != null || onDropAreaChanged != null) pageOrigin = coordinates.positionInRoot()
    }
        // A spy observes raw events without taking ownership from text fields or gesture handling.
        // pointerInteropFilter would consume this stream when returning true, cancelling Compose input.
        .motionEventSpy { event ->
            requestImmediateStylusInput(event, ownerView, notes.lowLatencyInk, tool)
            val stylus = (0 until event.pointerCount).any {
                val type = event.getToolType(it)
                type == android.view.MotionEvent.TOOL_TYPE_STYLUS || type == android.view.MotionEvent.TOOL_TYPE_ERASER
            }
            stylusSnapDisabled = stylusSnappingSuppressed(event.buttonState, stylus)
            if (stylusSnapDisabled) {
                shapeGuide = null
                handleEqualGuides = EqualGuides()
                drag = drag?.copy(guideX = null, guideY = null, alignmentX = null, alignmentY = null, equalGuides = EqualGuides())
            }
        }
        .pointerInput(pageIndex,pageSize, canvasSize, notes.viewResetVersion, tool, cropSource != null, notes.zoomLocked, notes.tapeWidth, notes.tapePattern, notes.tapeColor, notes.tapeLineMode, notes.tapeShape, notes.snapObjectAlign, notes.shapeSnapAlign, paperGrid, shapeKind, shapeDetail, shapeCorners, shapeRotation,
            notes.selectionOptions, notes.eraserCategories, notes.eraserAutoReturn, notes.shapeStyle, notes.drawingInstruments.map { it.kind to it.rulerKind }, notes.pixelEraser, notes.eraserSize, notes.lowLatencyInk, notes.penLineStyle, notes.straightHighlighter, notes.highlighterSquareTip, stylusOnly, penWidth, color, highlighterColor, notes.ready) {
            if (!notes.ready || cropSource != null) return@pointerInput
            fun Offset.point() = InkPoint(x, y)
            val editorPointers = mutableSetOf<PointerId>()
            var pointer: PointerId? = null
            var pointerType = PointerType.Touch
            var previous = Offset.Zero
            var navigating = false
            var gestureStrokes = canvasDocument.strokes
            var pressure = 1f
            var shapeStart = InkPoint(0f, 0f)
            var shapeAnchorStart: InkPoint? = null
            var holdAnchor = Offset.Zero
            var strokeEdge: InstrumentEdge? = null
            var instrument: InstrumentKind? = null
            var holdCompleted = false
            var holdDeadline: Long? = null
            var lastStylus = Long.MIN_VALUE / 2
            var swipe = PageSwipeGesture(viewport.zoom)
            val touchTaps = CanvasDoubleTap()
            var editingHandle: Pair<Int, Int>? = null
            // Where the finger landed relative to the handle, so the handle follows the finger's
            // movement instead of jumping under it (which changed star points or rounding on touch).
            var handleGrab = Offset.Zero
            // A tap with the shape tool that selected an existing shape instead of drawing a new one.
            var pickedShape = false
            var moveStarted = false
            var pinHandle: PinnableContainer.PinnedHandle? = null
            var ghostStrokes: List<Ink>? = null
            var readingTap: ReadingTap? = null
            var textTap: Offset? = null
            // A pen tap on a sticky note's fold button or paper icon, handled when the pen lifts.
            var stickyTap: Int? = null
            // A pen tap while something is selected only ends the selection; it leaves no dot.
            var deselectTap = false
            var tapeTap: Int? = null
            var tapeStart = InkPoint(0f, 0f)
            var fingerTape: Pair<Int, Ink>? = null
            var fingerTapeStart = Offset.Zero
            var stickyEditStart: Pair<Offset, Long>? = null
            var lastStickyEditTap: StickyEditTap? = null
            fun tryStickyDoubleTap(change: PointerInputChange, strokes: List<Ink>): Boolean {
                val start = stickyEditStart
                stickyEditStart = null
                val previousTap = lastStickyEditTap
                lastStickyEditTap = null
                if (start == null || change.uptimeMillis - start.second >= configuration.longPressTimeoutMillis) return false
                val point = viewport.normalized(change.position.point())
                val index = stickyBodyAt(strokes, point, pageSize) ?: return false
                val paper = strokes[index]
                if (tool == EditorTool.LASSO && !notes.selectionOptions.accepts(paper)) return false
                if (previousTap == null || previousTap.paper !== paper || previousTap.type != change.type ||
                    start.second - previousTap.uptime !in configuration.doubleTapMinTimeMillis..configuration.doubleTapTimeoutMillis ||
                    (change.position - previousTap.position).getDistance() > 24f * density) {
                    lastStickyEditTap = StickyEditTap(paper, change.position, change.uptimeMillis, change.type)
                    return false
                }
                pageIndex?.let(notes::activateCanvasPage)
                notes.selectStickyHeader(index)
                stickyTextPaper = paper
                return true
            }
            fun startSwipe() { swipe = PageSwipeGesture(viewport.zoom) }
            fun finishSwipe() {
                val step = swipe.step(size.height.toFloat(), density, viewport.zoom)
                if (step != 0 && pageIndex == null) notes.swipePage(step)
            }
            // Only pen strokes from a stylus vary in width; light smoothing hides sensor jitter.
            fun pressureOf(change: PointerInputChange, first: Boolean): Float {
                if (tool != EditorTool.PEN || !notes.penStyle.usesPressure || change.type != PointerType.Stylus) return 1f
                if (!change.pressed) return pressure
                val raw = adjustPressure(change.pressure, notes.pressureSensitivity)
                pressure = if (first) raw else pressure + (raw - pressure) * 0.5f
                return pressure
            }
            fun guided(point: InkPoint): InkPoint = strokeEdge?.project(point, pageSize) ?: point
            fun gestureSnapOptions(shape: Boolean = false) = if (stylusSnapDisabled) SnapOptions(false, false)
                else if (shape) notes.shapeSnapOptions else notes.snapOptions
            fun objectAlignmentEnabled() = !stylusSnapDisabled && notes.snapObjectAlign &&
                (notes.shapeSnapAlign || notes.selection.any { gestureStrokes[it].shape == null })
            fun visibleObjects(): SelectionBounds {
                val rect = visibleCanvas ?: Rect(0f, 0f, size.width.toFloat(), size.height.toFloat())
                val a = viewport.normalized(InkPoint(rect.left, rect.top))
                val b = viewport.normalized(InkPoint(rect.right, rect.bottom))
                return SelectionBounds(a.x, a.y, b.x, b.y)
            }
            fun shapeAligned(point: InkPoint,excluded: Set<Int> = emptySet()): InkPoint {
                val snapped=snapShapePoint(point,gestureStrokes,excluded,
                    8f*density/viewport.scale/pageSize.width,8f*density/viewport.scale/pageSize.height,pageSize,
                    notes.shapeSnapAlign && !stylusSnapDisabled, paperGrid)
                shapeGuide=snapped
                return snapped.point
            }
            fun inkPoint(change: PointerInputChange, first: Boolean) =
                guided(viewport.normalized(change.position.point())).copy(pressure = pressureOf(change, first))
            // The tablet batches several pen samples per frame; keeping them all makes fast strokes smooth.
            // Historical samples carry no pressure, so it is interpolated towards the newest value.
            fun samples(change: PointerInputChange, lastPressure: Float): List<InkPoint> {
                val end = inkPoint(change, false)
                val history = change.historical
                if (history.isEmpty()) return listOf(end)
                return history.mapIndexed { i, sample ->
                    val t = (i + 1f) / (history.size + 1f)
                    guided(viewport.normalized(sample.position.point())).copy(pressure = lastPressure + (end.pressure - lastPressure) * t)
                } + end
            }
            fun cancelInk() {
                pointer = null
                active = null
                erased = emptySet()
                fragments = emptyMap()
                eraserPosition = null
                lasso = null
                drag = null
                editingHandle = null
                handlePreview = null
                shapeGuide = null
                handleEqualGuides = EqualGuides()
                measuringArc = null
                measuringWithInstrument = false
                shapeAnchorStart = null
                pickedShape = false
                moveStarted = false
                pinHandle?.release(); pinHandle = null
                ghostStrokes = null
                refreshMove = null
                edgeHold = null
                if (notes.movingSelection) notes.movingSelection = false
                notes.movePointer = null
                if (notes.crossPageDrag != null) notes.crossPageDrag = null
                readingTap = null
                textTap = null
                stickyTap = null
                deselectTap = false
                tapeTap = null
                fingerTape = null
                stickyEditStart = null
            }
            var dragStart = Offset.Zero
            fun screenOf(x: Float, y: Float) =
                viewport.toScreen(InkPoint(x * pageSize.width, y * pageSize.height)).let { Offset(it.x, it.y) }
            // Starts dragging a handle of the selected shape when the touch is close enough to one.
            fun startHandleEdit(at: Offset): Boolean {
                val index = notes.selection.singleOrNull() ?: return false
                val ink = gestureStrokes.getOrNull(index)?.takeUnless { it.locked } ?: return false
                val nearest = ink.shape?.handles(ink.width,pageSize)?.minByOrNull {
                    (at - screenOf(it.point.x, it.point.y)).getDistance()
                } ?: return false
                if ((at - screenOf(nearest.point.x, nearest.point.y)).getDistance() > 20f * density) return false
                editingHandle = index to nearest.index
                handleGrab = screenOf(nearest.point.x, nearest.point.y) - at
                return true
            }
            // The topmost visible sticky note whose fold button, paper icon or top bar is at [at].
            fun stickyUnder(at: Offset, strokes: List<Ink> = gestureStrokes): Pair<Int, StickyBarPart>? {
                val p = viewport.normalized(at.point())
                val page = viewport.toPage(at.point())
                val hidden = hiddenByFoldedStickies(strokes)
                for (i in strokes.indices.reversed()) {
                    val ink = strokes[i]
                    if (i in hidden) continue
                    if (ink.tool == InkTool.STICKY) {
                        if (ink.isFoldedSticky) {
                            if (ink.hitByEraser(page, page, pageSize.width, pageSize.height, 6f * density / viewport.scale)) return i to StickyBarPart.FOLD
                        } else ink.stickyBarPart(p, pageSize)?.let { return i to it }
                    }
                    // Something else drawn on top at this point covers the notes below it.
                    if (ink.hitByEraser(page, page, pageSize.width, pageSize.height, 0f)) return null
                }
                return null
            }
            // An unlocked sticky note's fold button (or a folded note's circle) at [at]. It wins over the
            // selection handles drawn on top of it, so a selected note can still be folded and reopened.
            fun stickyFoldAt(at: Offset): Int? = stickyUnder(at)?.takeIf { (i, part) ->
                part == StickyBarPart.FOLD && !gestureStrokes[i].locked
            }?.first
            // A side handle of a selected sticky note or table stretches it; a corner handle resizes the selection.
            fun startFrameHandle(at: Offset): Boolean {
                val selected = notes.selection
                val box = selectionBounds(gestureStrokes, selected) ?: return false
                if (selected.any { gestureStrokes.getOrNull(it)?.locked != false }) return false
                // A folded note is not resized: its handles move it, like the rest of its frame.
                if (selected.all { gestureStrokes.getOrNull(it)?.isFoldedSticky == true }) return false
                val topLeft = screenOf(box.minX, box.minY)
                val bottomRight = screenOf(box.maxX, box.maxY)
                if (selected.any { gestureStrokes[it].isContainer && !gestureStrokes[it].isFoldedSticky }) {
                    val edges = selectionEdges(topLeft, bottomRight, 8f * density)
                    val nearest = edges.indices.minBy { (at - edges[it]).getDistance() }
                    if ((at - edges[nearest]).getDistance() <= 26f * density) {
                        dragStart = at
                        drag = SelectionDrag(resize = true, edge = nearest)
                        return true
                    }
                }
                val single = selected.singleOrNull()?.let { gestureStrokes.getOrNull(it) }
                if (single?.shape == null && box.canScale) {
                    // Any of the four corners resizes, with the opposite corner held in place. The corners are those of
                    // the frame as drawn, which turns with the selection.
                    val frame = selectionFrame(gestureStrokes, selected, pageSize, notes.selectionAngle)
                    val corners = frame?.corners(8f * density / viewport.scale)?.map { screenOf(it.x / pageSize.width, it.y / pageSize.height) }
                        ?: selectionCorners(topLeft, bottomRight, 8f * density)
                    val nearest = corners.indices.minBy { (at - corners[it]).getDistance() }
                    if ((at - corners[nearest]).getDistance() <= 28f * density) {
                        dragStart = at
                        drag = SelectionDrag(resize = true, corner = nearest, turned = notes.selectionAngle % 360f != 0f)
                        return true
                    }
                }
                return false
            }
            // A single shape just drawn (or picked) with the pen or shape tool can be turned by its knob too.
            fun startRotateKnob(at: Offset): Boolean {
                val index = notes.selection.singleOrNull() ?: return false
                val ink = gestureStrokes.getOrNull(index)?.takeIf { !it.locked && it.shape != null } ?: return false
                val box = selectionBounds(gestureStrokes, setOf(index)) ?: return false
                val frame = ink.shape?.takeIf { it.usesFrame() }
                val knob = frame?.rotationKnob(pageSize, ROTATE_HANDLE_DP * density / viewport.scale)?.second?.let { screenOf(it.x, it.y) }
                    ?: selectionFrame(gestureStrokes, setOf(index), pageSize, notes.selectionAngle)?.let { t ->
                        val top = t.point(0f, -(t.halfHeight + 8f * density / viewport.scale)).let { screenOf(it.x / pageSize.width, it.y / pageSize.height) }
                        top + Offset(t.upX, t.upY) * (ROTATE_HANDLE_DP * density - 8f * density)
                    }
                    ?: Offset((screenOf(box.minX, box.minY).x + screenOf(box.maxX, box.maxY).x) / 2, screenOf(box.minX, box.minY).y - ROTATE_HANDLE_DP * density)
                if ((at - knob).getDistance() > 26f * density) return false
                dragStart = at
                drag = SelectionDrag(resize = false, rotate = true)
                return true
            }
            // Touching the selection moves it, its corner handle resizes it, anywhere else starts a new lasso.
            fun startLasso(at: Offset) {
                if ((notes.clipping || notes.lassoScreenshot) && !notes.placedSelectionActive) {
                    notes.select(emptySet())
                    lasso = listOf(viewport.normalized(at.point()))
                    return
                }
                if (startHandleEdit(at)) return
                stickyFoldAt(at)?.let { fold ->
                    stickyTap = fold
                    dragStart = at
                    stickyEditStart = null
                    return
                }
                val index = notes.selection.singleOrNull()
                val ink = index?.let { gestureStrokes.getOrNull(it) }
                val box = selectionBounds(gestureStrokes, notes.selection)
                if (box != null && notes.selection.none { gestureStrokes[it].locked }) {
                    val topLeft = screenOf(box.minX, box.minY)
                    val handle = screenOf(box.maxX, box.maxY)
                    val pad = 16f * density
                    dragStart = at
                    val frame=ink?.shape?.takeIf {it.usesFrame()}
                    val frameKnob=frame?.rotationKnob(pageSize,ROTATE_HANDLE_DP*density/viewport.scale)
                    // Other selections use a frame turned with them; its knob is drawn above the turned top side.
                    val turned = if (frame == null) selectionFrame(gestureStrokes, notes.selection, pageSize, notes.selectionAngle) else null
                    val framePad = 8f * density / viewport.scale
                    val turnedTop = turned?.let { t -> t.point(0f, -(t.halfHeight + framePad)).let { screenOf(it.x / pageSize.width, it.y / pageSize.height) } }
                    val turnedKnob = turned?.let { t -> turnedTop!! + Offset(t.upX, t.upY) * (ROTATE_HANDLE_DP * density - 8f * density) }
                    val rotateHandle = frameKnob?.second?.let {screenOf(it.x,it.y)}
                        ?: turnedKnob
                        ?: Offset((topLeft.x + handle.x) / 2, topLeft.y - ROTATE_HANDLE_DP * density)
                    // The rotate knob sits just above the top side handle; the nearer of the two wins.
                    val toKnob = (at - rotateHandle).getDistance()
                    val toTop = (at - (turnedTop ?: Offset(rotateHandle.x, topLeft.y - 8f * density))).getDistance()
                    if (toKnob <= 26f * density && (toKnob < toTop || notes.selection.none { gestureStrokes[it].isContainer })) {
                        drag = SelectionDrag(resize = false, rotate = true)
                        return
                    }
                    if (startFrameHandle(at)) return
                    val inside = turned?.let { t ->
                        val local = t.local(viewport.toPage(at.point()))
                        val reach = pad / viewport.scale
                        abs(local.x) <= t.halfWidth + reach && abs(local.y) <= t.halfHeight + reach
                    } ?: run {
                        // A folded note is small: its handles count as part of it, so it is easy to pick up.
                        val reach = if (notes.selection.all { gestureStrokes.getOrNull(it)?.isFoldedSticky == true }) 30f * density else pad
                        at.x in topLeft.x - reach..handle.x + reach && at.y in topLeft.y - reach..handle.y + reach
                    }
                    if (inside) {
                        drag = SelectionDrag(resize = false)
                        return
                    }
                }
                if (notes.placedSelectionActive) {
                    notes.dismissPlacedSelection()
                    return
                }
                notes.select(emptySet())
                lasso = listOf(viewport.normalized(at.point()))
            }
            fun updateLasso(at: Offset) {
                editingHandle?.let { (index, handle) ->
                    val ink = gestureStrokes[index]
                    val raw=viewport.normalized((at + handleGrab).point())
                    handleEqualGuides = EqualGuides()
                    val frame = ink.shape!!.takeIf { handle in 0..3 && it.usesFrame() }
                    if (frame != null && objectAlignmentEnabled()) {
                        val result = snapFrameResize(gestureStrokes, index, handle, raw,
                            notes.shapeKeepAspect && !stylusSnapDisabled,
                            8f*density/viewport.scale/pageSize.width, 8f*density/viewport.scale/pageSize.height,
                            pageSize, paperGrid, visibleObjects())
                        handlePreview = index to ink.withShapeOutline(result.shape, pageSize)
                        shapeGuide = result.guide
                        handleEqualGuides = result.equalGuides
                        return
                    }
                    // Rotation/rounding controls are not geometric anchors.
                    val point=if(handle in 0..3 || ink.shape!!.kind.editsPoints && handle in ink.shape.controls.indices)
                        shapeAligned(raw,setOf(index)) else raw
                    val spec = ink.shape!!.moveHandle(handle, point, ink.width,pageSize, notes.shapeKeepAspect && !stylusSnapDisabled)
                    handlePreview = index to ink.withShapeOutline(spec, pageSize)
                    return
                }
                val current = drag
                val box = selectionBounds(gestureStrokes, notes.selection)
                if (current == null || box == null) {
                    lasso = lasso?.plus(viewport.normalized(at.point()))
                    return
                }
                val start = viewport.toPage(dragStart.point())
                val now = viewport.toPage(at.point())
                if (current.rotate) {
                    val pivot=selectionRotationCenter(gestureStrokes,notes.selection) ?: return
                    val center = screenOf(pivot.x,pivot.y)
                    val from = kotlin.math.atan2(dragStart.y - center.y, dragStart.x - center.x)
                    val to = kotlin.math.atan2(at.y - center.y, at.x - center.x)
                    var degrees = Math.toDegrees((to - from).toDouble()).toFloat()
                    if (degrees > 180f) degrees -= 360f
                    if (degrees < -180f) degrees += 360f
                    drag = current.copy(degrees = if(!stylusSnapDisabled && (notes.shapeSnapAlign || notes.selection.none { gestureStrokes[it].shape!=null })) snapSelectionAngle(degrees) else degrees)
                    return
                }
                if (current.resize && current.edge >= 0) {
                    val to = InkPoint((if (current.edge == 3) box.minX else box.maxX) + (now.x - start.x) / pageSize.width,
                        (if (current.edge == 0) box.minY else box.maxY) + (now.y - start.y) / pageSize.height)
                    val keepAspect = notes.maintainAspectRatio && !stylusSnapDisabled
                    val proposed = objectResizeBounds(box, -1, current.edge, to, keepAspect)
                    val snap = if (objectAlignmentEnabled()) snapObjectResize(gestureStrokes, notes.selection, proposed, -1,
                        current.edge, keepAspect,
                        8f*density/viewport.scale/pageSize.width, 8f*density/viewport.scale/pageSize.height,
                        pageSize, paperGrid, visibleObjects()) else ObjectResizeSnap(proposed)
                    drag = current.copy(target = snap.bounds, alignmentX = snap.alignmentX, alignmentY = snap.alignmentY,
                        equalGuides = snap.equalGuides)
                    return
                }
                if (current.resize && current.corner >= 0 && current.turned) {
                    // A turned frame scales evenly about the opposite corner, along the dragged diagonal.
                    val frame = selectionFrame(gestureStrokes, notes.selection, pageSize, notes.selectionAngle) ?: return
                    val corners = frame.corners()
                    val anchor = corners[(current.corner + 2) % 4]
                    val grabbed = corners[current.corner]
                    val diagonalX = grabbed.x - anchor.x; val diagonalY = grabbed.y - anchor.y
                    val length = diagonalX * diagonalX + diagonalY * diagonalY
                    if (length < 1e-6f) return
                    val pointerX = grabbed.x + now.x - start.x; val pointerY = grabbed.y + now.y - start.y
                    val ax = anchor.x / pageSize.width; val ay = anchor.y / pageSize.height
                    // The largest even scale about the anchor that keeps the selection on the page.
                    var largest = SelectionBounds.MAX_SCALE
                    if (box.minX < ax - 1e-6f) largest = minOf(largest, ax / (ax - box.minX))
                    if (box.maxX > ax + 1e-6f) largest = minOf(largest, (1f - ax) / (box.maxX - ax))
                    if (box.minY < ay - 1e-6f) largest = minOf(largest, ay / (ay - box.minY))
                    if (box.maxY > ay + 1e-6f) largest = minOf(largest, (1f - ay) / (box.maxY - ay))
                    val scale = (((pointerX - anchor.x) * diagonalX + (pointerY - anchor.y) * diagonalY) / length)
                        .coerceIn(minOf(SelectionBounds.MIN_SCALE, largest), largest)
                    drag = current.copy(target = SelectionBounds(ax + (box.minX - ax) * scale, ay + (box.minY - ay) * scale,
                        ax + (box.maxX - ax) * scale, ay + (box.maxY - ay) * scale))
                    return
                }
                if (current.resize && current.corner >= 0) {
                    val cornerX = if (current.corner == 1 || current.corner == 2) box.maxX else box.minX
                    val cornerY = if (current.corner >= 2) box.maxY else box.minY
                    val to = InkPoint(cornerX + (now.x - start.x) / pageSize.width, cornerY + (now.y - start.y) / pageSize.height)
                    val keepAspect = notes.maintainAspectRatio && !stylusSnapDisabled
                    val proposed = resizedBounds(box, current.corner, to, keepAspect)
                    val snap = if (objectAlignmentEnabled()) snapObjectResize(gestureStrokes, notes.selection, proposed, current.corner,
                        -1, keepAspect, 8f*density/viewport.scale/pageSize.width, 8f*density/viewport.scale/pageSize.height,
                        pageSize, paperGrid, visibleObjects(),
                        abs((to.x - cornerX) * pageSize.width) >= abs((to.y - cornerY) * pageSize.height)) else ObjectResizeSnap(proposed)
                    drag = current.copy(target = snap.bounds, alignmentX = snap.alignmentX, alignmentY = snap.alignmentY,
                        equalGuides = snap.equalGuides)
                    return
                }
                drag = if (current.resize) {
                    // Dragging the handle by the selection's own width plus height doubles its size.
                    val extent = (box.maxX - box.minX) * pageSize.width + (box.maxY - box.minY) * pageSize.height
                    val scale = box.clampScale(1f + ((now.x - start.x) + (now.y - start.y)) / extent)
                    val snap = if (objectAlignmentEnabled()) snapObjectScale(gestureStrokes, notes.selection, scale,
                        8f*density/viewport.scale/pageSize.width, 8f*density/viewport.scale/pageSize.height, pageSize, paperGrid, visibleObjects())
                        else ObjectResizeSnap(box.scaled(scale))
                    current.copy(scale = scale, target = snap.bounds, alignmentX = snap.alignmentX, alignmentY = snap.alignmentY,
                        equalGuides = snap.equalGuides)
                } else {
                    if (!moveStarted) {
                        if ((at - dragStart).getDistance() < 4f * density) return
                        moveStarted = true
                    }
                    val rawDx = (now.x - start.x) / pageSize.width
                    val rawDy = (now.y - start.y) / pageSize.height
                    val (dx, dy) = box.clampTranslation(rawDx, rawDy)
                    val here = pageIndex ?: notes.notebook.current
                    if (pageIndex != null) {
                        // Continuous view: the page under the finger receives the selection, and the list
                        // scrolls when the finger nears its edge. A ghost follows the finger above all sheets.
                        val root = pageOrigin + at
                        notes.movePointer = root
                        if (refreshMove == null) refreshMove = {
                            notes.movePointer?.let { updateLasso(it - pageOrigin) }
                        }
                        if (!notes.movingSelection) notes.movingSelection = true
                        if (pinHandle == null) pinHandle = pinnable?.pin()
                        val strokes = ghostStrokes ?: withContents(gestureStrokes, notes.selection).sorted()
                            .mapNotNull { gestureStrokes.getOrNull(it) }.also { ghostStrokes = it }
                        val sheet = notes.sheetAt(root)
                        if (sheet != null && sheet.first != here) {
                            val target = sheet.first
                            val finger = sheet.second.normalizedAt(root) ?: sheet.second.viewport.normalized((root - sheet.second.origin).point())
                            val landing = landingUnderFinger(finger, notes.notebook.pages[target].pageSize, start, box.minX, box.minY, pageSize)
                            notes.crossPageDrag = CrossPageDrag(strokes, pageSize, start, root, sheet.second.viewport.scale, target, sheet.second.visible)
                            drag = current.copy(dx = dx, dy = dy, guideX = null, guideY = null, alignmentX = null, alignmentY = null,
                                equalGuides = EqualGuides(), transferPage = target, transferLeft = landing.x, transferTop = landing.y)
                            return
                        }
                        if (sheet == null) {
                            // Between pages: keep showing it under the finger; releasing here keeps it on this page.
                            notes.crossPageDrag = CrossPageDrag(strokes, pageSize, start, root, viewport.scale, -1)
                            drag = current.copy(dx = dx, dy = dy, guideX = null, guideY = null, alignmentX = null, alignmentY = null,
                                equalGuides = EqualGuides(), transferPage = GHOST_ONLY)
                            return
                        }
                        if (notes.crossPageDrag != null) notes.crossPageDrag = null
                    } else {
                        // Single-page view: holding at the top or bottom edge picks the previous or next page.
                        val zone = 40f * density
                        val direction = when { at.y < zone -> -1; at.y > size.height - zone -> 1; else -> 0 }
                        if (direction == 0) { if (edgeHold != null) edgeHold = null }
                        else if (edgeHold?.direction != direction && neighbourPage(here, notes.notebook.pages.size,
                                PageArrangement.VERTICAL, if (direction < 0) PageExit.TOP else PageExit.BOTTOM) != null)
                            edgeHold = EdgeHold(direction)
                        if (direction != 0 && current.transferPage >= 0) {
                            drag = current.copy(dx = dx, dy = dy, guideX = null, guideY = null, alignmentX = null, alignmentY = null,
                                equalGuides = EqualGuides())
                            return
                        }
                    }
                    val align=objectAlignmentEnabled()
                    val snap = if (align) snapObjectMove(gestureStrokes, notes.selection, dx, dy,
                        8f * density / viewport.scale / pageSize.width, 8f * density / viewport.scale / pageSize.height,
                        pageSize, paperGrid, visibleObjects()) else ObjectSnap(dx, dy)
                    current.copy(dx = snap.dx, dy = snap.dy, guideX = snap.guideX, guideY = snap.guideY,
                        alignmentX = snap.alignmentX, alignmentY = snap.alignmentY, equalGuides = snap.equalGuides, transferPage = -1)
                }
            }
            fun eraseBetween(from: Offset, to: Offset) {
                val start = viewport.toPage(from.point())
                val end = viewport.toPage(to.point())
                val radius = notes.eraserSize * density / viewport.scale
                val hidden = hiddenByFoldedStickies(gestureStrokes)
                if (notes.pixelEraser) {
                    val next = fragments.toMutableMap()
                    gestureStrokes.forEachIndexed { index, ink ->
                        if (ink.category !in notes.eraserCategories || index in hidden) return@forEachIndexed
                        val previous = next[index] ?: listOf(ink)
                        val changed = previous.flatMap { it.eraseSegment(start, end, radius,pageSize) }
                        if (changed != previous) next[index] = changed
                    }
                    fragments = next
                } else {
                    erased = erased + gestureStrokes.indices.filter { index ->
                        index !in erased && index !in hidden && gestureStrokes[index].category in notes.eraserCategories && gestureStrokes[index].hitByEraser(start, end, pageSize.width, pageSize.height, radius)
                    }
                }
                eraserPosition = to
            }
            fun finishInk() {
                // Sheets may have scrolled under a still finger: decide the drop page where the finger is now.
                if (pageIndex != null && moveStarted && drag?.let { !it.resize && !it.rotate && it.target == null } == true) updateLasso(previous)
                if (notes.document.strokes == gestureStrokes) {
                    val frameMove = drag
                    val tappedSticky = stickyTap
                    if (tapeTap != null) {
                        if ((previous - dragStart).getDistance() < 12f * density) notes.toggleStudyTape(tapeTap!!)
                    }
                    else if (tappedSticky != null) {
                        // A tap on the fold button collapses the note; a tap on its icon opens it again.
                        if ((previous - dragStart).getDistance() < 12f * density) notes.toggleStickyFold(tappedSticky)
                    }
                    else if (tool != EditorTool.LASSO && frameMove != null && frameMove.rotate) {
                        if (frameMove.degrees != 0f) notes.rotateSelection(frameMove.degrees)
                    }
                    else if (tool != EditorTool.LASSO && frameMove != null && !frameMove.rotate) {
                        // A sticky note's handles and bar also work with the pen, so it can be sized and moved without switching tools.
                        if (frameMove.target != null) {
                            if (frameMove.edge >= 0) notes.resizeContainers(frameMove.target) else notes.resizeSelection(frameMove.target)
                        } else if (frameMove.transferPage >= 0) notes.moveSelectionToPage(frameMove.transferPage, frameMove.transferLeft, frameMove.transferTop)
                        else if (frameMove.dx != 0f || frameMove.dy != 0f) notes.transformSelection(frameMove.dx, frameMove.dy, 1f)
                    }
                    else if (tool == EditorTool.LASSO) {
                        val move = drag
                        val path = lasso
                        val edited = handlePreview
                        if (edited != null) notes.replaceShape(edited.first, edited.second)
                        else if (move != null && move.rotate) { if (move.degrees != 0f) notes.rotateSelection(move.degrees) }
                        else if (move?.target != null && move.edge >= 0) notes.resizeContainers(move.target)
                        else if (move?.target != null) notes.resizeSelection(move.target)
                        else if (move != null && move.transferPage >= 0) notes.moveSelectionToPage(move.transferPage, move.transferLeft, move.transferTop)
                        else if (move != null) notes.transformSelection(move.dx, move.dy, move.scale)
                        else if (path != null && notes.clipping) {
                            // Clip mode: the outline becomes a new picture of that part of the page.
                            val outline = selectionPolygon(path, notes.clipRectangle)
                            if (outline.size >= 3) notes.clipArea(outline, viewport.scale)
                        }
                        else if (path != null && notes.lassoScreenshot && tool == EditorTool.LASSO) {
                            val rectangle = notes.selectionOptions.rectangle
                            if (path.size >= (if (rectangle) 2 else 3)) notes.takeLassoScreenshot(path, viewport.scale, rectangle)
                        }
                        else if (path != null) {
                            val first = path.first()
                            val tap = path.all { (screenOf(it.x, it.y) - screenOf(first.x, first.y)).getDistance() < 8f * density }
                            val sticky = if (tap) stickyUnder(screenOf(first.x, first.y)) else null
                            if (sticky != null && gestureStrokes[sticky.first].locked) notes.selectStickyHeader(sticky.first)
                            else if (sticky?.second == StickyBarPart.FOLD) notes.toggleStickyFold(sticky.first)
                            else if (tap) {
                                val p = InkPoint(first.x * pageSize.width, first.y * pageSize.height)
                                val hidden = hiddenByFoldedStickies(gestureStrokes)
                                fun hits(i: Int) = i !in hidden &&
                                    gestureStrokes[i].copy(locked = false).hitByEraser(p, p, pageSize.width, pageSize.height, 16f * density / viewport.scale)
                                // The topmost locked object under the tap (never a PDF/background page).
                                fun lockedHit() = gestureStrokes.indices.lastOrNull { i -> gestureStrokes[i].locked && !gestureStrokes[i].isBackground && hits(i) }
                                if (notes.unlockChoices != null) lockedHit()?.let(notes::toggleUnlockChoice)
                                else {
                                    val index = gestureStrokes.indices.lastOrNull { i -> notes.selectionOptions.accepts(gestureStrokes[i]) && hits(i) }
                                    // A tap on a link of an imported PDF (and on nothing selectable) offers to open it.
                                    val link = if (index == null) gestureStrokes.let { canvasDocument.copy(strokes = it) }.linkAt(first) else null
                                    if (link != null) { notes.select(emptySet()); onOpenLink(link) }
                                    else {
                                        notes.select(index?.let { setOf(it) } ?: emptySet())
                                        // Nothing selectable, but a locked object: offer to unlock it right there.
                                        if (index == null) lockedHit()?.let(notes::offerUnlock)
                                    }
                                }
                            } else {
                                val outline = selectionPolygon(path, notes.selectionOptions.rectangle)
                                val hidden = hiddenByFoldedStickies(gestureStrokes)
                                val lockedInside = (selectByLasso(gestureStrokes, outline, notes.selectionOptions.copy(includeLocked = true)) - hidden)
                                    .filter { gestureStrokes[it].locked && !gestureStrokes[it].isBackground }.toSet()
                                if (notes.unlockChoices != null) notes.toggleUnlockChoices(lockedInside)
                                else {
                                    notes.select(selectByLasso(gestureStrokes, outline, notes.selectionOptions) - hidden,
                                        path, notes.selectionOptions.rectangle)
                                    // Locked objects are not selected; say so, with a way to unlock them.
                                    if (!notes.selectionOptions.includeLocked) notes.reportSkippedLocked(lockedInside)
                                }
                            }
                        }
                    } else if (erasing) {
                        if (notes.pixelEraser) notes.eraseFragments(fragments) else notes.erase(erased)
                        if (notes.eraserAutoReturn) onEraseFinished()
                    }
                    else if (tool == EditorTool.TEXT) {
                        val start = textTap
                        if (start != null && (previous - start).getDistance() < 12f * density) {
                            val p = viewport.toPage(start.point())
                            val hidden = hiddenByFoldedStickies(gestureStrokes)
                            val hit = gestureStrokes.indices.lastOrNull { i ->
                                val ink = gestureStrokes[i]
                                i !in hidden && (ink.tool == InkTool.TEXT || ink.tool == InkTool.TABLE) && !ink.locked &&
                                    ink.hitByEraser(p, p, pageSize.width, pageSize.height, 0f)
                            }
                            onTextTap(viewport.normalized(start.point()), hit)
                        }
                    }
                    else if (handlePreview != null || (tool == EditorTool.SHAPE && pickedShape)) {
                        handlePreview?.let { notes.replaceShape(it.first, it.second) }
                    }
                    // A shape needs a real drag; a tap leaves a single point and is discarded.
                    else if (tool == EditorTool.LASER) active?.let { laserTrails = laserTrails + it }
                    else active?.let { preview ->
                        // Tapping the page to end a selection: clear it, without a dot of ink.
                        if (deselectTap) {
                            val first = preview.points.first()
                            val tap = preview.points.all { (screenOf(it.x, it.y) - screenOf(first.x, first.y)).getDistance() < 8f * density }
                            if (tap) {
                                if (notes.placedSelectionActive) notes.dismissPlacedSelection(tool) else notes.select(emptySet())
                                return@let
                            }
                        }
                        val drawn = if (preview.studyTapeShape == StudyTapeShape.FREEFORM)
                            preview.copy(points = closeFreeformTape(preview.points, pageSize)) else preview
                        if (drawn.isAreaTape && drawn.points.size < 4) return@let
                        val freehand = tool == EditorTool.PEN && !holdCompleted && strokeEdge == null && drawn.tool == InkTool.PEN
                        // Scribble to erase: a quick back-and-forth over writing crosses it out instead of adding ink.
                        if (freehand && !drawn.penStyle.isBrush && notes.scribbleToErase && isScribble(drawn.points, pageSize)) {
                            if (notes.scratchOut(drawn.points, drawn.width / 2)) return@let
                        }
                        // Commit a curve completed during the hold exactly as previewed.
                        val ink = if (freehand)
                            drawn.copy(points = stabilizeStroke(drawn.points, activeStabilization)) else drawn
                        // Auto shapes: clean up pen strokes that look like a line or geometric shape.
                        val recognized = if (freehand && notes.autoShapes) {
                            completePenShape(ink, pageSize, gestureSnapOptions(), held = false)
                        } else null
                        (recognized ?: ink).takeIf { !it.tool.isShape || it.points.size > 1 }?.let {
                            notes.add(it)
                            // "Write by hand" into a text box: the stroke waits to be turned into typed words.
                            notes.onPenStroke(notes.document.strokes.lastIndex)
                            // A new shape stays selected, so its handles and menu appear right away (the star's
                            // points can be changed at once, as in Notewise). The tool stays the same: with the pen,
                            // the next stroke away from the handles just writes and drops the selection.
                            if (it.shape != null && (tool != EditorTool.PEN || notes.autoEditPenShape))
                                notes.select(setOf(notes.document.strokes.lastIndex))
                        }
                    }
                }
                cancelInk()
            }
            try {
                awaitPointerEventScope {
                    while (true) {
                        // While a pen stroke is held still, wait only until the hold-to-shape deadline.
                        val canHold = when (tool) {
                            EditorTool.PEN -> notes.holdToShape || notes.circleToLasso
                            EditorTool.HIGHLIGHTER -> notes.holdHighlighter && !notes.straightHighlighter
                            EditorTool.TAPE -> notes.tapeShape == StudyTapeShape.LINE && notes.tapeLineMode == TapeLineMode.HOLD
                            else -> false
                        }
                        val holdWait = active?.takeIf {
                            canHold && !holdCompleted && strokeEdge == null && pointer != null && !it.tool.isShape && it.points.size >= 4
                        }?.let { holdDeadline?.minus(SystemClock.uptimeMillis()) }
                        val event = when {
                            holdWait == null -> awaitPointerEvent()
                            holdWait <= 0L -> null
                            else -> withTimeoutOrNull(holdWait) { awaitPointerEvent() }
                        }
                        if (event == null) {
                            // A rejected stroke gets another attempt only after the pen moves again.
                            holdDeadline = null
                            active?.let { ink ->
                                if (tool == EditorTool.TAPE) {
                                    val start = ink.points.first(); val end = ink.points.last()
                                    if (kotlin.math.hypot((end.x - start.x) * pageSize.width, (end.y - start.y) * pageSize.height) >= MIN_RECOGNIZED_SIZE) {
                                        active = ink.copy(points = straightTapePoints(start, end, pageSize, gestureSnapOptions()))
                                        holdCompleted = true
                                    }
                                    return@let
                                }
                                val enclosed = if (tool == EditorTool.PEN && notes.circleToLasso)
                                    circleLassoSelection(gestureStrokes, ink.points, pageSize, notes.selectionOptions) else emptySet()
                                if (enclosed.isNotEmpty()) {
                                    notes.select(enclosed)
                                    circleSelection = true
                                    // As in Notewise: the circled content is selected and the lasso takes over,
                                    // so it can be moved straight away.
                                    onToolChange(EditorTool.LASSO)
                                    active = null
                                    holdCompleted = true
                                    return@let
                                }
                                if (tool == EditorTool.PEN) {
                                    if (!notes.holdToShape) return@let
                                    completePenShape(ink, pageSize, gestureSnapOptions(), held = true)?.let {
                                        activeStabilization = 0
                                        active = it
                                        holdCompleted = true
                                    }
                                    return@let
                                }
                                if (tool == EditorTool.HIGHLIGHTER) {
                                    completeHighlighterShape(ink, pageSize, gestureSnapOptions())?.let {
                                        active = it
                                        holdCompleted = true
                                    }
                                }
                            }
                            continue
                        }
                        // Never claim a stream that started in the editor, including its handwriting margin.
                        // Do this before palm rejection and S Pen-only navigation, without consuming events.
                        val handwriting = android.os.Build.VERSION.SDK_INT >= 34
                        event.changes.filter { change -> !change.previousPressed && change.pressed &&
                            startsInTextEditor(change.position.point(), currentEditorBounds,
                                if (handwriting && change.type == PointerType.Stylus) 10f * density else 0f,
                                if (handwriting && change.type == PointerType.Stylus) 40f * density else 0f)
                        }.forEach { editorPointers += it.id }
                        val editorOwned = event.changes.any { it.id in editorPointers }
                        editorPointers.retainAll(event.changes.filter { it.pressed }.map { it.id }.toSet())
                        if (editorOwned || pointer == null && event.changes.any { it.isConsumed }) {
                            touchTaps.reset()
                            cancelInk()
                            continue
                        }
                        // Hover events count too, so a palm landing while the pen approaches is ignored.
                        if (event.changes.any { it.type == PointerType.Stylus }) lastStylus = SystemClock.uptimeMillis()
                        val palmGuard = notes.palmRejection && SystemClock.uptimeMillis() - lastStylus < PALM_WINDOW_MS
                        if (notes.drawingInstruments.isNotEmpty() && isCurrent) {
                            val fingers = event.changes.filter { it.pressed && it.type == PointerType.Touch }
                            val held = instrument
                            if (held != null) {
                                if (fingers.isEmpty()) { instrument = null; movingInstrument = null; continue }
                                val moved = fingers.filter { it.previousPressed }
                                fun transform(shift: Offset, turn: Float = 0f, factor: Float = 1f) {
                                    val dx = shift.x / (viewport.scale * pageSize.width)
                                    val dy = shift.y / (viewport.scale * pageSize.height)
                                    notes.transformInstrument(held, dx, dy, turn, factor)
                                }
                                if (moved.size >= 2) {
                                    val a = moved[0]; val b = moved[1]
                                    val before = b.previousPosition - a.previousPosition
                                    val after = b.position - a.position
                                    val turn = Math.toDegrees(kotlin.math.atan2(after.y.toDouble(), after.x.toDouble()) -
                                        kotlin.math.atan2(before.y.toDouble(), before.x.toDouble())).toFloat()
                                    val factor = if (before.getDistance() > 1f) after.getDistance() / before.getDistance() else 1f
                                    transform(((a.position + b.position) - (a.previousPosition + b.previousPosition)) / 2f, turn, factor)
                                } else if (moved.size == 1) transform(moved[0].position - moved[0].previousPosition)
                                fingers.forEach { it.consume() }
                                continue
                            }
                            val finger = event.changes.firstOrNull { it.changedToDown() && it.type == PointerType.Touch }
                            if (finger != null && pointer == null && fingers.size == 1 && !palmGuard &&
                                event.changes.none { it.type == PointerType.Stylus && it.pressed }) {
                                val at = viewport.toPage(finger.position.point())
                                instrument = notes.drawingInstruments.lastOrNull { it.contains(at, pageSize) }?.kind
                                if (instrument != null) {
                                    touchTaps.reset()
                                    cancelInk()
                                    movingInstrument = instrument
                                    finger.consume()
                                    continue
                                }
                            }
                        }
                        val touches = event.changes.filter { it.pressed && it.type == PointerType.Touch }
                        val newPen = event.changes.firstOrNull { it.type == PointerType.Stylus && it.changedToDown() }
                        if (pageIndex != null && (newPen != null || pointer != null && pointerType == PointerType.Stylus)) {
                            touches.forEach { it.consume() }
                        }
                        if (pageIndex != null && palmGuard && touches.size == 1 && pointer == null && newPen == null) {
                            touches.forEach { it.consume() }
                            continue
                        }
                        // At fit zoom, let the surrounding page list handle single-finger scrolling.
                        if (newPen == null && pointer == null && !palmGuard &&
                            tool in setOf(EditorTool.PEN, EditorTool.HIGHLIGHTER, EditorTool.TAPE, EditorTool.HAND)) {
                            if (touches.size > 1) { fingerTape = null; stickyEditStart = null; lastStickyEditTap = null }
                            val touch = event.changes.firstOrNull { it.type == PointerType.Touch }
                            if (touch != null && touches.size <= 1) {
                                if (!touch.previousPressed && touch.pressed) {
                                    val strokes = (pageIndex?.let { notes.notebook.pages.getOrNull(it) } ?: notes.document).strokes
                                    val point = viewport.toPage(touch.position.point())
                                    val hidden = hiddenByFoldedStickies(strokes)
                                    val index = strokes.indices.lastOrNull { i -> i !in hidden && strokes[i].isStudyTape && !strokes[i].locked &&
                                        strokes[i].hitByEraser(point, point, pageSize.width, pageSize.height, 0f) }
                                    fingerTape = index?.let { it to strokes[it] }; fingerTapeStart = touch.position
                                    if (stylusOnly && tool in setOf(EditorTool.PEN, EditorTool.HIGHLIGHTER)) {
                                        stickyEditStart = touch.position to touch.uptimeMillis
                                    }
                                }
                                if ((touch.position - fingerTapeStart).getDistance() > 12f * density) fingerTape = null
                                if ((touch.position - fingerTapeStart).getDistance() > 8f * density) stickyEditStart = null
                                if (touch.previousPressed && !touch.pressed) {
                                    val strokes = (pageIndex?.let { notes.notebook.pages.getOrNull(it) } ?: notes.document).strokes
                                    val start = stickyEditStart
                                    if (fingerTape == null && start != null && !touch.isConsumed) {
                                        val fold = stickyUnder(touch.position, strokes)?.takeIf { (i, part) ->
                                            part == StickyBarPart.FOLD && !strokes[i].locked &&
                                                touch.uptimeMillis - start.second < configuration.longPressTimeoutMillis
                                        }
                                        if (fold != null) {
                                            pageIndex?.let(notes::activateCanvasPage)
                                            notes.toggleStickyFold(fold.first)
                                            stickyEditStart = null
                                            lastStickyEditTap = null
                                        }
                                        if (fold != null || tryStickyDoubleTap(touch, strokes)) {
                                            touchTaps.reset()
                                            navigating = false
                                            touch.consume()
                                            continue
                                        }
                                    }
                                    stickyEditStart = null
                                    val taped = fingerTape
                                    fingerTape = null
                                    if (taped != null) {
                                        val (index, ink) = taped
                                        pageIndex?.let(notes::activateCanvasPage)
                                        if (notes.document.strokes.getOrNull(index) == ink) notes.toggleStudyTape(index)
                                        touchTaps.reset()
                                    }
                                    if (taped != null && (stylusOnly || tool == EditorTool.HAND)) { touch.consume(); continue }
                                }
                            }
                        }
                        if (pointer == null && newPen == null && !palmGuard && (stylusOnly || tool == EditorTool.HAND) &&
                            (notes.doubleTapZoom || notes.fingerUndoRedo)) {
                            val tap = touchTaps.update(event.changes, 10f * density, configuration.doubleTapMinTimeMillis,
                                configuration.doubleTapTimeoutMillis) { viewport.contains(it.point()) }
                            val acted = when {
                                tap == null -> false
                                tap.fingers == 1 && notes.doubleTapZoom && !notes.zoomLocked -> {
                                    pageIndex?.let(notes::activateCanvasPage)
                                    val at = tap.position.point()
                                    val currentZoom = sharedZoom?.zoom ?: viewport.zoom
                                    val zoom = if (currentZoom > 1.05f) 1f else 2f
                                    if (sharedZoom != null) {
                                        val focus = tap.position + pageOrigin - sharedZoom.origin
                                        sharedZoom.transform(focus, focus, zoom / currentZoom)
                                    } else viewport = viewport.transform(at, at, zoom / currentZoom)
                                    true
                                }
                                tap.fingers in 2..3 && notes.fingerUndoRedo && tool != EditorTool.HAND -> {
                                    pageIndex?.let(notes::activateCanvasPage)
                                    if (tap.fingers == 2) notes.undo() else notes.redo()
                                    true
                                }
                                else -> false
                            }
                            if (acted) {
                                navigating = false
                                event.changes.forEach { it.consume() }
                                continue
                            }
                        } else touchTaps.reset()
                        if (tool == EditorTool.HAND && !palmGuard) {
                            val press = event.changes.firstOrNull { !it.previousPressed && it.pressed }
                            if (event.changes.count { it.pressed } > 1) readingTap = null
                            else if (press != null) readingTap = ReadingTap(press.id, press.position, press.uptimeMillis)
                            readingTap?.let { tap ->
                                val change = event.changes.firstOrNull { it.id == tap.pointer }
                                if (change == null || change.isConsumed || (change.position - tap.position).getDistance() >= 8f * density) readingTap = null
                                else if (!change.pressed) {
                                    readingTap = null
                                    if (change.uptimeMillis - tap.uptime < configuration.longPressTimeoutMillis && viewport.contains(tap.position.point())) {
                                        val page = pageIndex?.let { notes.notebook.pages.getOrNull(it) } ?: notes.document
                                        // Reading mode: a tap on a file card opens the file.
                                        val card = page.fileCardAt(viewport.normalized(tap.position.point()))?.let(page.strokes::get)
                                        if (card != null) {
                                            navigating = false
                                            change.consume()
                                            notes.openAttachedFile(card)
                                        }
                                        else page.readingLinkAt(viewport.normalized(tap.position.point()))?.let { link ->
                                            navigating = false
                                            change.consume()
                                            onOpenLink(link)
                                        }
                                    }
                                }
                            }
                            if (event.changes.any { it.previousPressed && !it.pressed && it.isConsumed }) continue
                        }
                        if (pageIndex != null && newPen == null && touches.size <= 1 && pointer == null &&
                            viewport.zoom <= 1.05f && (tool == EditorTool.HAND || stylusOnly)) {
                            navigating = false
                            continue
                        }
                        if (tool == EditorTool.HAND && touches.size < 2) {
                            val touch = event.changes.firstOrNull { it.pressed }
                            if (touch != null) {
                                if (!navigating) startSwipe()
                                navigating = true
                                if (touch.previousPressed) {
                                    viewport = viewport.transform(touch.previousPosition.point(), touch.position.point(), 1f)
                                    val movement = touch.position - touch.previousPosition
                                    swipe.move(movement.x, movement.y, 1f)
                                }
                                touch.consume()
                            } else if (navigating) { finishSwipe(); navigating = false }
                            continue
                        }
                        if (newPen != null && !(pointer != null && pointerType == PointerType.Stylus)) {
                            cancelInk()
                            navigating = false
                        }
                        // An active stylus owns the canvas: incidental fingers cannot zoom it.
                        if (newPen == null && !(pointer != null && pointerType == PointerType.Stylus) && touches.size >= 2) {
                            cancelInk()
                            if (sharedZoom != null) continue
                            if (pageIndex != null && notes.zoomLocked && viewport.zoom <= 1.05f) {
                                navigating = false
                                continue
                            }
                            if (!navigating) startSwipe()
                            navigating = true
                            val pair = touches.filter { it.previousPressed }
                            if (pair.size >= 2 && event.changes.none { it.pressed != it.previousPressed } && pair.none { it.isConsumed }) {
                                val a = pair[0]
                                val b = pair[1]
                                val oldCenter = (a.previousPosition + b.previousPosition) / 2f
                                val center = (a.position + b.position) / 2f
                                val oldDistance = (a.previousPosition - b.previousPosition).getDistance()
                                val distance = (a.position - b.position).getDistance()
                                val factor = if (notes.zoomLocked) 1f else pinchFactor(oldDistance, distance, configuration.touchSlop * 2f)
                                val zoomFactor = swipe.move(center.x - oldCenter.x, center.y - oldCenter.y, factor)
                                viewport = viewport.transform(oldCenter.point(), center.point(), zoomFactor)
                            }
                            touches.forEach { it.consume() }
                            continue
                        }
                        // In S Pen only mode a single finger cannot draw, so it pans and swipes pages instead.
                        if (stylusOnly && newPen == null && pointer == null && touches.size == 1) {
                            if (!navigating) startSwipe()
                            navigating = true
                            val finger = touches.single()
                            if (finger.previousPressed && !finger.isConsumed) {
                                viewport = viewport.transform(finger.previousPosition.point(), finger.position.point(), 1f)
                                val move = finger.position - finger.previousPosition
                                swipe.move(move.x, move.y, 1f)
                            }
                            finger.consume()
                            continue
                        }
                        if (navigating && newPen == null) {
                            // Lifting one finger after a pinch must not start an accidental stroke.
                            if (touches.isEmpty()) {
                                navigating = false
                                finishSwipe()
                            }
                            touches.forEach { it.consume() }
                            continue
                        }
                        if (pointer == null) {
                            val down = newPen ?: event.changes.firstOrNull {
                                it.changedToDown() && (!stylusOnly || it.type == PointerType.Stylus) &&
                                    !(palmGuard && it.type == PointerType.Touch)
                            } ?: continue
                            if (pageIndex != null && pageIndex !in notes.notebook.pages.indices) continue
                            if (!viewport.contains(down.position.point())) continue
                            pageIndex?.let(notes::activateCanvasPage)
                            // A gesture keeps the edge it started on, even where tools overlap.
                            strokeEdge = if (tool == EditorTool.PEN || tool == EditorTool.HIGHLIGHTER) {
                                nearestInstrumentEdge(notes.drawingInstruments, viewport.toPage(down.position.point()),
                                    pageSize, 28f * density / viewport.scale)
                            } else null
                            measuringWithInstrument = strokeEdge != null
                            measuringArc = strokeEdge?.takeIf { it.instrument.kind == InstrumentKind.PROTRACTOR && it.edge == PROTRACTOR_ARC }?.instrument?.protractor
                            activeStabilization = if (tool == EditorTool.PEN && strokeEdge == null) notes.stabilization else 0
                            holdCompleted = false
                            circleSelection = false
                            pointer = down.id
                            pointerType = down.type
                            previous = down.position
                            holdAnchor = down.position
                            holdDeadline = SystemClock.uptimeMillis() + HOLD_TO_SHAPE_MS
                            gestureStrokes = notes.document.strokes
                            val tape = if (!erasing && tool in setOf(EditorTool.TAPE, EditorTool.PEN, EditorTool.HIGHLIGHTER)) {
                                val point = viewport.toPage(previous.point())
                                val hidden = hiddenByFoldedStickies(gestureStrokes)
                                gestureStrokes.indices.lastOrNull { i -> i !in hidden && gestureStrokes[i].isStudyTape && !gestureStrokes[i].locked &&
                                    gestureStrokes[i].hitByEraser(point, point, pageSize.width, pageSize.height, 0f) }
                            } else null
                            if (tape != null) { tapeTap = tape; dragStart = previous }
                            else if (tool == EditorTool.LASSO) {
                                startLasso(previous)
                                if (!notes.clipping && !notes.lassoScreenshot) stickyEditStart = down.position to down.uptimeMillis
                            }
                            else if (erasing) eraseBetween(previous, previous)
                            else if ((tool == EditorTool.SHAPE || tool == EditorTool.PEN || tool == EditorTool.HIGHLIGHTER) &&
                                startRotateKnob(previous)) Unit
                            else if ((tool == EditorTool.SHAPE || tool == EditorTool.PEN || tool == EditorTool.HIGHLIGHTER) &&
                                startHandleEdit(previous)) Unit
                            else if ((tool == EditorTool.PEN || tool == EditorTool.HIGHLIGHTER) &&
                                stickyFoldAt(previous)?.also { stickyTap = it; dragStart = previous } != null) Unit
                            else if ((tool == EditorTool.PEN || tool == EditorTool.HIGHLIGHTER) &&
                                notes.selection.any { gestureStrokes.getOrNull(it)?.isContainer == true } && startFrameHandle(previous)) Unit
                            else if ((tool == EditorTool.PEN || tool == EditorTool.HIGHLIGHTER) && stickyUnder(previous)?.also { (index, part) ->
                                    dragStart = previous
                                    if (gestureStrokes[index].locked) {
                                        notes.selectStickyHeader(index)
                                        stickyTap = index // Consume the gesture; a locked note is never moved or folded.
                                    }
                                    else if (part == StickyBarPart.FOLD) stickyTap = index
                                    else {
                                        // Dragging a sticky note's top bar moves the note and its writing.
                                        notes.select(setOf(index))
                                        drag = SelectionDrag(resize = false)
                                    }
                                } != null) Unit
                            else if (tool == EditorTool.SHAPE) {
                                val p = viewport.toPage(previous.point())
                                val hidden = hiddenByFoldedStickies(gestureStrokes)
                                val hit = gestureStrokes.indices.lastOrNull { i ->
                                    val ink = gestureStrokes[i]
                                    i !in hidden && ink.shape != null && notes.selectionOptions.accepts(ink) &&
                                        ink.copy(locked = false).hitByEraser(p, p, pageSize.width, pageSize.height, 12f * density / viewport.scale)
                                }
                                val alreadySelected=hit!=null && hit in notes.selection
                                shapeAnchorStart=if(hit!=null && !alreadySelected && notes.shapeSnapAlign && !stylusSnapDisabled && shapeKind in setOf(ShapeKind.LINE,ShapeKind.ARROW,ShapeKind.VECTOR)) {
                                    val snap=snapShapePoint(pageSize.normalized(p),gestureStrokes,emptySet(),
                                        8f*density/viewport.scale/pageSize.width,8f*density/viewport.scale/pageSize.height,pageSize, paper = paperGrid)
                                    snap.point.takeIf {snap.guideX!=null && snap.guideY!=null}
                                } else null
                                pickedShape = hit != null
                                notes.select(hit?.let { setOf(it) } ?: emptySet())
                                if (hit != null && !gestureStrokes[hit].locked) {
                                    dragStart = previous
                                    drag = SelectionDrag(resize = false)
                                } else if (!pickedShape) {
                                    val aligned=shapeAligned(pageSize.normalized(p))
                                    shapeStart = InkPoint(aligned.x*pageSize.width,aligned.y*pageSize.height)
                                    val spec = shapeSpecFromFrame(shapeKind, listOf(controlPoint(shapeStart,pageSize), controlPoint(shapeStart,pageSize)),
                                        shapeRotation, startDetail(shapeKind, shapeDetail), shapeCorners, pageSize = pageSize)
                                    active = notes.shapeStyle.apply(Ink(spec.outline(notes.shapeStyle.width,pageSize), color, notes.shapeStyle.width,
                                        InkTool.SHAPE, spec),pageSize)
                                }
                            }
                            else if (tool == EditorTool.TEXT) textTap = previous
                            else active = run {
                                deselectTap = (tool == EditorTool.PEN || tool == EditorTool.HIGHLIGHTER) && notes.selection.isNotEmpty()
                                if (tool == EditorTool.LASER) {
                                Ink(listOf(inkPoint(down, true)), 0xFFFF364D.toInt(), 5f)
                            } else if (tool == EditorTool.TAPE) {
                                val point = inkPoint(down, true)
                                tapeStart = if (notes.tapeShape.frameKind != null) shapeAligned(point) else point
                                studyTape(listOf(tapeStart), notes.tapeColor, notes.tapeWidth, notes.tapePattern, notes.tapeShape)
                            } else if (tool == EditorTool.HIGHLIGHTER) {
                                Ink(listOf(inkPoint(down, true)), highlighterColor, highlighterWidth(penWidth), InkTool.HIGHLIGHTER,
                                    highlighterSquareTip = notes.highlighterSquareTip)
                            } else Ink(listOf(inkPoint(down, true)), color, penWidth * 2f * notes.penStyle.widthScale, penStyle = notes.penStyle, lineStyle = notes.penLineStyle)
                            }
                            down.consume()
                            continue
                        }
                        val change = event.changes.firstOrNull { it.id == pointer }
                        if (change == null || change.isConsumed) {
                            cancelInk()
                            continue
                        }
                        // Dragging a fold button or a folded note's circle moves the note instead of folding it.
                        stickyTap?.let { fold ->
                            if ((change.position - dragStart).getDistance() > 12f * density && gestureStrokes.getOrNull(fold)?.locked == false) {
                                stickyTap = null
                                lasso = null
                                stickyEditStart = null
                                notes.select(setOf(fold))
                                drag = SelectionDrag(resize = false)
                            }
                        }
                        if (tool == EditorTool.LASSO) {
                            if (stickyEditStart?.let { (change.position - it.first).getDistance() > 8f * density } == true) stickyEditStart = null
                            if (!change.pressed && tryStickyDoubleTap(change, gestureStrokes)) {
                                change.consume()
                                cancelInk()
                                continue
                            }
                            updateLasso(change.position)
                        }
                        else if (erasing) eraseBetween(previous, change.position)
                        else if (stickyTap != null || tapeTap != null) Unit
                        else if (tool == EditorTool.TAPE && notes.tapeShape.frameKind != null) active = active?.let { ink ->
                            val kind = requireNotNull(notes.tapeShape.frameKind)
                            val from = InkPoint(tapeStart.x * pageSize.width, tapeStart.y * pageSize.height)
                            val to = viewport.toPage(change.position.point())
                            val snapped = snapShapeEnd(kind, from, to, gestureSnapOptions(shape = true))
                            ink.copy(points = framedTapeOutline(kind, tapeStart, shapeAligned(pageSize.normalized(snapped)), pageSize))
                        }
                        else if(tool==EditorTool.SHAPE && shapeAnchorStart!=null && (change.position-dragStart).getDistance()>4f*density) {
                            val anchor=requireNotNull(shapeAnchorStart)
                            shapeStart=InkPoint(anchor.x*pageSize.width,anchor.y*pageSize.height)
                            shapeAnchorStart=null;pickedShape=false;drag=null;notes.select(emptySet())
                            val angled=snapShapeEnd(shapeKind,shapeStart,viewport.toPage(change.position.point()),gestureSnapOptions(shape = true))
                            val end=shapeAligned(pageSize.normalized(angled))
                            val spec=shapeSpecFromFrame(shapeKind,listOf(controlPoint(shapeStart,pageSize),end),
                                shapeRotation,startDetail(shapeKind,shapeDetail),shapeCorners,pageSize=pageSize)
                            active=notes.shapeStyle.apply(Ink(spec.outline(notes.shapeStyle.width,pageSize),color,notes.shapeStyle.width,InkTool.SHAPE,spec),pageSize)
                        }
                        else if (editingHandle != null || drag != null) updateLasso(change.position)
                        else if (tool == EditorTool.SHAPE && pickedShape) Unit
                        else if (tool == EditorTool.TEXT) Unit
                        else if (tool == EditorTool.SHAPE) active = active?.let { ink ->
                            val angled = snapShapeEnd(shapeKind, shapeStart, viewport.toPage(change.position.point()), gestureSnapOptions(shape = true))
                            val aligned=shapeAligned(pageSize.normalized(angled))
                            val end=InkPoint(aligned.x*pageSize.width,aligned.y*pageSize.height)
                            val spec = shapeSpecFromFrame(shapeKind, listOf(controlPoint(shapeStart,pageSize), controlPoint(end,pageSize)),
                                shapeRotation, startDetail(shapeKind, shapeDetail), shapeCorners, pageSize = pageSize)
                            notes.shapeStyle.apply(ink.copy(shape = spec), pageSize)
                        }
                        else {
                            if ((change.position - holdAnchor).getDistance() > HOLD_SLOP_DP * density ||
                                holdDeadline == null && change.position != previous) {
                                holdAnchor = change.position
                                holdDeadline = SystemClock.uptimeMillis() + HOLD_TO_SHAPE_MS
                            }
                            // After hold-to-shape the stroke is final until the pen lifts.
                            active = active?.let {
                                if (it.tool.isShape || holdCompleted) it
                                else if (tool == EditorTool.TAPE && notes.tapeShape == StudyTapeShape.LINE &&
                                    notes.tapeLineMode == TapeLineMode.ALWAYS)
                                    it.copy(points = straightTapePoints(it.points.first(), inkPoint(change, false), pageSize, gestureSnapOptions()))
                                else if (tool == EditorTool.HIGHLIGHTER && notes.straightHighlighter) it.copy(points = listOf(it.points.first(), inkPoint(change, false)))
                                else it.copy(points = it.points + samples(change, it.points.last().pressure))
                            }
                        }
                        previous = change.position
                        change.consume()
                        // End at the paper edge instead of creating streaks along its border.
                        if (!change.pressed || (!erasing && tool != EditorTool.LASSO && tool != EditorTool.SHAPE && !viewport.contains(change.position.point()))) finishInk()
                    }
                }
            } finally {
                cancelInk()
                movingInstrument = null
            }
        }) {
        val drawStart = System.nanoTime()
        val view = viewport.resized(size.width, size.height)
        val right = view.left + pageSize.width * view.scale
        val bottom = view.top + pageSize.height * view.scale
        val previewing = drag != null || erased.isNotEmpty() || fragments.isNotEmpty() ||
            handlePreview != null || imageOpacityPreview != null || selectionOpacityPreview != null || shapeOpacityPreview != null ||
            cropSource != null || (isCurrent && hiddenIndex != null)
        val region = if (visiblePageCache == null) Rect(0f, 0f, size.width, size.height)
            else visibleCanvas?.intersect(Rect(0f, 0f, size.width, size.height)) ?: return@Canvas
        if (region.width <= 0f || region.height <= 0f) return@Canvas
        val useLayer = !previewing && drawContext.canvas.nativeCanvas.isHardwareAccelerated
        val nativePdf = canvasDocument.pdfSource() != null
        val cached = if (!nativePdf && !previewing && !useLayer && visiblePageCache == null)
            pageCache.obtain(canvasDocument, view, size.width.toInt(), size.height.toInt(), this, layoutDirection) else null
        // The PDF is already a cached bitmap. Let the clipped screen canvas scale it once, and
        // composite any annotation over it there instead of resampling it into every software tile.
        val rasterBackground = canvasDocument.strokes.firstOrNull()?.let { it.isBackground && it.tool == InkTool.IMAGE } == true
        // In continuous view a PDF page that is not decoded yet is decoded in the background; the sheet shows
        // its paper and annotations until then instead of blocking this frame. Reading the decode version
        // here makes the sheet draw again once the image is ready.
        val backgroundPending = rasterBackground && (useLayer || !nativePdf && visiblePageCache != null) && decodedImageVersion.intValue >= 0 &&
            cachedImageBitmap(canvasDocument.strokes[0].image) == null
        if (backgroundPending) prefetchImageBitmap(canvasDocument.strokes[0].image)
        val tiles = if (!previewing && !useLayer && !rasterBackground)
            visiblePageCache?.obtain(canvasDocument, view, region, this, layoutDirection) else null
        val hasCache = useLayer || cached != null || tiles != null
        clipRect(region.left, region.top, region.right, region.bottom) {
            if (nativePdf && useLayer) {
                drawRect(Color.White, Offset(view.left, view.top), Size(pageSize.width * view.scale, pageSize.height * view.scale))
                drawPageInk(canvasDocument.strokes.first { it.isBackground }, view)
            }
            if (useLayer) committedLayer.draw(this, canvasDocument, view, backgroundPending)
            else if (cached != null) drawImage(cached)
            else if (tiles != null) tiles.forEach { drawImage(it.image, dstOffset = it.offset) }
            else drawRect(Color(canvasDocument.paperStyle.color), Offset(view.left, view.top), Size(pageSize.width * view.scale, pageSize.height * view.scale))
            clipRect(view.left, view.top, right, bottom) {
                if (!hasCache) drawPageTemplate(canvasDocument.template, view, canvasDocument.paperStyle)
                fun drawInk(ink: Ink) = drawPageInk(ink, view)
                fun screen(x: Float, y: Float) =
                    view.toScreen(InkPoint(x * pageSize.width, y * pageSize.height)).let { Offset(it.x, it.y) }
                val selection = canvasSelection
                val box = selectionBounds(canvasDocument.strokes, selection)
                val move = drag
                // Use the committed geometry rules too, including folded paper and its hidden contents.
                val foldedSelection = selection.any { canvasDocument.strokes[it].isFoldedSticky }
                val hasConnectors = (move != null || handlePreview != null) &&
                    canvasDocument.strokes.any { it.shape?.connector != null }
                val transformed = when {
                    move == null && hasConnectors && handlePreview != null -> canvasDocument.replace(mapOf(handlePreview!!))
                    move == null -> null
                    move.rotate -> canvasDocument.rotateObjects(selection, move.degrees)
                    !foldedSelection && !hasConnectors -> null
                    move.target != null && move.edge >= 0 -> canvasDocument.resizeContainers(selection, move.target)
                    move.target != null -> canvasDocument.resizeObjects(selection, move.target)
                    else -> canvasDocument.transform(selection, move.dx, move.dy, move.scale)
                }
                // Writing on folded sticky notes is hidden until the note is opened again.
                val folded = if (!hasCache) hiddenByFoldedStickies(canvasDocument.strokes) else emptySet()
                if (!hasCache) canvasDocument.strokes.forEachIndexed { index, ink ->
                    if (index in erased || index in folded || (isCurrent && index == hiddenIndex)) return@forEachIndexed
                    if (index == 0 && backgroundPending) return@forEachIndexed
                    fragments[index]?.let { parts -> parts.forEach(::drawInk); return@forEachIndexed }
                    // While dragging, selected strokes are drawn at their previewed position.
                    if (cropSource != null && index == croppingIndex) drawInk(cropSource)
                    else if (handlePreview?.first == index) drawInk(handlePreview!!.second)
                    else if (pageIndex != null && move != null && move.transferPage != -1 && index in selection) Unit
                    else if (transformed != null && (index in selection || ink.shape?.connector != null)) drawInk(transformed.strokes.getOrElse(index) { ink })
                    else if (move?.target != null && box != null && index in selection) {
                        if (move.edge < 0) drawInk(ink.mapped(box, move.target))
                        else if (ink.isContainer && !ink.isFoldedSticky) drawInk(ink.mapped(box, move.target).let {
                            if (ink.tool == InkTool.TABLE) it.copy(width = ink.width) else it
                        }) else drawInk(ink)
                    }
                    else if (move != null && !move.rotate && box != null && index in selection)
                        drawInk(ink.transformed(box, move.scale, move.dx, move.dy))
                    else {
                        val imagePreview = imageOpacityPreview?.takeIf { it.first == index }
                        val opacityPreview = selectionOpacityPreview?.takeIf { index in selection }
                        val shapePreview = shapeOpacityPreview?.takeIf { it.first == index && index in selection }
                        drawInk(when {
                            shapePreview != null -> shapePreview.second
                            imagePreview != null -> ink.copy(opacity = imagePreview.second)
                            opacityPreview != null -> ink.withSelectionOpacity(opacityPreview)
                            else -> ink
                        })
                    }
                }
                if (isCurrent && notes.zoomWriting) {
                    val window = notes.writingWindow
                    val a = screen(window.minX, window.minY); val b = screen(window.maxX, window.maxY)
                    drawRect(SelectionColor, a, Size(b.x - a.x, b.y - a.y),
                        style = Stroke(1.5f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f * density, 4f * density))))
                }
                laserTrails.forEach { drawLaser(it, view, laserFade.value) }
                active?.let { if (tool == EditorTool.LASER) drawLaser(it, view, 1f) else drawInk(if (it.tool == InkTool.PEN && it.shape == null)
                    it.copy(points = stabilizeStroke(it.points, activeStabilization)) else it) }
                val dashes = PathEffect.dashPathEffect(floatArrayOf(8f * density, 6f * density))
                val magicOutline = if (isCurrent) notes.magicSelectionOutline else null
                val magic = isCurrent && (notes.magicAreaMode || magicOutline != null)
                val outline = magicOutline ?: lasso?.let { selectionPolygon(it, if (notes.clipping) notes.clipRectangle else notes.selectionOptions.rectangle) }
                val path = outline?.takeIf { it.size > 1 }?.let { points ->
                    Path().apply {
                        points.forEachIndexed { i, p -> screen(p.x, p.y).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
                        close()
                    }
                }
                if (magic) {
                    if (path == null) drawRect(Color.Black.copy(alpha = 0.30f))
                    else {
                        clipPath(path, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = 0.30f)) }
                        drawPath(path, SelectionColor.copy(alpha = 0.55f), style = Stroke(5f * density))
                        drawPath(path, Color.White, style = Stroke(1.5f * density))
                    }
                } else if (path != null) {
                    drawPath(path, SelectionColor, style = Stroke(1.5f * density, pathEffect = dashes))
                }
                if (box != null) {
                    val shown = handlePreview?.second?.let { selectionBounds(listOf(it), setOf(0)) }
                        ?: transformed?.let { selectionBounds(it.strokes, selection) }
                        ?: move?.target ?: move?.let { box.scaled(it.scale).translated(it.dx, it.dy) } ?: box
                    val pad = 8f * density
                    val topLeft = screen(shown.minX, shown.minY)
                    val bottomRight = screen(shown.maxX, shown.maxY)
                    val single = selection.singleOrNull()?.let { canvasDocument.strokes.getOrNull(it) }
                    // A single shape shows its own (possibly turned) frame, with the corner handles on it.
                    val previewSingle=selection.singleOrNull()?.let {transformed?.strokes?.getOrNull(it)}
                    val frameShape = (handlePreview?.second ?: previewSingle ?: single)
                        ?.takeIf { (move == null || move.rotate) && !it.locked }?.shape?.takeIf { it.usesFrame() }
                    // Every other selection gets a frame turned with it, around its whole footprint (tape width included).
                    val turnedDegrees = notes.selectionAngle + (if (move?.rotate == true) move.degrees else 0f)
                    // While an end of a line is dragged, the frame goes around the line as previewed.
                    val frameStrokes = transformed?.strokes ?: handlePreview?.let { (i, ink) ->
                        canvasDocument.strokes.toMutableList().also { if (i in it.indices) it[i] = ink }
                    } ?: canvasDocument.strokes
                    val turned = if (frameShape == null) selectionFrame(frameStrokes, selection, pageSize, turnedDegrees) else null
                    val previewMove = move
                    // The frame follows a move or resize preview the same way the objects do.
                    fun previewed(p: InkPoint): InkPoint {
                        if (transformed != null || previewMove == null || previewMove.rotate) return p
                        val target = previewMove.target
                        if (target != null) {
                            val sx = if (box.maxX - box.minX > 1e-6f) (target.maxX - target.minX) / (box.maxX - box.minX) else 1f
                            val sy = if (box.maxY - box.minY > 1e-6f) (target.maxY - target.minY) / (box.maxY - box.minY) else 1f
                            return InkPoint(target.minX + (p.x - box.minX) * sx, target.minY + (p.y - box.minY) * sy)
                        }
                        return InkPoint(box.minX + (p.x - box.minX) * previewMove.scale + previewMove.dx,
                            box.minY + (p.y - box.minY) * previewMove.scale + previewMove.dy)
                    }
                    val turnedCorners = turned?.corners(pad / view.scale)?.map { c ->
                        previewed(InkPoint(c.x / pageSize.width, c.y / pageSize.height)).let { screen(it.x, it.y) }
                    }
                    if (frameShape != null) drawPath(Path().apply {
                        frameShape.frameCorners(pageSize).forEachIndexed { i, c -> screen(c.x, c.y).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
                        close()
                    }, SelectionColor, style = Stroke(1.5f * density, pathEffect = dashes))
                    else if (turnedCorners != null) drawPath(Path().apply {
                        turnedCorners.forEachIndexed { i, c -> if (i == 0) moveTo(c.x, c.y) else lineTo(c.x, c.y) }
                        close()
                    }, SelectionColor, style = Stroke(1.5f * density, pathEffect = dashes))
                    else drawRect(SelectionColor, topLeft - Offset(pad, pad),
                        Size(bottomRight.x - topLeft.x + 2 * pad, bottomRight.y - topLeft.y + 2 * pad),
                        style = Stroke(1.5f * density, pathEffect = dashes))
                    val singleShape = single?.shape != null && tool in setOf(EditorTool.PEN, EditorTool.SHAPE, EditorTool.HIGHLIGHTER)
                    if ((tool == EditorTool.LASSO || singleShape) && selection.none { canvasDocument.strokes[it].locked }) {
                        // Rotate handle above the selection, as in Notewise; shapes show it with the pen and shape tools too.
                        val frameKnob=frameShape?.rotationKnob(pageSize,ROTATE_HANDLE_DP*density/view.scale)
                        val turnedTop = turnedCorners?.let { Offset((it[0].x + it[1].x) / 2, (it[0].y + it[1].y) / 2) }
                        val top = frameKnob?.first?.let {screen(it.x,it.y)} ?: turnedTop ?: Offset((topLeft.x + bottomRight.x) / 2, topLeft.y - pad)
                        val knob = frameKnob?.second?.let {screen(it.x,it.y)}
                            ?: turned?.let { t -> top + Offset(t.upX, t.upY) * (ROTATE_HANDLE_DP * density - pad) }
                            ?: Offset(top.x, topLeft.y - ROTATE_HANDLE_DP * density)
                        drawLine(SelectionColor, top, knob, 1.5f * density)
                        drawCircle(Color.White, 11f * density, knob)
                        drawCircle(SelectionColor, 11f * density, knob, style = Stroke(2f * density))
                        drawArc(SelectionColor, -60f, 270f, false, knob - Offset(5f * density, 5f * density),
                            Size(10f * density, 10f * density), style = Stroke(1.6f * density))
                        if (move?.rotate == true) drawGuideLabel("${move.degrees.roundToInt()}°", knob + Offset(23f * density, 5f * density))
                    }
                    if (shown.canScale && single?.shape == null && selection.none { canvasDocument.strokes[it].locked }) {
                        (turnedCorners ?: selectionCorners(topLeft, bottomRight, pad)).forEach {
                            drawCircle(Color.White, 8f * density, it)
                            drawCircle(SelectionColor, 8f * density, it, style = Stroke(2f * density))
                        }
                    }
                    // Side handles: drag one to make a sticky note or table wider, narrower, taller or shorter.
                    if (selection.any { canvasDocument.strokes[it].let { ink -> ink.isContainer && !ink.isFoldedSticky } } && selection.none { canvasDocument.strokes[it].locked }) {
                        selectionEdges(topLeft, bottomRight, pad).forEachIndexed { i, at ->
                            val along = if (i % 2 == 0) Size(22f * density, 8f * density) else Size(8f * density, 22f * density)
                            val corner = androidx.compose.ui.geometry.CornerRadius(4f * density)
                            drawRoundRect(Color.White, at - Offset(along.width / 2, along.height / 2), along, corner)
                            drawRoundRect(SelectionColor, at - Offset(along.width / 2, along.height / 2), along, corner, style = Stroke(2f * density))
                        }
                    }
                    val editable = handlePreview?.second ?: previewSingle ?: single
                    if ((move == null || move.rotate) && editable?.locked == false) editable.shape?.handles(editable.width,pageSize)?.forEach { handle ->
                        val at = screen(handle.point.x, handle.point.y)
                        drawCircle(Color.White, 7f * density, at)
                        drawCircle(if (handle.index < 0) Color(0xFFE5484D) else SelectionColor,
                            7f * density, at, style = Stroke(2f * density))
                    }
                }
                // "Write by hand": the text box being written into has a dashed outline.
                if (isCurrent) notes.writingInto?.let { canvasDocument.strokes.getOrNull(it) }?.takeIf { it.tool == InkTool.TEXT }?.let { box ->
                    selectionBounds(listOf(box), setOf(0))?.let { b ->
                        val tl = screen(b.minX, b.minY); val br = screen(b.maxX, b.maxY); val pad = 6f * density
                        drawRect(SelectionColor, tl - Offset(pad, pad), Size(br.x - tl.x + 2 * pad, br.y - tl.y + 2 * pad),
                            style = Stroke(1.5f * density, pathEffect = dashes))
                    }
                }
                if (isCurrent && (tool == EditorTool.LASSO || notes.unlockChoices != null))
                    drawLockedMarks(canvasDocument.strokes, view, notes.unlockChoices)
                edgeHold?.let { hold ->
                    // The edge being held to reach the previous or next page.
                    val band = 28f * density
                    drawRect(SelectionColor.copy(alpha = .16f), Offset(0f, if (hold.direction < 0) 0f else size.height - band), Size(size.width, band))
                }
                eraserPosition?.let {
                    drawCircle(Color.Gray, notes.eraserSize * density, it, style = Stroke(1.5f * density))
                }
            }
            if (isCurrent) notes.drawingInstruments.forEach { instrument ->
                when (instrument.kind) {
                    InstrumentKind.PROTRACTOR -> drawProtractor(view, instrument.protractor, density)
                    else -> drawRuler(view, instrument.ruler, density)
                }
            }
            if (isCurrent) {
                val move = drag
                if (move != null) selectionBounds(canvasDocument.strokes, canvasSelection)?.let { box ->
                    val (left, top, right, bottom) = move.target ?: box.translated(move.dx, move.dy)
                    if (!stylusSnapDisabled && move.transferPage == -1)
                        drawAlignmentGuides(view, move.alignmentX, move.alignmentY, move.equalGuides)
                    if (move.resize) drawFrameDimensions(view, objectPoints(left, top, right, bottom))
                    if (move.transferPage >= 0 && pageIndex == null) {
                        // Single-page view: the chosen page is named next to the selection.
                        val a = view.toScreen(InkPoint(left * pageSize.width, top * pageSize.height))
                        val b = view.toScreen(InkPoint(right * pageSize.width, bottom * pageSize.height))
                        drawGuideLabel("Move to page ${move.transferPage + 1}",
                            Offset((a.x + b.x) / 2f, ((a.y + b.y) / 2f).coerceIn(16f * density, size.height - 16f * density)))
                    }
                }
                val preview = handlePreview?.second ?: active?.takeIf { tool != EditorTool.LASER }
                if (preview != null) {
                    if (!stylusSnapDisabled) shapeGuide?.let {
                        drawAlignmentGuides(view, it.alignmentX, it.alignmentY, if (handlePreview != null) handleEqualGuides else EqualGuides())
                    }
                    drawInkMeasurements(preview, view, measuringArc, measuringWithInstrument)
                }
                notes.drawingInstruments.firstOrNull { it.kind == movingInstrument }?.let { instrument ->
                    val center = view.toScreen(InkPoint(instrument.x * pageSize.width, instrument.y * pageSize.height))
                    drawGuideLabel("${(-instrument.angle).roundToInt()}°", Offset(center.x, center.y - 16f * density))
                }
            }
        }
        // Recording time of this frame's drawing commands, for the Drawing stats overlay.
        stats.drawNanos = System.nanoTime() - drawStart
        stats.frames++
    }
    if (notes.showDrawingStats && isCurrent) DrawingStatsOverlay(notes, stats)
    val selectedShape = if (isCurrent) notes.selection.singleOrNull()?.takeIf { canvasDocument.strokes.getOrNull(it)?.let { ink -> ink.shape != null && !ink.locked } == true } else null
    if (selectedShape != null && handlePreview == null && drag == null && tool in SHAPE_MENU_TOOLS) {
        key(selectedShape) {
            ShapeQuickMenu(notes, selectedShape, viewport, onEditShape, onLasso = { onToolChange(EditorTool.LASSO) },
                visible = visibleCanvas, onSaveToLibrary = onSaveToLibrary, onOpenLink = onOpenLink,
                onOpacityPreview = { value -> shapeOpacityPreview = value?.let { selectedShape to it } })
        }
    }
    // Sticky notes can also be selected by their header while the pen is active.
    val selectedSticky = notes.selection.any { canvasDocument.strokes.getOrNull(it)?.tool == InkTool.STICKY }
    // General selections (not a single shape or image, which have their own menus).
    if (isCurrent && (tool == EditorTool.LASSO || circleSelection || selectedSticky) && drag == null && handlePreview == null && croppingIndex == null &&
        notes.selection.isNotEmpty() && selectedShape == null &&
        notes.selection.singleOrNull()?.let { canvasDocument.strokes.getOrNull(it)?.tool == InkTool.IMAGE } != true) {
        SelectionQuickMenu(notes, canvasDocument.strokes, viewport, onSaveToLibrary,
            visible = visibleCanvas, onOpacityPreview = { selectionOpacityPreview = it },
            onWriteOnSticky = { onToolChange(EditorTool.PEN) }, onOpenLink = onOpenLink)
    }
    if (isCurrent && tool == EditorTool.LASSO) notes.unlockOffer?.let { LockedObjectOffer(notes, it, canvasDocument.strokes, viewport) }
    val selectedImage = if (isCurrent) notes.selection.singleOrNull()?.takeIf { canvasDocument.strokes.getOrNull(it)?.tool == InkTool.IMAGE } else null
    if (cropSource != null && croppingIndex != null) {
        InPlaceImageCrop(notes, croppingIndex, viewport, visibleCanvas, onCropFinished)
    } else if (selectedImage != null && handlePreview == null && drag == null && (tool == EditorTool.LASSO || circleSelection)) {
        ImageQuickMenu(notes, selectedImage, viewport, onCrop = { onCropImage(selectedImage) },
            onOpacityPreview = { value -> imageOpacityPreview = value?.let { selectedImage to it } },
            visible = visibleCanvas, onSaveToLibrary = onSaveToLibrary, onOpenLink = onOpenLink)
    }
    // Things placed on the current page in its own coordinates, such as the text being typed.
    if (isCurrent) {
        stickyTextPaper?.let { StickyNoteTextEditor(notes, it) { stickyTextPaper = null } }
        notes.magicSelectionOutline?.let { outline ->
            val screen = outline.map { viewport.toScreen(InkPoint(it.x * pageSize.width, it.y * pageSize.height)) }
            val left = screen.minOf { it.x }.coerceIn(0f, viewport.width)
            val top = screen.minOf { it.y }.coerceIn(0f, viewport.height)
            val right = screen.maxOf { it.x }.coerceIn(0f, viewport.width)
            val bottom = screen.maxOf { it.y }.coerceIn(0f, viewport.height)
            MagicSelectionDialog(notes, IntRect((left + canvasOrigin.x).roundToInt(), (top + canvasOrigin.y).roundToInt(),
                (right + canvasOrigin.x).roundToInt(), (bottom + canvasOrigin.y).roundToInt()))
        }
        key(notes.library.selectedId, notes.notebook.current) {
            VideoCanvasOverlay(canvasDocument, viewport, enabled = drag == null && handlePreview == null && croppingIndex == null,
                live = active?.takeIf { tool != EditorTool.LASER })
        }
        overlay(viewport)
    }
    }
}

/** Selection handle positions, clockwise from the top left, just outside the dashed box. */
/** Middles of the selection's sides: top, right, bottom, left. */
private fun selectionEdges(topLeft: Offset, bottomRight: Offset, pad: Float): List<Offset> {
    val cx = (topLeft.x + bottomRight.x) / 2; val cy = (topLeft.y + bottomRight.y) / 2
    return listOf(Offset(cx, topLeft.y - pad), Offset(bottomRight.x + pad, cy), Offset(cx, bottomRight.y + pad), Offset(topLeft.x - pad, cy))
}

private fun selectionCorners(topLeft: Offset, bottomRight: Offset, pad: Float) = listOf(
    Offset(topLeft.x - pad, topLeft.y - pad), Offset(bottomRight.x + pad, topLeft.y - pad),
    Offset(bottomRight.x + pad, bottomRight.y + pad), Offset(topLeft.x - pad, bottomRight.y + pad))

/** Counters written while drawing; plain fields, so recording them never triggers a redraw. */
internal class DrawStats {
    var drawNanos = 0L
    var frames = 0L
}

@Composable
private fun BoxScope.DrawingStatsOverlay(notes: NoteViewModel, stats: DrawStats) {
    DrawingStatsLabel(stats, notes.document.strokes, notes.lastSaveMillis, notes.lastSavePages)
}

@Composable
internal fun BoxScope.DrawingStatsLabel(stats: DrawStats, strokes: List<Ink>, saveMillis: Long = 0L, savePages: Int = 0) {
    var text by remember { mutableStateOf("") }
    val currentStrokes by rememberUpdatedState(strokes)
    val currentSaveMillis by rememberUpdatedState(saveMillis)
    val currentSavePages by rememberUpdatedState(savePages)
    LaunchedEffect(stats) {
        var lastFrames = stats.frames
        var lastTime = System.nanoTime()
        while (true) {
            delay(500)
            val now = System.nanoTime()
            val fps = (stats.frames - lastFrames) * 1e9 / (now - lastTime)
            lastFrames = stats.frames
            lastTime = now
            text = String.format(Locale.ROOT, "Draw %.1f ms \u00b7 %.0f fps \u00b7 %d strokes \u00b7 %d points \u00b7 Save %d ms (%d pages)",
                stats.drawNanos / 1e6, fps, currentStrokes.size, currentStrokes.sumOf { it.points.size },
                currentSaveMillis, currentSavePages)
        }
    }
    Text(text, Modifier.align(Alignment.TopStart).padding(8.dp)
        .background(Color(0xCC18243B), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
        color = Color.White, style = MaterialTheme.typography.labelSmall)
}

/** A neon laser stroke: a wide soft red glow, a brighter band, and a white-hot core. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLaser(ink: Ink, view: PageViewport, alpha: Float) {
    if (alpha <= 0f || ink.points.isEmpty()) return
    val points = ink.points.map { view.toScreen(InkPoint(it.x * view.pageSize.width, it.y * view.pageSize.height)).let { p -> Offset(p.x, p.y) } }
    val path = Path().apply {
        moveTo(points.first().x, points.first().y)
        for (i in 1 until points.lastIndex) {
            val mid = (points[i] + points[i + 1]) / 2f
            quadraticTo(points[i].x, points[i].y, mid.x, mid.y)
        }
        lineTo(points.last().x, points.last().y)
    }
    val base = 3.5f * view.scale.coerceAtLeast(0.5f)
    val cap = androidx.compose.ui.graphics.StrokeCap.Round
    val join = androidx.compose.ui.graphics.StrokeJoin.Round
    drawPath(path, Color(0xFFFF2D3D).copy(alpha = 0.18f * alpha), style = Stroke(base * 6f, cap = cap, join = join))
    drawPath(path, Color(0xFFFF2D3D).copy(alpha = 0.45f * alpha), style = Stroke(base * 3f, cap = cap, join = join))
    drawPath(path, Color(0xFFFF6B75).copy(alpha = 0.9f * alpha), style = Stroke(base * 1.6f, cap = cap, join = join))
    drawPath(path, Color.White.copy(alpha = alpha), style = Stroke(base * 0.6f, cap = cap, join = join))
}
