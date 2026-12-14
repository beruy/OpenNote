package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
 * Small buttons above a lasso selection (Notewise style): rotate, lock, delete, and a "more" menu
 * with flips, quarter turns, duplicate, copy, cut, add to library and the keep-proportions option.
 */
@Composable
fun BoxScope.SelectionQuickMenu(notes: NoteViewModel, strokes: List<Ink>, view: PageViewport, onSaveToLibrary: () -> Unit,
    visible: Rect? = null, onOpacityPreview: (Float?) -> Unit = {},
    onWriteOnSticky: () -> Unit = {}, onOpenLink: (String) -> Unit = {}) {
    val selection = notes.selection
    var textPaper by remember { mutableStateOf<Ink?>(null) }
    textPaper?.let { StickyNoteTextEditor(notes, it) { textPaper = null } }
    var authorPaper by remember(notes.library.selectedId, notes.notebook.current) { mutableStateOf<Ink?>(null) }
    var author by remember { mutableStateOf("") }
    var tableStyle by remember(notes.library.selectedId, notes.notebook.current) { mutableStateOf<Int?>(null) }
    tableStyle?.let { index ->
        val table = strokes.getOrNull(index)?.takeIf { it.tool == InkTool.TABLE && !it.locked }?.table
        if (table == null) tableStyle = null
        else TableStyleDialog(table, { tableStyle = null }) { next ->
            notes.editTable(index, next, strokes[index].width); tableStyle = null
        }
    }
    authorPaper?.let { paper ->
        AlertDialog(onDismissRequest = { authorPaper = null }, title = { Text("Sticky note author") }, text = {
            OutlinedTextField(author, { author = it.take(60) }, singleLine = true,
                label = { Text("Name (optional)") }, supportingText = { Text("Shown on this note and used for new notes.") })
        }, confirmButton = { TextButton(onClick = {
            notes.document.strokes.indexOfFirst { it === paper }.takeIf { it >= 0 }?.let { notes.setStickyAuthor(it, author) }
            authorPaper = null
        }) { Text("Save") } }, dismissButton = { TextButton(onClick = { authorPaper = null }) { Text("Cancel") } })
    }
    val box = selectionBounds(strokes, selection) ?: return
    val locked = selection.all { strokes.getOrNull(it)?.locked == true }
    val pageSize = view.pageSize
    val topLeft = view.toScreen(InkPoint(box.minX * pageSize.width, box.minY * pageSize.height))
    val bottomRight = view.toScreen(InkPoint(box.maxX * pageSize.width, box.maxY * pageSize.height))
    val density = LocalDensity.current
    val button = with(density) { 44.dp.toPx() }
    val selected = selection.sorted().mapNotNull(strokes::getOrNull)
    val colorInk = selected.firstOrNull { it.canRecolorFromSelection }
    val opacityInk = colorInk ?: selected.firstOrNull { it.canSetSelectionOpacity }
    val stickyIndex = selection.singleOrNull { strokes.getOrNull(it)?.let { ink -> ink.tool == InkTool.STICKY && !ink.locked } == true }
    val textSticky = stickyIndex?.takeUnless { strokes[it].isFoldedSticky }
    val textIndex = selection.singleOrNull()?.takeIf { strokes.getOrNull(it)?.let { ink -> ink.tool == InkTool.TEXT && !ink.locked } == true }
    // Shapes inside a mixed selection keep their own formatting controls.
    val shapes = selected.filter { it.shape != null && !it.locked }
    val buttonCount = 4 + (if (!locked) 2 else 0) + (if (textSticky != null) 2 else 0) + (if (shapes.isNotEmpty()) 1 else 0) +
        (if (stickyIndex != null) 2 else if (opacityInk != null) 1 else 0) + (if (textIndex != null) 1 else 0)
    val margin = with(density) { 8.dp.toPx() }
    val width = visible?.width?.takeIf { it > 0f } ?: view.width
    val barWidth = (button * buttonCount + margin * 2).coerceAtMost((width - 2 * margin).coerceAtLeast(button))
    // The rotate handle sits just above the selection, so the buttons keep clear of it.
    val gap = with(density) { 60.dp.toPx() }
    val position = selectionMenuPosition(topLeft.x, topLeft.y, bottomRight.x, bottomRight.y,
        view.width, view.height, barWidth, with(density) { 48.dp.toPx() }, margin, gap, visible)
    val blue = Color(0xFF2F6BFF)
    val actionsScroll = key(selection) { rememberScrollState() }
    Surface(Modifier.offset { IntOffset(position.x.roundToInt(), position.y.roundToInt()) }
        .width(with(density) { barWidth.toDp() }), shape = RoundedCornerShape(24.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
    Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(actionsScroll).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (textSticky != null) {
            PillButton("Write on sticky note", { notes.select(emptySet()); onWriteOnSticky() }) { AppGlyph(AppIcon.PEN, color = blue) }
        }
        if (stickyIndex != null) {
            key(selection) { StickyPaperColorMenu(strokes[stickyIndex].fillColor ?: STICKY_COLORS.first(), notes::recolorStickyNotes) }
            val folded = strokes[stickyIndex].isFoldedSticky
            PillButton(if (folded) "Expand sticky note" else "Collapse sticky note", { notes.toggleStickyFold(stickyIndex) }) {
                Text(if (folded) "+" else "−", color = blue, style = MaterialTheme.typography.titleLarge)
            }
        } else if (opacityInk != null) key(selection) {
            SelectionColorMenu(colorInk?.color ?: withInkOpacity(0xFF2456D9.toInt(), opacityInk.opacity),
                colorInk != null, notes::recolorSelectionRgb, notes::changeSelectionOpacity, onOpacityPreview)
        }
        if (shapes.isNotEmpty()) key(selection) { SelectionShapeStyle(notes, shapes) }
        if (textIndex != null) TextBackgroundControl(TextFormat.of(strokes[textIndex]), { notes.restyleText(textIndex, it) }, compact = true)
        if (textSticky != null) PillButton(
            if (editableStickyText(strokes, textSticky) == null) "Add text to sticky note" else "Edit sticky note text",
            { textPaper = strokes[textSticky] }) { AppGlyph(AppIcon.TEXT, color = blue) }
        if (textSticky != null) PillButton("Delete", notes::deleteSelection) { InterfaceGlyph(InterfaceIcon.TRASH, color = Color(0xFFE5484D)) }
        PillButton("Magic select", notes::openMagicSelection) { Text("AI", color = blue, style = MaterialTheme.typography.labelLarge) }
        if (!locked) {
            PillButton("Rotate 90°", { notes.rotateSelection(90f) }) { AppGlyph(AppIcon.ROTATE, color = blue) }
        }
        PillButton(if (locked) "Unlock" else "Lock", { notes.lockSelection(!locked) }) {
            AppGlyph(if (locked) AppIcon.LOCK else AppIcon.UNLOCK, color = blue)
        }
        if (!locked && textSticky == null) PillButton("Delete", notes::deleteSelection) { InterfaceGlyph(InterfaceIcon.TRASH, color = Color(0xFFE5484D)) }
        PillButton("Screenshot", { notes.screenshotSelection(view.scale) }) { AppGlyph(AppIcon.SCREENSHOT, color = blue) }
        }
        var more by remember(selection) { mutableStateOf(false) }
        Box {
            PillButton("More", { more = true }) { InterfaceGlyph(InterfaceIcon.MORE, color = blue) }
            DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                selection.singleOrNull()?.let { CanvasLinkActions(notes, it, { more = false }, onOpenLink) }
                if (!locked) Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val tint = MaterialTheme.colorScheme.onSurface
                    MenuSquare("Flip horizontally", { notes.flipSelection(true) }) { AppGlyph(AppIcon.FLIP_HORIZONTAL, color = tint) }
                    MenuSquare("Flip vertically", { notes.flipSelection(false) }) { AppGlyph(AppIcon.FLIP_VERTICAL, color = tint) }
                    MenuSquare("Rotate left", { notes.rotateSelection(-90f) }) { ToolbarGlyph(ToolbarIcon.UNDO, tint) }
                    MenuSquare("Rotate right", { notes.rotateSelection(90f) }) { ToolbarGlyph(ToolbarIcon.REDO, tint) }
                }
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.COPY) }, text = { Text("Duplicate") }, onClick = { more = false; notes.copySelection(); notes.pasteSelection() })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.COPY) }, text = { Text("Copy") }, onClick = { more = false; notes.copySelection() })
                if (!locked) DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.CUT) }, text = { Text("Cut") }, onClick = { more = false; notes.copySelection(true) })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PASTE) }, text = { Text("Paste") }, enabled = notes.canPaste,
                    onClick = { more = false; notes.pasteSelection() })
                if (!locked && selection.any { strokes.getOrNull(it)?.let { ink -> ink.tool == InkTool.STICKY && !ink.locked } == true }) {
                    val firstSticky = selection.first { strokes.getOrNull(it)?.let { ink -> ink.tool == InkTool.STICKY && !ink.locked } == true }
                    DropdownMenuItem(text = { Text(if (strokes[firstSticky].isFoldedSticky) "Expand sticky note" else "Collapse sticky note") },
                        onClick = { more = false; notes.toggleStickyFold(firstSticky) })
                    DropdownMenuItem(text = { Text("Author…") }, onClick = {
                        author = strokes[firstSticky].stickyAuthor; authorPaper = strokes[firstSticky]; more = false
                    })
                    Text("Paper colour", Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        STICKY_COLORS.forEach { paper ->
                            val on = selection.any { strokes.getOrNull(it)?.let { ink -> ink.tool == InkTool.STICKY &&
                                (ink.fillColor ?: STICKY_COLORS.first()) and 0xFFFFFF == paper and 0xFFFFFF } == true }
                            Box(Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)).background(Color(paper))
                                .border(if (on) 2.dp else 1.dp, if (on) blue else Color(0x33000000), RoundedCornerShape(6.dp))
                                .clickable { notes.recolorStickyNotesRgb(paper) }
                                .semantics { contentDescription = "Sticky note colour" })
                        }
                        val black = selection.any { strokes.getOrNull(it)?.let { ink -> ink.tool == InkTool.STICKY &&
                            (ink.fillColor ?: 0) and 0xFFFFFF == 0 } == true }
                        Box(Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black)
                            .border(if (black) 2.dp else 1.dp, if (black) blue else Color(0x33000000), RoundedCornerShape(6.dp))
                            .clickable { notes.recolorStickyNotesRgb(SWATCH_BLACK) }
                            .semantics { contentDescription = "Black sticky note" })
                        SpectrumSwatch(strokes[firstSticky].fillColor ?: STICKY_COLORS.first(), size = 28.dp, square = true) {
                            notes.recolorStickyNotesRgb(it)
                        }
                    }
                    HorizontalDivider()
                }
                // A single table (with what is written on it): rows, columns and colours right here.
                val tableIndex = selection.filter { strokes.getOrNull(it)?.let { ink -> ink.tool == InkTool.TABLE && !ink.locked } == true }.singleOrNull()
                val table = tableIndex?.let { strokes[it].table }
                if (tableIndex != null && table != null) {
                    val ink = strokes[tableIndex]
                    fun apply(next: TableData) { if (next != table) notes.editTable(tableIndex, next, ink.width) }
                    Text("Table · ${table.rows} × ${table.columns}", Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium)
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PLUS) }, text = { Text("Add row") },
                        enabled = table.rows < MAX_TABLE_ROWS, onClick = { apply(table.insertRow(table.rows)) })
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PLUS) }, text = { Text("Add column") },
                        enabled = table.columns < MAX_TABLE_COLUMNS, onClick = { apply(table.insertColumn(table.columns)) })
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.MINUS) }, text = { Text("Remove last row") },
                        enabled = table.rows > 1, onClick = { apply(table.removeRow(table.rows - 1)) })
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.MINUS) }, text = { Text("Remove last column") },
                        enabled = table.columns > 1, onClick = { apply(table.removeColumn(table.columns - 1)) })
                    @Composable
                    fun swatches(label: String, colors: List<Int>, selected: Int?, none: Boolean, choose: (Int?) -> Unit) {
                        Text(label, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (none) Box(Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)).background(Color.White)
                                .border(if (selected == null) 2.dp else 1.dp, if (selected == null) blue else Color(0x33000000), RoundedCornerShape(6.dp))
                                .clickable { choose(null) }.semantics { contentDescription = "$label: none" }, contentAlignment = Alignment.Center) {
                                Text("∅", color = Color(0xFF8A94A6))
                            }
                            (colors + SWATCH_BLACK).distinct().forEach { color ->
                                val on = selected != null && selected and 0xFFFFFF == color and 0xFFFFFF
                                Box(Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)).background(Color(color))
                                    .border(if (on) 2.dp else 1.dp, if (on) blue else Color(0x33000000), RoundedCornerShape(6.dp))
                                    .clickable { choose(color) }.semantics { contentDescription = label })
                            }
                            SpectrumSwatch(selected ?: colors.first(), size = 26.dp, square = true) { choose(it or 0xFF000000.toInt()) }
                        }
                    }
                    swatches("Border colour", tableBorderQuickColors, table.borderColor, false) { apply(table.copy(borderColor = requireNotNull(it))) }
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Border width ${String.format(java.util.Locale.ROOT, "%.1f", table.borderWidth)}", Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall)
                        IconButton(onClick = { apply(table.copy(borderWidth = (table.borderWidth - 0.5f).coerceAtLeast(0.5f))) },
                            enabled = table.borderWidth > 0.5f, modifier = Modifier.size(36.dp)) { AppGlyph(AppIcon.MINUS, description = "Thinner border") }
                        IconButton(onClick = { apply(table.copy(borderWidth = (table.borderWidth + 0.5f).coerceAtMost(8f))) },
                            enabled = table.borderWidth < 8f, modifier = Modifier.size(36.dp)) { AppGlyph(AppIcon.PLUS, description = "Thicker border") }
                    }
                    swatches("Fill colour", tableFillQuickColors, table.fillColor, true) { apply(table.copy(fillColor = it)) }
                    swatches("Header colour", tableHeaderQuickColors, if (table.hasHeaderRow || table.headerColumn) table.headerColor ?: DEFAULT_TABLE_HEADER else null, true) {
                        // None turns the headers off; a colour turns the header row on if no header is on.
                        apply(if (it == null) table.copy(headerRow = false, headerColumn = false)
                            else table.copy(headerRow = table.hasHeaderRow || !table.headerColumn, headerColor = it))
                    }
                    DropdownMenuItem(text = { Text("Header row") }, trailingIcon = { Checkbox(table.hasHeaderRow, null) },
                        onClick = { apply(table.copy(headerRow = !table.hasHeaderRow, headerColor = table.headerColor ?: DEFAULT_TABLE_HEADER)) })
                    DropdownMenuItem(text = { Text("Header column") }, trailingIcon = { Checkbox(table.headerColumn, null) },
                        onClick = { apply(table.copy(headerColumn = !table.headerColumn)) })
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TABLE) }, text = { Text("More table options…") },
                        onClick = { more = false; tableStyle = tableIndex })
                    HorizontalDivider()
                }
                // Handwriting to text (Notewise): the selected writing becomes a text box, or a text box is written into by hand.
                DropdownMenuItem(text = { Text("Ask Claude about selection…") }, onClick = { more = false; notes.askAIAboutSelection() })
                DropdownMenuItem(text = { Text("Magic select: ask or clean…") }, onClick = { more = false; notes.openMagicSelection() })
                if (handwritingForTextConversion(strokes, selection).isNotEmpty()) {
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TEXT) }, text = { Text("Convert to text") }, onClick = { more = false; notes.convertSelectionToText() })
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TEXT) }, text = { Text("Convert to formula") }, onClick = { more = false; notes.convertSelectionToFormula() })
                }
                selection.singleOrNull()?.takeIf { strokes.getOrNull(it)?.formulaLatex != null && !locked }?.let { index ->
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PEN) }, text = { Text("Edit formula…") }, onClick = { more = false; notes.startFormulaEdit(index) })
                }
                selection.singleOrNull()?.takeIf { strokes.getOrNull(it)?.tool == InkTool.TEXT && !locked }?.let { index ->
                    DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.PEN) }, text = { Text("Write by hand") }, onClick = { more = false; notes.startWritingInto(index) })
                }
                if (!locked && selection.size > 1) DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.GRID) }, text = { Text("Group") },
                    onClick = { more = false; notes.groupSelection() })
                if (!locked && selection.any { strokes.getOrNull(it)?.groupId != null }) DropdownMenuItem(
                    leadingIcon = { AppGlyph(AppIcon.GRID) }, text = { Text("Ungroup") }, onClick = { more = false; notes.ungroupSelection() })
                if (!locked && selectionUnits(strokes, selection).size > 1) {
                    HorizontalDivider()
                    ObjectAlignment.entries.forEach { alignment -> DropdownMenuItem(
                        leadingIcon = { AppGlyph(when (alignment) {
                            ObjectAlignment.LEFT -> AppIcon.ALIGN_LEFT
                            ObjectAlignment.RIGHT -> AppIcon.ALIGN_RIGHT
                            else -> AppIcon.ALIGN_CENTER
                        }) }, text = { Text(alignment.label) }, onClick = { more = false; notes.alignSelection(alignment) }) }
                    HorizontalDivider()
                }
                if (!locked) DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TRASH) }, text = { Text("Delete") },
                    onClick = { more = false; notes.deleteSelection() })
                if (!locked) DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.FRONT) }, text = { Text("Bring to front") }, onClick = { more = false; notes.arrangeSelection(true) })
                if (!locked) DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.BACK_LAYER) }, text = { Text("Send to back") }, onClick = { more = false; notes.arrangeSelection(false) })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SCREENSHOT) }, text = { Text("Screenshot…") },
                    onClick = { more = false; notes.screenshotSelection(view.scale) })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.SHARE) }, text = { Text("Share selection as image…") }, onClick = { more = false; notes.shareSelection() })
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.LIBRARY) }, text = { Text("Add to library") }, onClick = { more = false; onSaveToLibrary() })
                if (!locked) DropdownMenuItem(text = { Text("Move to page…") }, onClick = { more = false; notes.openMoveToPage() })
                DropdownMenuItem(text = { Text("Maintain aspect ratio") },
                    leadingIcon = { Checkbox(notes.maintainAspectRatio, null) },
                    onClick = { notes.selectMaintainAspectRatio(!notes.maintainAspectRatio) })
            }
        }
    }
    }
}

