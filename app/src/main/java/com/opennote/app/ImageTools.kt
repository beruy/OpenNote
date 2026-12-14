package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

private val CropBlue = Color(0xFF2F6BFF)
private val CropRed = Color(0xFFE5484D)

/** Screen position of the image's own point ([u], [v] in 0..1), following its corners. */
private fun imageToScreen(ink: Ink, view: PageViewport, u: Float, v: Float): Offset {
    val point = imageFramePoint(ink.points, u, v)
    return view.toScreen(InkPoint(point.x * view.pageSize.width, point.y * view.pageSize.height)).let { Offset(it.x, it.y) }
}

/** The image's own coordinates of a screen point (images are parallelograms, so this is affine). */
private fun screenToImage(ink: Ink, view: PageViewport, at: Offset): InkPoint {
    val o = imageToScreen(ink, view, 0f, 0f)
    val ux = imageToScreen(ink, view, 1f, 0f) - o
    val vy = imageToScreen(ink, view, 0f, 1f) - o
    val det = ux.x * vy.y - ux.y * vy.x
    if (abs(det) < 1e-6f) return InkPoint(0f, 0f)
    val p = at - o
    return InkPoint((p.x * vy.y - p.y * vy.x) / det, (ux.x * p.y - ux.y * p.x) / det)
}

