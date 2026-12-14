package com.opennote.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * The floating menu above a selected shape (Notewise style): switch to lasso, border color, fill,
 * line style, thickness, corner rounding, delete, and more actions. Each opens a small popup.
 */
@Composable
fun BoxScope.ShapeQuickMenu(notes: NoteViewModel, index: Int, view: PageViewport, onEditShape: () -> Unit, onLasso: () -> Unit,
    visible: Rect? = null, onSaveToLibrary: () -> Unit = {}, onOpenLink: (String) -> Unit = {},
    onOpacityPreview: (Ink?) -> Unit = {}) {
    val ink = notes.document.strokes.getOrNull(index) ?: return
    val spec = ink.shape ?: return
    val pageSize = notes.document.pageSize
    val style = ShapeStyle.from(ink)
    var connecting by remember(index) { mutableStateOf(false) }
    if (connecting && ink.canConnect) ConnectorOverlay(notes,index,view) { connecting=false }
    DisposableEffect(index) { onDispose { onOpacityPreview(null) } }
    val bounds = spec.menuBounds(pageSize)
    val topLeft = view.toScreen(InkPoint(bounds.minX * pageSize.width, bounds.minY * pageSize.height))
    val bottomRight = view.toScreen(InkPoint(bounds.maxX * pageSize.width, bounds.maxY * pageSize.height))
    val density = LocalDensity.current
    val barHeight = with(density) { 48.dp.toPx() }
    var menuSize by remember(index) { mutableStateOf(IntSize.Zero) }
    val areaWidth = visible?.width?.takeIf { it > 0f } ?: view.width
    val maxMenuWidth = (areaWidth - with(density) { 16.dp.toPx() }).coerceAtLeast(with(density) { 40.dp.toPx() })
    val barWidth = (menuSize.width.takeIf { it > 0 }?.toFloat() ?: with(density) { 360.dp.toPx() }).coerceAtMost(maxMenuWidth)
    // The rotate handle sits just above the shape, so the menu keeps clear of it.
    val gap = with(density) { 56.dp.toPx() }
    val margin = with(density) { 8.dp.toPx() }
    val position = selectionMenuPosition(topLeft.x, topLeft.y, bottomRight.x, bottomRight.y,
        view.width, view.height, barWidth, barHeight, margin, gap, visible)
    fun apply(next: ShapeStyle) = notes.replaceShape(index, next.apply(ink, pageSize))
    fun reshape(next: ShapeSpec) = notes.replaceShape(index, ink.copy(shape = next, points = next.outline(ink.width, pageSize)).withCurvePressureFrom(ink, pageSize))
    val tint = MaterialTheme.colorScheme.onSurface
    Surface(Modifier.offset { IntOffset(position.x.roundToInt(), position.y.roundToInt()) }
        .widthIn(max=with(density) { maxMenuWidth.toDp() }).onSizeChanged { menuSize=it }, shape = RoundedCornerShape(24.dp),
        tonalElevation = 3.dp, shadowElevation = 8.dp) {
        val actionsScroll = key(index) { rememberScrollState() }
        Row(Modifier.height(48.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f, fill = false).horizontalScroll(actionsScroll), verticalAlignment = Alignment.CenterVertically) {
            MenuIcon("Select with lasso", onLasso) { ToolbarGlyph(ToolbarIcon.LASSO, tint) }
            if (ink.canConnect) MenuIcon(if (connecting) "Finish connecting" else "Connector", { connecting=!connecting }) {
                AppGlyph(AppIcon.CONNECTOR,color=if (connecting) MaterialTheme.colorScheme.primary else tint)
            }
            spec.connector?.let { connector ->
                PopupIcon("Connector type", { AppGlyph(AppIcon.CONNECTOR,color=tint) }) { close ->
                    ConnectorRoute.entries.forEach { route -> DropdownMenuItem(text={ Text(route.label) },
                        trailingIcon={ if (connector.route == route) AppGlyph(AppIcon.CHECK) },
                        onClick={ reshape(spec.copy(connector=connector.copy(route=route)));close() }) }
                    DropdownMenuItem(text={ Text("Detach endpoints") },onClick={
                        reshape(spec.copy(connector=connector.copy(start=null,end=null)));close()
                    })
                }
            }
            VerticalDivider(Modifier.height(24.dp).padding(horizontal = 4.dp))
            // Border color.
            PopupIcon("Border color", { Box(Modifier.size(20.dp).border(4.dp, Color(style.border), CircleShape)) },
                onDismiss = { onOpacityPreview(null) }) { close ->
                ColorChoices(style.border, allowNone = false) { apply(style.copy(border = withInkRgb(style.border, it!!))); close() }
                var border by remember(style.border) { mutableIntStateOf(style.border) }
                Box(Modifier.width(240.dp).padding(12.dp)) {
                    OpacityControl(border, "Border opacity", onValueChangeFinished = {
                        apply(style.copy(border = border))
                        onOpacityPreview(null)
                    }) {
                        border = it
                        onOpacityPreview(ink.copy(color = it))
                    }
                }
            }
            if (spec.kind.hasLineHeads) {
                ShapeHeadButton(true,spec.kind,style,::apply)
                ShapeHeadButton(false,spec.kind,style,::apply)
            }
            // Fill color (dashed circle when there is none).
            if (spec.kind.canFill) PopupIcon("Fill", {
                val fill = style.fill
                if (fill == null) Canvas(Modifier.size(22.dp)) { dashedCircle(tint) }
                else Box(Modifier.size(20.dp).background(Color(fill), CircleShape).border(1.dp, Color(0x33000000), CircleShape))
            }, onDismiss = { onOpacityPreview(null) }) { close ->
                ColorChoices(style.fill, allowNone = true) { value ->
                    apply(style.copy(fill = value?.let { shapePaletteColor(it, style.fill, fill = true) }))
                    close()
                }
                style.fill?.let { fill ->
                    var draft by remember(fill) { mutableIntStateOf(fill) }
                    Box(Modifier.width(240.dp).padding(12.dp)) {
                        OpacityControl(draft, "Fill opacity", onValueChangeFinished = {
                            apply(style.copy(fill = draft))
                            onOpacityPreview(null)
                        }) {
                            draft = it
                            onOpacityPreview(ink.copy(fillColor = it))
                        }
                    }
                }
            }
            // Number of sides / star points, adjustable without opening the shape panel.
            if (spec.kind == ShapeKind.REGULAR_POLYGON || spec.kind == ShapeKind.STAR) {
                val star = spec.kind == ShapeKind.STAR
                val range = 3..(if (star) MAX_STAR_POINTS else 72)
                val count = spec.corners.coerceIn(range)
                PopupIcon(if (star) "Star points" else "Sides",
                    { Text("$count", color = tint, style = MaterialTheme.typography.labelLarge) }) { _ ->
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (star) "Points" else "Sides", Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelMedium)
                        IconButton(onClick = { reshape(spec.copy(corners = (count - 1).coerceIn(range))) }, enabled = count > range.first) {
                            AppGlyph(AppIcon.MINUS, description = if (star) "Fewer points" else "Fewer sides")
                        }
                        Text("$count", Modifier.widthIn(min = 28.dp), style = MaterialTheme.typography.titleMedium)
                        IconButton(onClick = { reshape(spec.copy(corners = (count + 1).coerceIn(range))) }, enabled = count < range.last) {
                            AppGlyph(AppIcon.PLUS, description = if (star) "More points" else "More sides")
                        }
                    }
                }
            }
            // Line style.
            PopupIcon("Line style", { AppGlyph(AppIcon.LINE_STYLE, color = tint) }) { close ->
                ShapeLineStyle.entries.forEach { line ->
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.LINE_STYLE) }, text = {
                        Canvas(Modifier.width(120.dp).height(16.dp)) {
                            val w = 3.dp.toPx()
                            val dashes = shapeLineIntervals(line, w)
                            drawLine(tint, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), w, cap = StrokeCap.Round,
                                pathEffect = dashes?.let { PathEffect.dashPathEffect(it) })
                        }
                    }, trailingIcon = { if (style.line == line) AppGlyph(AppIcon.CHECK) }, onClick = { apply(style.copy(line = line)); close() })
                }
            }
            // Thickness.
            PopupIcon("Thickness", { AppGlyph(AppIcon.THICKNESS, color = tint) }) { _ ->
                var draft by remember(style.width) { mutableFloatStateOf(style.width.coerceIn(1f, 40f)) }
                Text("Thickness ${sliderPercentText(draft, 1f..40f)}", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium)
                StandardSlider(draft, { draft = wholePercentValue(it, 1f..40f) },
                    Modifier.width(220.dp).padding(horizontal = 12.dp).semantics { contentDescription = "Shape thickness" },
                    onValueChangeFinished = { apply(style.copy(width = draft)) }, valueRange = 1f..40f, steps = WHOLE_PERCENT_STEPS)
            }
            // Corner radius (Notewise): every shape with straight sides; "All" rounds every corner alike,
            // "Individual" gives each corner its own red handle on the page.
            if (spec.kind.roundable) PopupIcon("Corner radius", { AppGlyph(AppIcon.ROUNDING, color = tint) }) { _ ->
                Column(Modifier.width(320.dp)) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)) {
                    listOf(false to "All", true to "Individual").forEach { (individual, label) ->
                        val on = spec.cornerRounds.isNotEmpty() == individual
                        Box(Modifier.width(110.dp).height(34.dp).padding(3.dp).clip(RoundedCornerShape(15.dp))
                            .background(if (on) MaterialTheme.colorScheme.surface else Color.Transparent)
                            .clickable { reshape(spec.withIndividualRounding(individual, ink.width, pageSize)) }, contentAlignment = Alignment.Center) {
                            Text(label, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                if (spec.cornerRounds.isNotEmpty()) Text("Drag the red handle inside a corner to round just that corner.",
                    Modifier.width(240.dp).padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
                else {
                    val rounding = spec.shownRounding
                    fun round(value: Float) = reshape((if (spec.kind == ShapeKind.RECTANGLE) spec.copy(corners = 5) else spec)
                        .copy(rounding = value.coerceIn(0f, 1f), cornerRounds = emptyList()))
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Corner radius", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                        Text("${(rounding * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge)
                    }
                    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { round(rounding - 0.01f) }) { AppGlyph(AppIcon.MINUS, description = "Decrease") }
                        StandardSlider(rounding, { round(it) }, Modifier.width(180.dp).semantics { contentDescription = "Corner radius value" })
                        TextButton(onClick = { round(rounding + 0.01f) }) { AppGlyph(AppIcon.PLUS, description = "Increase") }
                    }
                }
                }
            }
            }
            VerticalDivider(Modifier.height(24.dp).padding(horizontal = 4.dp))
            MenuIcon("Delete", notes::deleteSelection) { InterfaceGlyph(InterfaceIcon.TRASH, color = Color(0xFFD93A3A)) }
            key(index) { PopupIcon("More", { ToolbarGlyph(ToolbarIcon.MORE, tint) }) { close ->
                CanvasLinkActions(notes, index, close, onOpenLink)
                // Same choices as the lasso selection menu: flips and quarter turns, then the rest.
                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    MenuIcon("Flip horizontally", { notes.flipSelection(true) }) { AppGlyph(AppIcon.FLIP_HORIZONTAL, color = tint) }
                    MenuIcon("Flip vertically", { notes.flipSelection(false) }) { AppGlyph(AppIcon.FLIP_VERTICAL, color = tint) }
                    MenuIcon("Rotate left", { notes.rotateSelection(-90f) }) { ToolbarGlyph(ToolbarIcon.UNDO, tint) }
                    MenuIcon("Rotate right", { notes.rotateSelection(90f) }) { ToolbarGlyph(ToolbarIcon.REDO, tint) }
                }
                DropdownMenuItem(text = { Text("Keep aspect ratio") }, leadingIcon = { Checkbox(notes.shapeKeepAspect, null) },
                    onClick = { notes.selectShapeKeepAspect(!notes.shapeKeepAspect) })
                DropdownMenuItem(text = { Text("Snap to align") },leadingIcon={ Checkbox(notes.shapeSnapAlign,null) },
                    onClick={ notes.selectShapeSnapAlign(!notes.shapeSnapAlign) })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SETTINGS) }, text = { Text("Shape settings…") }, onClick = { close(); onEditShape() })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.COPY) }, text = { Text("Duplicate") }, onClick = { close(); notes.copySelection(); notes.pasteSelection() })
                DropdownMenuItem(text = { Text("Magic select") }, onClick = { close(); notes.openMagicSelection() })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SCREENSHOT) }, text = { Text("Screenshot…") },
                    onClick = { close(); notes.screenshotSelection(view.scale) })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.COPY) }, text = { Text("Copy") }, onClick = { close(); notes.copySelection() })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.CUT) }, text = { Text("Cut") }, onClick = { close(); notes.copySelection(true) })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.FRONT) }, text = { Text("Bring to front") }, onClick = { close(); notes.arrangeSelection(true) })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.BACK_LAYER) }, text = { Text("Send to back") }, onClick = { close(); notes.arrangeSelection(false) })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.LIBRARY) }, text = { Text("Add to library") }, onClick = { close(); onSaveToLibrary() })
                if (!ink.locked) DropdownMenuItem(text = { Text("Move to page…") }, onClick = { close(); notes.openMoveToPage() })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SHARE) }, text = { Text("Share as image…") }, onClick = { close(); notes.shareSelection() })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.LOCK) }, text = { Text("Lock") }, onClick = { close(); notes.lockSelection(true) })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.CHECK) }, text = { Text("Done") }, onClick = { close(); notes.select(emptySet()) })
            } }
        }
    }
}