@Composable
private fun PillButton(description: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = description },
            contentAlignment = Alignment.Center) { icon() }
}

@Composable
private fun StickyPaperColorMenu(color: Int, onColor: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    var draft by remember(color) { mutableIntStateOf(color) }
    fun dismiss() { open = false; custom = false; draft = color }
    Box {
        PillButton("Sticky note paper color", { draft = color; open = true }) {
            Canvas(Modifier.size(24.dp)) { drawCircle(Color(color)); drawCircle(Color(0x33000000), style = Stroke(1.dp.toPx())) }
        }
        DropdownMenu(open, ::dismiss) {
            if (custom) Column(Modifier.width(280.dp).padding(12.dp)) {
                ShapeColorPicker("Paper", draft, false) { it?.let { draft = it } }
                Row(Modifier.align(Alignment.End)) {
                    TextButton(onClick = ::dismiss) { Text("Cancel") }
                    TextButton(onClick = { onColor(draft); dismiss() }) { Text("Apply") }
                }
            } else {
                Text("Paper color", Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (STICKY_COLORS + SWATCH_BLACK).forEachIndexed { index, paper ->
                        ColorSwatch(Color(paper), color and 0xFFFFFF == paper and 0xFFFFFF,
                            if (paper == SWATCH_BLACK) "Black paper" else "Sticky paper color ${index + 1}", size = 28.dp) {
                            onColor(withInkRgb(color, paper)); dismiss()
                        }
                    }
                    SpectrumSwatch(color, size = 36.dp) { onColor(withInkRgb(color, it)); dismiss() }
                }
                DropdownMenuItem(text = { Text("Custom color and opacity…") }, onClick = { custom = true })
            }
        }
    }
}