/** Compact picture actions keep the area around the selection visible. */
@Composable
fun BoxScope.ImageQuickMenu(notes: NoteViewModel, index: Int, view: PageViewport, onCrop: () -> Unit,
    onOpacityPreview: (Float?) -> Unit = {}, visible: Rect? = null,
    onSaveToLibrary: () -> Unit = { notes.saveSelectionToLibrary("Image") }, onOpenLink: (String) -> Unit = {}) {
    val ink = notes.document.strokes.getOrNull(index)?.takeIf { it.tool == InkTool.IMAGE && it.points.size >= 4 } ?: return
    DisposableEffect(index) { onDispose { onOpacityPreview(null) } }
    val canEdit = !notes.operationBusy
    val tint = MaterialTheme.colorScheme.onSurface
    val card = ink.attachedFile
    if (card != null) {
        // A file card: open it, or move, lock and delete it. Picture edits would damage the card.
        ImageToolbar(ink, view, if (ink.locked) 3 else 4, 52, "File card toolbar", visible, actions = {
            ImageMenuIcon("Open ${card.label}", { notes.openAttachedFile(ink) }, enabled = canEdit) { AppGlyph(AppIcon.SHARE, color = tint) }
            ImageMenuIcon(if (ink.locked) "Unlock" else "Lock", { notes.lockSelection(!ink.locked) }, enabled = canEdit) {
                AppGlyph(if (ink.locked) AppIcon.LOCK else AppIcon.UNLOCK, color = tint)
            }
            if (!ink.locked) ImageMenuIcon("Delete", notes::deleteSelection, enabled = canEdit) { InterfaceGlyph(InterfaceIcon.TRASH, color = CropRed) }
        }) {
            var more by remember(index) { mutableStateOf(false) }
            Box {
                ImageMenuIcon("More", { more = true }) { ToolbarGlyph(ToolbarIcon.MORE, tint) }
                DropdownMenu(more, { more = false }) {
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SHARE) }, text = { Text("Open file") }, enabled = canEdit,
                        onClick = { more = false; notes.openAttachedFile(ink) })
                    DropdownMenuItem(text = { Text("${card.name} · ${fileSizeLabel(card.bytes)}" +
                        if (card.pages > 0) " · ${card.pages} pages" else "") }, enabled = false, onClick = {})
                    if (!ink.locked) {
                        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.COPY) }, text = { Text("Copy") }, onClick = { more = false; notes.copySelection() })
                        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.CUT) }, text = { Text("Cut") }, onClick = { more = false; notes.copySelection(true) })
                        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PASTE) }, text = { Text("Paste") }, enabled = notes.canPaste,
                            onClick = { more = false; notes.pasteSelection() })
                        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.FRONT) }, text = { Text("Bring to front") }, onClick = { more = false; notes.arrangeSelection(true) })
                        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.BACK_LAYER) }, text = { Text("Send to back") }, onClick = { more = false; notes.arrangeSelection(false) })
                    }
                    if (canEdit) DropdownMenuItem(text = { Text("Move to page…") }, onClick = { more = false; notes.openMoveToPage() })
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.CHECK) }, text = { Text("Done") }, onClick = { more = false; notes.select(emptySet()) })
                }
            }
        }
        return
    }
    ImageToolbar(ink, view, if (ink.locked) 3 else 8, 52, "Image selection toolbar", visible, actions = {
        if (!ink.locked) {
            ImageMenuIcon("Crop", onCrop, enabled = canEdit) { AppGlyph(AppIcon.CROP, color = tint) }
            ImageMenuIcon("Remove background", { notes.removeImageBackground(index) }, enabled = canEdit) {
                AppGlyph(AppIcon.CUTOUT, color = tint)
            }
            ImageMenuIcon("Rotate 90°", { notes.rotateSelection(90f) }, enabled = canEdit) { AppGlyph(AppIcon.ROTATE, color = tint) }
            var opacityOpen by remember(index) { mutableStateOf(false) }
            var opacity by remember(index, ink.opacity) { mutableFloatStateOf(ink.opacity) }
            Box {
                ImageMenuIcon("Image opacity", { opacityOpen = true }, opacityOpen, canEdit) { AppGlyph(AppIcon.OPACITY, color = tint) }
                DropdownMenu(opacityOpen, { opacityOpen = false; opacity = ink.opacity; onOpacityPreview(null) }) {
                    Box(Modifier.width(252.dp).padding(horizontal = 12.dp, vertical = 4.dp)) {
                        OpacityControl(withInkOpacity(0xFF2456D9.toInt(), opacity), onValueChangeFinished = {
                            notes.replaceShape(index, ink.copy(opacity = opacity))
                            onOpacityPreview(null)
                        }) {
                            opacity = (it ushr 24) / 255f
                            onOpacityPreview(opacity)
                        }
                    }
                }
            }
        }
        ImageMenuIcon(if (ink.locked) "Unlock" else "Lock", { notes.lockSelection(!ink.locked) }, enabled = canEdit) {
            AppGlyph(if (ink.locked) AppIcon.LOCK else AppIcon.UNLOCK, color = tint)
        }
        ImageMenuIcon("Screenshot", { notes.screenshotSelection(view.scale) }, enabled = canEdit) { AppGlyph(AppIcon.SCREENSHOT, color = tint) }
        if (!ink.locked) ImageMenuIcon("Delete", notes::deleteSelection, enabled = canEdit) { InterfaceGlyph(InterfaceIcon.TRASH, color = CropRed) }
    }) {
        var more by remember(index) { mutableStateOf(false) }
        Box {
            ImageMenuIcon("More", { more = true }) { ToolbarGlyph(ToolbarIcon.MORE, tint) }
            DropdownMenu(more, { more = false }) {
                CanvasLinkActions(notes, index, { more = false }, onOpenLink)
                if (!ink.locked) {
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.CUTOUT) }, text = { Text("Remove background") }, enabled = canEdit,
                        onClick = { more = false; notes.removeImageBackground(index) })
                    if (ink.imageEditSource != null) DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.RESTORE) },
                        text = { Text("Restore original image") }, enabled = canEdit,
                        onClick = { more = false; notes.restoreOriginalImage(index) })
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.FLIP_HORIZONTAL) }, text = { Text("Flip horizontally") },
                        onClick = { more = false; notes.flipSelectedImage(true) })
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.FLIP_VERTICAL) }, text = { Text("Flip vertically") },
                        onClick = { more = false; notes.flipSelectedImage(false) })
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.COPY) }, text = { Text("Copy") }, onClick = { more = false; notes.copySelection() })
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.CUT) }, text = { Text("Cut") }, onClick = { more = false; notes.copySelection(true) })
                        DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PASTE) }, text = { Text("Paste") }, enabled = notes.canPaste,
                            onClick = { more = false; notes.pasteSelection() })
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.COPY) }, text = { Text("Duplicate") }, onClick = { more = false; notes.copySelection(); notes.pasteSelection() })
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.FRONT) }, text = { Text("Bring to front") }, onClick = { more = false; notes.arrangeSelection(true) })
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.BACK_LAYER) }, text = { Text("Send to back") }, onClick = { more = false; notes.arrangeSelection(false) })
                }
                DropdownMenuItem(text = { Text("Magic select") }, onClick = { more = false; notes.openMagicSelection() })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SCREENSHOT) }, text = { Text("Screenshot…") },
                    onClick = { more = false; notes.screenshotSelection(view.scale) })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.LIBRARY) }, text = { Text("Add to library") }, onClick = { more = false; onSaveToLibrary() })
                if (canEdit) DropdownMenuItem(text = { Text("Move to page…") }, onClick = { more = false; notes.openMoveToPage() })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.CROP) }, text = { Text("Clip a piece…") }, onClick = { more = false; notes.startClipping() })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.CHECK) }, text = { Text("Done") }, onClick = { more = false; notes.select(emptySet()) })
            }
        }
    }
}

