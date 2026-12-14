package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.min

private val CropBlue = Color(0xFF2F6BFF)

/**
 * Crops the selected image to a rectangle, an ellipse, or a freehand outline (Notewise style).
 * Rectangle and ellipse: drag the handles or the inside. Freeform: draw around what to keep.
 */
@Composable
fun ImageCropEditor(notes: NoteViewModel, onDismiss: () -> Unit) {
    val image = notes.selection.singleOrNull()?.let { notes.document.strokes.getOrNull(it) }
        ?.takeIf { it.tool == InkTool.IMAGE && !it.locked }?.originalImage()
    val bitmap = remember(image?.image) { image?.let { imageBitmap(it.image) } }
    if (image == null || bitmap == null) { LaunchedEffect(Unit) { onDismiss() }; return }
    val picture = remember(bitmap) { bitmap.asImageBitmap() }
    var shape by remember { mutableStateOf(CropShape.RECTANGLE) }
    var left by remember { mutableFloatStateOf(0f) }
    var top by remember { mutableFloatStateOf(0f) }
    var right by remember { mutableFloatStateOf(1f) }
    var bottom by remember { mutableFloatStateOf(1f) }
    var outline by remember { mutableStateOf(emptyList<InkPoint>()) }
    val density = LocalDensity.current.density
    fun reset() { left = 0f; top = 0f; right = 1f; bottom = 1f; outline = emptyList() }
    val crop: ImageCrop? = when (shape) {
        CropShape.FREEFORM -> ImageCrop.freeform(outline)
        else -> runCatching { ImageCrop(left, top, right, bottom, shape) }.getOrNull()
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Crop image") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                CropShape.entries.forEach { item ->
                    FilterChip(shape == item, { shape = item; if (item == CropShape.FREEFORM) outline = emptyList() },
                        label = { Text(item.label) }, leadingIcon = { AppGlyph(when (item) { CropShape.RECTANGLE -> AppIcon.RECTANGLE; CropShape.ELLIPSE -> AppIcon.ELLIPSE; CropShape.FREEFORM -> AppIcon.LASSO }, Modifier.size(18.dp)) })
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = ::reset) { Text("Reset") }
            }
            Text(if (shape == CropShape.FREEFORM) "Draw around the part to keep." else "Drag the handles or the frame.",
                style = MaterialTheme.typography.bodySmall)
            var area by remember { mutableStateOf(IntSize.Zero) }
            // The picture is fitted into the box; all crop values are fractions of the picture.
            fun frame(): Pair<Offset, Size> {
                val scale = min(area.width.toFloat() / bitmap.width, area.height.toFloat() / bitmap.height)
                val w = bitmap.width * scale; val h = bitmap.height * scale
                return Offset((area.width - w) / 2, (area.height - h) / 2) to Size(w, h)
            }
            fun toImage(at: Offset): InkPoint {
                val (origin, size) = frame()
                return InkPoint(((at.x - origin.x) / size.width).coerceIn(0f, 1f), ((at.y - origin.y) / size.height).coerceIn(0f, 1f))
            }
            Box(Modifier.fillMaxWidth().height(420.dp).background(Color(0xFFE9ECF1))) {
                Canvas(Modifier.fillMaxSize()
                    .pointerInput(shape, bitmap) {
                        area = IntSize(size.width, size.height)
                        // Which edges a drag moves: corners move two, the inside moves all four.
                        var grab = 0
                        detectDragGestures(onDragStart = { start ->
                            if (shape == CropShape.FREEFORM) { outline = listOf(toImage(start)); return@detectDragGestures }
                            val (origin, size) = frame()
                            fun x(f: Float) = origin.x + f * size.width
                            fun y(f: Float) = origin.y + f * size.height
                            val reach = 28f * density
                            val nearL = abs(start.x - x(left)) < reach; val nearR = abs(start.x - x(right)) < reach
                            val nearT = abs(start.y - y(top)) < reach; val nearB = abs(start.y - y(bottom)) < reach
                            val insideX = start.x in x(left)..x(right); val insideY = start.y in y(top)..y(bottom)
                            grab = 0
                            if (nearL && (insideY || nearT || nearB)) grab = grab or 1
                            if (nearR && (insideY || nearT || nearB)) grab = grab or 2
                            if (nearT && (insideX || nearL || nearR)) grab = grab or 4
                            if (nearB && (insideX || nearL || nearR)) grab = grab or 8
                            if (grab == 0 && insideX && insideY) grab = 16
                        }, onDrag = { change, delta ->
                            change.consume()
                            if (shape == CropShape.FREEFORM) { outline = outline + toImage(change.position); return@detectDragGestures }
                            val (_, size) = frame()
                            val dx = delta.x / size.width; val dy = delta.y / size.height
                            val minimum = 0.04f
                            if (grab == 16) {
                                val mx = dx.coerceIn(-left, 1f - right); val my = dy.coerceIn(-top, 1f - bottom)
                                left += mx; right += mx; top += my; bottom += my
                            } else {
                                if (grab and 1 != 0) left = (left + dx).coerceIn(0f, right - minimum)
                                if (grab and 2 != 0) right = (right + dx).coerceIn(left + minimum, 1f)
                                if (grab and 4 != 0) top = (top + dy).coerceIn(0f, bottom - minimum)
                                if (grab and 8 != 0) bottom = (bottom + dy).coerceIn(top + minimum, 1f)
                            }
                        })
                    }) {
                    area = IntSize(size.width.toInt(), size.height.toInt())
                    val (origin, picSize) = frame()
                    fun at(p: InkPoint) = Offset(origin.x + p.x * picSize.width, origin.y + p.y * picSize.height)
                    // The whole picture dimmed, then the kept part at full strength.
                    drawImage(picture, dstOffset = IntOffset(origin.x.toInt(), origin.y.toInt()),
                        dstSize = IntSize(picSize.width.toInt(), picSize.height.toInt()), alpha = 0.35f)
                    val keep = Path().apply {
                        when (shape) {
                            CropShape.RECTANGLE -> addRect(androidx.compose.ui.geometry.Rect(at(InkPoint(left, top)), at(InkPoint(right, bottom))))
                            CropShape.ELLIPSE -> addOval(androidx.compose.ui.geometry.Rect(at(InkPoint(left, top)), at(InkPoint(right, bottom))))
                            CropShape.FREEFORM -> outline.forEachIndexed { i, p -> at(p).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
                        }
                        close()
                    }
                    if (shape != CropShape.FREEFORM || outline.size > 2) clipPath(keep, ClipOp.Intersect) {
                        drawImage(picture, dstOffset = IntOffset(origin.x.toInt(), origin.y.toInt()),
                            dstSize = IntSize(picSize.width.toInt(), picSize.height.toInt()))
                    }
                    drawPath(keep, CropBlue, style = Stroke(2f * density,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f * density, 5f * density))))
                    if (shape != CropShape.FREEFORM) {
                        val xs = listOf(left, (left + right) / 2, right); val ys = listOf(top, (top + bottom) / 2, bottom)
                        for (x in xs) for (y in ys) if (x != xs[1] || y != ys[1]) {
                            drawCircle(Color.White, 7f * density, at(InkPoint(x, y)))
                            drawCircle(Color(0xFFE5484D), 7f * density, at(InkPoint(x, y)), style = Stroke(2f * density))
                        }
                    }
                }
            }
        }
    }, confirmButton = {
        TextButton(enabled = crop != null && crop != ImageCrop(), onClick = {
            crop?.let(notes::cropSelectedImage); onDismiss()
        }) { Text("Crop") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