@Composable
private fun SelectionColorMenu(color: Int, showColors: Boolean, onRgb: (Int) -> Unit,
    onOpacity: (Float) -> Unit, onPreview: (Float?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var preview by remember(color) { mutableIntStateOf(color) }
    DisposableEffect(Unit) { onDispose { onPreview(null) } }
    Box {
        PillButton(if (showColors) "Selection color" else "Selection opacity controls", { open = true }) {
            if (showColors) Canvas(Modifier.size(22.dp)) { drawCircle(Color(color)) }
            else AppGlyph(AppIcon.OPACITY)
        }
        DropdownMenu(open, { open = false; preview = color; onPreview(null) }) {
            Column(Modifier.width(280.dp).padding(12.dp)) {
                if (showColors) {
                    Text("Color", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        shapePalette.forEachIndexed { index, rgb ->
                            ColorSwatch(Color(rgb), color and 0xFFFFFF == rgb and 0xFFFFFF, "Selection color ${index + 1}", size = 24.dp) { onRgb(rgb) }
                        }
                    }
                }
                OpacityControl(preview, "Selection opacity", onValueChangeFinished = {
                    onOpacity((preview ushr 24) / 255f)
                    onPreview(null)
                }) {
                    preview = it
                    onPreview((it ushr 24) / 255f)
                }
            }
        }
    }
}

@Composable
private fun MenuSquare(description: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) { icon() }
}