@Composable
private fun ImageToolbar(ink: Ink, view: PageViewport, buttons: Int, gap: Int, description: String, visible: Rect?,
    actions: @Composable RowScope.() -> Unit, trailingAction: @Composable () -> Unit) {
    val density = LocalDensity.current
    val corners = listOf(imageToScreen(ink, view, 0f, 0f), imageToScreen(ink, view, 1f, 0f),
        imageToScreen(ink, view, 1f, 1f), imageToScreen(ink, view, 0f, 1f))
    val margin = with(density) { 8.dp.toPx() }
    val areaWidth = visible?.width?.takeIf { it > 0f } ?: view.width
    val width = with(density) { (buttons * 44 + 8).dp.toPx() }.coerceAtMost((areaWidth - 2 * margin).coerceAtLeast(1f))
    val position = selectionMenuPosition(corners.minOf { it.x }, corners.minOf { it.y },
        corners.maxOf { it.x }, corners.maxOf { it.y }, view.width, view.height,
        width, with(density) { 48.dp.toPx() }, margin, with(density) { gap.dp.toPx() }, visible)
    Surface(Modifier.offset { IntOffset(position.x.roundToInt(), position.y.roundToInt()) }
        .width(with(density) { width.toDp() }).semantics { contentDescription = description },
        shape = RoundedCornerShape(14.dp), tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Row(Modifier.height(48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically, content = actions)
            trailingAction()
        }
    }
}

@Composable
private fun ImageMenuIcon(description: String, onClick: () -> Unit, selected: Boolean = false,
    enabled: Boolean = true, icon: @Composable () -> Unit) {
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp))
        .then(if (selected) Modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(10.dp)) else Modifier)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = description; this.selected = selected }, contentAlignment = Alignment.Center) { icon() }
}


/**
 * Crops the image where it is on the page (Notewise style): a small bar above it chooses
 * rectangle, ellipse or freeform, the area outside is dimmed, and handles adjust the frame.
 */