@Composable
private fun MenuIcon(description: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) { icon() }
}

@Composable
private fun PopupIcon(description: String, icon: @Composable () -> Unit, onDismiss: () -> Unit = {},
    content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    fun close() {
        open = false
        onDismiss()
    }
    Box {
        MenuIcon(description, { open = true }, icon)
        DropdownMenu(expanded = open, onDismissRequest = ::close) { content(::close) }
    }
}

@Composable
private fun ColumnScope.ColorChoices(current: Int?, allowNone: Boolean, onChoose: (Int?) -> Unit) {
    Row(Modifier.widthIn(max = 320.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (allowNone) Box(Modifier.size(30.dp).clip(CircleShape).clickable { onChoose(null) }
            .semantics { contentDescription = "No fill" }, contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(22.dp)) {
                drawCircle(Color.Gray, size.minDimension / 2, style = Stroke(1.5.dp.toPx()))
                drawLine(Color(0xFFD93A3A), Offset(size.width * 0.15f, size.height * 0.85f), Offset(size.width * 0.85f, size.height * 0.15f), 1.5.dp.toPx())
            }
        }
        shapePalette.forEach { color ->
            ColorSwatch(Color(color), current != null && (current and 0xFFFFFF) == (color and 0xFFFFFF), "Color", size = 24.dp) { onChoose(color) }
        }
    }
}

private fun DrawScope.dashedCircle(color: Color) = drawCircle(color, size.minDimension / 2 - 2.dp.toPx(),
    style = Stroke(1.6.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.5.dp.toPx()))))