/**
 * Border colour, line style, thickness and fill for every shape in a mixed selection (handwriting is not
 * changed). Shows the first shape's values; each change is one undo step.
 */
@Composable
private fun SelectionShapeStyle(notes: NoteViewModel, shapes: List<Ink>) {
    var open by remember { mutableStateOf(false) }
    val style = ShapeStyle.from(shapes.first())
    val fillable = shapes.firstOrNull { it.shape?.kind?.canFill == true }
    Box {
        PillButton("Shape style", { open = true }) { AppGlyph(AppIcon.LINE_STYLE, color = Color(0xFF2F6BFF)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Column(Modifier.width(300.dp).padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (shapes.size == 1) "1 shape in the selection" else "${shapes.size} shapes in the selection",
                    style = MaterialTheme.typography.labelMedium)
                Text("Line style", style = MaterialTheme.typography.labelLarge)
                LinePatternPicker(style.line, { line -> notes.restyleSelectedShapes { it.copy(line = line) } })
                var draft by remember(style.width) { mutableFloatStateOf(style.width.coerceIn(1f, 40f)) }
                Text("Thickness ${sliderPercentText(draft, 1f..40f)}", style = MaterialTheme.typography.labelLarge)
                StandardSlider(draft, { draft = wholePercentValue(it, 1f..40f) },
                    Modifier.fillMaxWidth().semantics { contentDescription = "Shape thickness" },
                    onValueChangeFinished = { notes.restyleSelectedShapes { it.copy(width = draft) } },
                    valueRange = 1f..40f, steps = WHOLE_PERCENT_STEPS)
                ShapeColorPicker("Border color", style.border, false) { color ->
                    if (color != null) notes.restyleSelectedShapes { it.copy(border = color) }
                }
                if (fillable != null) ShapeColorPicker("Fill color", ShapeStyle.from(fillable).fill, true) { color ->
                    notes.restyleSelectedShapes(fillOnly = true) { it.copy(fill = color) }
                }
            }
        }
    }
}