@Composable
fun BoxScope.InPlaceImageCrop(notes: NoteViewModel, index: Int, view: PageViewport, visible: Rect? = null, onFinish: () -> Unit) {
    val edited = notes.document.strokes.getOrNull(index)?.takeIf { it.tool == InkTool.IMAGE && !it.locked && it.points.size == 4 }
    val ink = remember(edited) { edited?.originalImage() }
    if (ink == null) { LaunchedEffect(index) { onFinish() }; return }
    var shape by remember { mutableStateOf(CropShape.RECTANGLE) }
    var left by remember { mutableFloatStateOf(0f) }
    var top by remember { mutableFloatStateOf(0f) }
    var right by remember { mutableFloatStateOf(1f) }
    var bottom by remember { mutableFloatStateOf(1f) }
    var outline by remember { mutableStateOf(emptyList<InkPoint>()) }
    val density = LocalDensity.current.density
    fun reset() { shape = CropShape.RECTANGLE; left = 0f; top = 0f; right = 1f; bottom = 1f; outline = emptyList() }
    val crop: ImageCrop? = when (shape) {
        CropShape.FREEFORM -> ImageCrop.freeform(outline)
        else -> runCatching { ImageCrop(left, top, right, bottom, shape) }.getOrNull()
    }
    fun screen(u: Float, v: Float) = imageToScreen(ink, view, u, v)
    // Handles: 0..3 corners (TL, TR, BR, BL), 4..7 side middles (T, R, B, L).
    fun handlePoints() = listOf(screen(left, top), screen(right, top), screen(right, bottom), screen(left, bottom),
        screen((left + right) / 2, top), screen(right, (top + bottom) / 2), screen((left + right) / 2, bottom), screen(left, (top + bottom) / 2))
    val canEdit = !notes.operationBusy
    Canvas(Modifier.fillMaxSize().pointerInput(index, ink, shape, view, canEdit) {
        if (!canEdit) return@pointerInput
        var grab = -1
        var last = InkPoint(0f, 0f)
        detectDragGestures(onDragStart = { start ->
            val at = screenToImage(ink, view, start)
            last = at
            if (shape == CropShape.FREEFORM) {
                outline = listOf(InkPoint(at.x.coerceIn(0f, 1f), at.y.coerceIn(0f, 1f))); grab = -2; return@detectDragGestures
            }
            val nearest = handlePoints().withIndex().minByOrNull { (it.value - start).getDistance() }
            grab = if (nearest != null && (nearest.value - start).getDistance() < 30f * density) nearest.index
                else if (at.x in left..right && at.y in top..bottom) 8 else -1
        }, onDrag = { change, _ ->
            change.consume()
            val at = screenToImage(ink, view, change.position)
            if (grab == -2) { outline = outline + InkPoint(at.x.coerceIn(0f, 1f), at.y.coerceIn(0f, 1f)); return@detectDragGestures }
            val du = at.x - last.x; val dv = at.y - last.y
            last = at
            val minimum = 0.04f
            fun moveLeft() { left = (left + du).coerceIn(0f, right - minimum) }
            fun moveRight() { right = (right + du).coerceIn(left + minimum, 1f) }
            fun moveTop() { top = (top + dv).coerceIn(0f, bottom - minimum) }
            fun moveBottom() { bottom = (bottom + dv).coerceIn(top + minimum, 1f) }
            when (grab) {
                0 -> { moveLeft(); moveTop() }
                1 -> { moveRight(); moveTop() }
                2 -> { moveRight(); moveBottom() }
                3 -> { moveLeft(); moveBottom() }
                4 -> moveTop(); 5 -> moveRight(); 6 -> moveBottom(); 7 -> moveLeft()
                8 -> {
                    val mx = du.coerceIn(-left, 1f - right); val my = dv.coerceIn(-top, 1f - bottom)
                    left += mx; right += mx; top += my; bottom += my
                }
            }
        })
    }) {
        val keep = Path().apply {
            fillType = PathFillType.EvenOdd
            when (shape) {
                CropShape.FREEFORM -> outline.forEachIndexed { i, p -> screen(p.x, p.y).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
                CropShape.ELLIPSE -> for (i in 0..64) {
                    val a = 2 * Math.PI * i / 64
                    val p = screen((left + right) / 2 + (right - left) / 2 * kotlin.math.cos(a).toFloat(),
                        (top + bottom) / 2 + (bottom - top) / 2 * kotlin.math.sin(a).toFloat())
                    if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
                }
                CropShape.RECTANGLE -> handlePoints().take(4).forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
            }
            close()
        }
        // Dim the image outside the part that will be kept.
        val image = Path().apply {
            val c = listOf(screen(0f, 0f), screen(1f, 0f), screen(1f, 1f), screen(0f, 1f))
            moveTo(c[0].x, c[0].y); c.drop(1).forEach { lineTo(it.x, it.y) }; close()
        }
        if (shape != CropShape.FREEFORM || outline.size > 2) {
            drawPath(Path().apply { fillType = PathFillType.EvenOdd; addPath(image); addPath(keep) }, Color.Black.copy(alpha = 0.5f))
        } else drawPath(image, Color.Black.copy(alpha = 0.25f))
        drawPath(keep, CropBlue, style = Stroke(2f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f * density, 5f * density))))
        if (shape != CropShape.FREEFORM) handlePoints().forEach {
            drawCircle(Color.White, 7f * density, it)
            drawCircle(CropRed, 7f * density, it, style = Stroke(2f * density))
        }
    }
    val canRestore = edited?.imageEditSource != null
    val tint = MaterialTheme.colorScheme.onSurface
    ImageToolbar(ink, view, 7, 16, "Image crop toolbar", visible, actions = {
            ImageMenuIcon("Cancel crop", onFinish, enabled = canEdit) { ToolbarGlyph(ToolbarIcon.BACK, tint) }
            ImageMenuIcon("Rectangle crop", { shape = CropShape.RECTANGLE }, shape == CropShape.RECTANGLE, canEdit) {
                Canvas(Modifier.size(22.dp)) { drawRect(CropBlue, Offset(3.dp.toPx(), 4.dp.toPx()), Size(size.width - 6.dp.toPx(), size.height - 8.dp.toPx()),
                    style = Stroke(1.8.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx())))) }
            }
            ImageMenuIcon("Circle crop", { shape = CropShape.ELLIPSE }, shape == CropShape.ELLIPSE, canEdit) {
                Canvas(Modifier.size(22.dp)) { drawCircle(CropBlue, size.minDimension / 2 - 2.dp.toPx(),
                    style = Stroke(1.8.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx())))) }
            }
            ImageMenuIcon("Freeform crop", { shape = CropShape.FREEFORM; outline = emptyList() }, shape == CropShape.FREEFORM, canEdit) {
                Canvas(Modifier.size(22.dp)) { drawPath(Path().apply {
                    moveTo(size.width * 0.2f, size.height * 0.8f)
                    cubicTo(size.width * 0.1f, size.height * 0.1f, size.width * 0.9f, size.height * 0.05f, size.width * 0.8f, size.height * 0.5f)
                }, CropBlue, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx())))) }
            }
            ImageMenuIcon("Remove background", {
                notes.removeImageBackground(index, fromOriginal = true, onApplied = onFinish)
            }, enabled = canEdit) { AppGlyph(AppIcon.CUTOUT, color = tint) }
            ImageMenuIcon(if (canRestore) "Restore original image" else "Reset crop", {
                if (canRestore) {
                    notes.restoreOriginalImage(index)
                    onFinish()
                } else reset()
            }, enabled = canEdit) { AppGlyph(AppIcon.RESTORE, color = tint) }
    }) {
        ImageMenuIcon("Apply crop", { crop?.let { notes.cropImage(index, it, onFinish) } },
            enabled = canEdit && crop != null && crop != ImageCrop()) { AppGlyph(AppIcon.CHECK, color = tint) }
    }
}
