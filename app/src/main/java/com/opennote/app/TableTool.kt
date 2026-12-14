package com.opennote.app

import androidx.core.graphics.withClip

import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

const val MAX_TABLE_ROWS = 30
const val MAX_TABLE_COLUMNS = 12
internal const val TABLE_HEADER_STYLE_MAGIC = "OPENNOTE-TABLE-4"

/**
 * A table object: [cells] are stored row by row. [columnWeights] and [rowWeights] are relative
 * sizes. [headerColor] is the tint of enabled headers. Stored in [Ink.text] (see [encode]); the ink's
 * four points are the table's corners, so it moves, resizes, rotates and erases like a text box.
 */
data class TableData(
    val rows: Int,
    val columns: Int,
    val cells: List<String> = List(rows * columns) { "" },
    val columnWeights: List<Float> = List(columns) { 1f },
    val rowWeights: List<Float> = List(rows) { 1f },
    val headerColor: Int? = DEFAULT_TABLE_HEADER,
    val borderColor: Int = 0xFF4A5568.toInt(),
    val headerColumn: Boolean = false,
    val borderWidth: Float = 1.6f,
    val fillColor: Int? = null,
    val merges: List<TableMerge> = emptyList(),
    val headerRow: Boolean = true,
    /** Cells with a look of their own, keyed by row * columns + column of the cell (a merged cell's top-left). */
    val cellStyles: Map<Int, CellStyle> = emptyMap(),
) {
    init {
        require(cellStyles.keys.all { it in 0 until rows * columns } && cellStyles.values.none { it.isPlain })
        require(merges.size <= rows * columns)
        require(merges.all { it.top >= 0 && it.left >= 0 && it.bottom in it.top until rows && it.right in it.left until columns && !it.single })
        require(merges.indices.none { i -> (i + 1 until merges.size).any { merges[i].overlaps(merges[it]) } })
        require(borderWidth.isFinite() && borderWidth in 0.5f..8f)
        require(rows in 1..MAX_TABLE_ROWS && columns in 1..MAX_TABLE_COLUMNS)
        require(cells.size == rows * columns && columnWeights.size == columns && rowWeights.size == rows)
        require(columnWeights.all { it.isFinite() && it > 0f } && rowWeights.all { it.isFinite() && it > 0f })
    }

    val hasHeaderRow: Boolean get() = headerRow && headerColor != null

    fun isHeaderCell(row: Int, column: Int): Boolean = (row == 0 && hasHeaderRow) || (column == 0 && headerColumn)
    fun cellBackground(row: Int, column: Int): Int? = cellStyle(row, column)?.fill
        ?: if (isHeaderCell(row, column)) headerColor ?: DEFAULT_TABLE_HEADER else fillColor

    /** The cell's own look (a merged cell's, for any of its cells), or null. */
    fun cellStyle(row: Int, column: Int): CellStyle? = anchor(row, column).let { (r, c) -> cellStyles[r * columns + c] }
    /** [change] applied to the look of every cell in [area]. */
    fun withCellStyle(area: TableMerge, change: (CellStyle) -> CellStyle): TableData {
        val next = cellStyles.toMutableMap()
        for (r in area.top..minOf(area.bottom, rows - 1)) for (c in area.left..minOf(area.right, columns - 1)) {
            val (ar, ac) = anchor(r, c)
            val key = ar * columns + ac
            val style = change(next[key] ?: CellStyle())
            if (style.isPlain) next.remove(key) else next[key] = style
        }
        return copy(cellStyles = next)
    }
    /** Width of the line between two cells (either may be outside the table): the thicker own width, else the table's. */
    fun edgeWidth(a: Pair<Int, Int>?, b: Pair<Int, Int>?): Float =
        listOfNotNull(a, b).mapNotNull { (r, c) -> cellStyle(r, c)?.border }.maxOrNull() ?: borderWidth
    private fun movedStyles(columnsAfter: Int, move: (Int, Int) -> Pair<Int, Int>?): Map<Int, CellStyle> =
        cellStyles.mapNotNull { (key, style) -> move(key / columns, key % columns)?.let { (r, c) -> r * columnsAfter + c to style } }.toMap()

    fun cell(row: Int, column: Int): String = anchor(row, column).let { (r, c) -> cells[r * columns + c] }
    fun withCell(row: Int, column: Int, text: String): TableData = anchor(row, column).let { (r, c) ->
        copy(cells = cells.toMutableList().also { it[r * columns + c] = text })
    }

    fun insertRow(at: Int): TableData {
        if (rows >= MAX_TABLE_ROWS) return this
        val list = cells.toMutableList()
        list.addAll(at.coerceIn(0, rows) * columns, List(columns) { "" })
        val position = at.coerceIn(0, rows)
        return copy(rows = rows + 1, cells = list, merges = merges.map { it.inserted(position, true) }, rowWeights = rowWeights.toMutableList().also { it.add(position, 1f) },
            cellStyles = movedStyles(columns) { r, c -> (if (r >= position) r + 1 else r) to c })
    }
    fun removeRow(at: Int): TableData {
        if (rows <= 1 || at !in 0 until rows) return this
        return copy(rows = rows - 1, cells = cellsAfterDeletion(at, true), merges = merges.mapNotNull { it.deleted(at, true) },
            rowWeights = rowWeights.filterIndexed { i, _ -> i != at },
            cellStyles = movedStyles(columns) { r, c -> if (r == at) null else (if (r > at) r - 1 else r) to c })
    }
    fun insertColumn(at: Int): TableData {
        if (columns >= MAX_TABLE_COLUMNS) return this
        val position = at.coerceIn(0, columns)
        val list = (0 until rows).flatMap { r -> (0 until columns).map { c -> cells[r * columns + c] }.toMutableList().also { it.add(position, "") } }
        return copy(columns = columns + 1, cells = list, merges = merges.map { it.inserted(position, false) }, columnWeights = columnWeights.toMutableList().also { it.add(position, 1f) },
            cellStyles = movedStyles(columns + 1) { r, c -> r to (if (c >= position) c + 1 else c) })
    }
    fun removeColumn(at: Int): TableData {
        if (columns <= 1 || at !in 0 until columns) return this
        return copy(columns = columns - 1, cells = cellsAfterDeletion(at, false), merges = merges.mapNotNull { it.deleted(at, false) },
            columnWeights = columnWeights.filterIndexed { i, _ -> i != at },
            cellStyles = movedStyles(columns - 1) { r, c -> if (c == at) null else r to (if (c > at) c - 1 else c) })
    }

    /** Cell under a point given in the table's own unit square (0..1 across and down). */
    fun cellAt(x: Float, y: Float): Pair<Int, Int>? {
        if (x !in 0f..1f || y !in 0f..1f) return null
        fun pick(weights: List<Float>, at: Float): Int {
            val total = weights.sum(); var edge = 0f
            weights.forEachIndexed { i, w -> edge += w / total; if (at <= edge) return i }
            return weights.lastIndex
        }
        return anchor(pick(rowWeights, y), pick(columnWeights, x))
    }

    fun encode(): String = buildString {
        // Cell looks need format 5; tables without them keep the older formats older app versions read.
        val styled = cellStyles.isNotEmpty()
        append(when {
            styled -> CELL_STYLE_MAGIC
            !headerRow -> TABLE_HEADER_STYLE_MAGIC
            merges.isNotEmpty() -> MERGED_MAGIC
            else -> TABLE_MAGIC
        }).append('\n')
        append(rows).append('\n').append(columns).append('\n')
        append(columnWeights.joinToString(",")).append('\n')
        append(rowWeights.joinToString(",")).append('\n')
        append(headerColor?.let { Integer.toHexString(it) } ?: "-").append('\n')
        append(Integer.toHexString(borderColor)).append('\n')
        append(headerColumn).append('\n')
        append(borderWidth).append('\n')
        append(fillColor?.let { Integer.toHexString(it) } ?: "-").append('\n')
        if (styled || !headerRow || merges.isNotEmpty()) append(merges.joinToString(";") { "${it.top},${it.left},${it.bottom},${it.right}" }).append('\n')
        if (styled) {
            append(headerRow).append('\n')
            append(cellStyles.entries.sortedBy { it.key }.joinToString(";") { (key, style) ->
                "$key:${style.fill?.let { Integer.toHexString(it) } ?: "-"}:${style.border ?: "-"}"
            }).append('\n')
        }
        append(cells.joinToString("\t") { it.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t") })
    }

    companion object {
        private const val TABLE_MAGIC = "OPENNOTE-TABLE-2"
        private const val MERGED_MAGIC = "OPENNOTE-TABLE-3"
        private const val LEGACY_MAGIC = "OPENNOTE-TABLE-1"
        private const val CELL_STYLE_MAGIC = "OPENNOTE-TABLE-5"

        fun decode(text: String): TableData? = runCatching {
            val magic = text.substringBefore('\n')
            val legacy = magic == LEGACY_MAGIC
            val styled = magic == CELL_STYLE_MAGIC
            val hasMergeLine = magic == MERGED_MAGIC || magic == TABLE_HEADER_STYLE_MAGIC || styled
            val count = when (magic) {
                LEGACY_MAGIC -> 8
                TABLE_MAGIC -> 11
                MERGED_MAGIC, TABLE_HEADER_STYLE_MAGIC -> 12
                CELL_STYLE_MAGIC -> 14
                else -> error("Unsupported table format")
            }
            val lines = text.split('\n', limit = count)
            require(lines.size == count)
            val headerRow = if (styled) lines[11].toBooleanStrict() else magic != TABLE_HEADER_STYLE_MAGIC
            val styles = if (!styled || lines[12].isEmpty()) emptyMap() else lines[12].split(';').associate { item ->
                val parts = item.split(':'); require(parts.size == 3)
                parts[0].toInt() to CellStyle(parts[1].takeIf { it != "-" }?.let { java.lang.Long.parseLong(it, 16).toInt() },
                    parts[2].takeIf { it != "-" }?.toFloat())
            }
            val rows = lines[1].toInt(); val columns = lines[2].toInt()
            require(rows in 1..MAX_TABLE_ROWS && columns in 1..MAX_TABLE_COLUMNS)
            val cells = splitCells(lines.last())
            TableData(rows, columns, if (cells.size == rows * columns) cells else List(rows * columns) { cells.getOrElse(it) { "" } },
                lines[3].split(',').map(String::toFloat), lines[4].split(',').map(String::toFloat),
                lines[5].takeIf { it != "-" }?.let { java.lang.Long.parseLong(it, 16).toInt() },
                java.lang.Long.parseLong(lines[6], 16).toInt(),
                headerColumn = if (legacy) false else lines[7].toBooleanStrict(),
                borderWidth = if (legacy) 1.6f else lines[8].toFloat(),
                fillColor = if (legacy) null else lines[9].takeIf { it != "-" }?.let { java.lang.Long.parseLong(it, 16).toInt() },
                merges = if (!hasMergeLine || lines[10].isEmpty()) emptyList() else lines[10].split(';').map { item ->
                    val parts = item.split(',').map(String::toInt); require(parts.size == 4)
                    TableMerge(parts[0], parts[1], parts[2], parts[3])
                }, headerRow = headerRow, cellStyles = styles)
        }.getOrNull()

        private fun splitCells(raw: String): List<String> {
            val result = mutableListOf<String>()
            val current = StringBuilder()
            var escaped = false
            raw.forEach { c ->
                when {
                    escaped -> { current.append(when (c) { 'n' -> '\n'; 't' -> '\t'; else -> c }); escaped = false }
                    c == '\\' -> escaped = true
                    c == '\t' -> { result += current.toString(); current.clear() }
                    else -> current.append(c)
                }
            }
            result += current.toString()
            return result
        }
    }
}

/** A cell's own look: [fill] instead of the table's colour, [border] as the width of its lines. */
data class CellStyle(val fill: Int? = null, val border: Float? = null) {
    init { require(border == null || border.isFinite() && border in 0.5f..8f) }
    val isPlain: Boolean get() = fill == null && border == null
}

/** Colours offered for a single cell. */
internal val tableCellQuickColors = listOf(0xFFFFFFFF.toInt(), DEFAULT_TABLE_HEADER, 0xFFE3F2D9.toInt(), 0xFFFFF0C2.toInt(),
    0xFFFADBD8.toInt(), 0xFFEDE3F7.toInt(), 0xFFFFD6A5.toInt(), 0xFFB7E4C7.toInt(), 0xFFFFADAD.toInt(), 0xFFD0D5DD.toInt())

const val DEFAULT_TABLE_HEADER = 0xFFDCE8F7.toInt()
/** Header colors offered in the table editor. */
val tableHeaderColors = listOf(DEFAULT_TABLE_HEADER, 0xFFE3F2D9.toInt(), 0xFFFFF0C2.toInt(), 0xFFFADBD8.toInt(), 0xFFEDE3F7.toInt())

val Ink.table: TableData? get() = if (tool == InkTool.TABLE) TableData.decode(text) else null

/**
 * A new table centred on [center] (normalized page coordinates). Cells are about 32 mm wide and
 * 10 mm high, shrunk if needed so the table fits on the page.
 */
fun tableInk(rows: Int, columns: Int, pageSize: PageSize, center: InkPoint = InkPoint(0.5f, 0.4f),
    color: Int = 0xFF18243B.toInt(), data: TableData = TableData(rows, columns)): Ink {
    require(data.rows == rows && data.columns == columns)
    val cellWidth = 150f; val cellHeight = 48f
    val scale = minOf(1f, pageSize.width * 0.9f / (cellWidth * columns), pageSize.height * 0.9f / (cellHeight * rows))
    val w = cellWidth * columns * scale / pageSize.width
    val h = cellHeight * rows * scale / pageSize.height
    val left = (center.x - w / 2).coerceIn(0f, 1f - w)
    val top = (center.y - h / 2).coerceIn(0f, 1f - h)
    return Ink(objectPoints(left, top, left + w, top + h), color, 22f * scale.coerceAtLeast(0.6f), InkTool.TABLE, text = data.encode())
}

/** Draws a table into the object's local frame (0..width, 0..height) on a native canvas. */
fun drawTableContent(native: android.graphics.Canvas, data: TableData, ink: Ink, width: Float, height: Float, scale: Float) {
    val totalW = data.columnWeights.sum(); val totalH = data.rowWeights.sum()
    val xs = data.columnWeights.runningFold(0f) { acc, w -> acc + w / totalW * width }
    val ys = data.rowWeights.runningFold(0f) { acc, h -> acc + h / totalH * height }
    val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    for (r in 0 until data.rows) for (c in 0 until data.columns) {
        if (data.hiddenCell(r, c)) continue
        val merge = data.mergeAt(r, c)
        data.cellBackground(r, c)?.let { color ->
            fill.color = color; native.drawRect(xs[c], ys[r], xs[(merge?.right ?: c) + 1], ys[(merge?.bottom ?: r) + 1], fill)
        }
    }
    val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = data.borderColor; strokeWidth = data.borderWidth * scale; style = android.graphics.Paint.Style.STROKE
    }
    // Each line takes the width of the cells on either side; thin lines first so thick ones cover them.
    val segments = mutableListOf<Pair<Float, FloatArray>>()
    for (c in 0..data.columns) for (r in 0 until data.rows) {
        if (c in 1 until data.columns && data.anchor(r, c - 1) == data.anchor(r, c)) continue
        val width = data.edgeWidth((r to c - 1).takeIf { c > 0 }, (r to c).takeIf { c < data.columns })
        segments += width to floatArrayOf(xs[c], ys[r], xs[c], ys[r + 1])
    }
    for (r in 0..data.rows) for (c in 0 until data.columns) {
        if (r in 1 until data.rows && data.anchor(r - 1, c) == data.anchor(r, c)) continue
        val width = data.edgeWidth((r - 1 to c).takeIf { r > 0 }, (r to c).takeIf { r < data.rows })
        segments += width to floatArrayOf(xs[c], ys[r], xs[c + 1], ys[r])
    }
    segments.sortedBy { it.first }.forEach { (width, p) ->
        line.strokeWidth = width * scale
        native.drawLine(p[0], p[1], p[2], p[3], line)
    }
    val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = ink.color; textSize = (ink.width * scale).coerceAtLeast(1f)
    }
    val bold = TextPaint(paint).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD }
    val pad = 6f * scale
    for (r in 0 until data.rows) for (c in 0 until data.columns) {
        if (data.hiddenCell(r, c)) continue
        val merge = data.mergeAt(r, c)
        val endColumn = (merge?.right ?: c) + 1; val endRow = (merge?.bottom ?: r) + 1
        val text = data.cell(r, c)
        if (text.isEmpty()) continue
        val cellW = (xs[endColumn] - xs[c] - 2 * pad).roundToInt().coerceAtLeast(1)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, if (data.isHeaderCell(r, c)) bold else paint, cellW)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build()
        native.withClip(xs[c], ys[r], xs[endColumn], ys[endRow]) {
            // Centred vertically when it fits, otherwise starting at the top of the cell.
            val free = ys[endRow] - ys[r] - layout.height
            translate(xs[c] + pad, ys[r] + if (free > 0) free / 2 else pad)
            layout.draw(this)
        }
    }
}

/** Compact table panel with a live preview; insertion is committed as one undoable page edit. */
@Composable
fun TableDialog(initial: TableData, onDismiss: () -> Unit, onChange: (TableData) -> Unit = {}, onInsert: (TableData) -> Unit) {
    var data by remember { mutableStateOf(initial) }
    // Every choice is remembered at once, so it is kept even when the window is closed without inserting.
    LaunchedEffect(data) { if (data != initial) onChange(data) }
    ToolSettingsPanel(onDismissRequest = onDismiss, title = { Text("Table") }, text = {
        Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TableOptions(data, { data = it }, allowCounts = true)
        }
    }, confirmButton = {
        TextButton(onClick = onDismiss) { Text("Cancel") }
        TextButton(onClick = { onInsert(data) }) { AppActionLabel(AppIcon.TABLE, "Insert") }
    })
}

/** Border, fill, header colours and size of an existing table, applied when the reader presses Apply. */
@Composable
fun TableStyleDialog(initial: TableData, onDismiss: () -> Unit, onApply: (TableData) -> Unit) {
    var data by remember { mutableStateOf(initial) }
    ToolSettingsPanel(onDismissRequest = onDismiss, title = { Text("Table style") }, text = {
        Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TableOptions(data, { data = it }, allowCounts = true)
        }
    }, confirmButton = {
        TextButton(onClick = onDismiss) { Text("Cancel") }
        TextButton(onClick = { onApply(data) }, enabled = data != initial) { Text("Apply") }
    })
}

/** Quick colours offered in the selection menu. */
internal val tableBorderQuickColors = listOf(0xFF4A5568.toInt(), 0xFF18243B.toInt(), 0xFF2456D9.toInt(), 0xFFBA2535.toInt(),
    0xFF25864B.toInt(), 0xFFFFB300.toInt(), 0xFF853AC7.toInt())
internal val tableFillQuickColors = listOf(0xFFFFFFFF.toInt()) + tableHeaderColors.drop(1)
internal val tableHeaderQuickColors = tableHeaderColors + listOf(0xFFFFD6A5.toInt(), 0xFFCFE8FF.toInt())

@Composable
private fun TableOptions(data: TableData, onChange: (TableData) -> Unit, allowCounts: Boolean = false) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(104.dp).padding(6.dp)) {
        val previewData = data.copy(cells = List(data.rows * data.columns) { "" })
        val preview = tableInk(data.rows, data.columns, PageSize(), data = previewData)
        drawTableContent(drawContext.canvas.nativeCanvas, previewData, preview, size.width, size.height, density)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Header row", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(data.hasHeaderRow, { onChange(data.copy(headerRow = it, headerColor = data.headerColor ?: DEFAULT_TABLE_HEADER)) },
            Modifier.semantics { contentDescription = "Header row" })
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Header column", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(data.headerColumn, { onChange(data.copy(headerColumn = it)) },
            Modifier.semantics { contentDescription = "Header column" })
    }
    if (allowCounts) {
        TableStepper("Column count", data.columns.toString(), data.columns > 1, data.columns < MAX_TABLE_COLUMNS,
            { onChange(data.removeColumn(data.columns - 1)) }, { onChange(data.insertColumn(data.columns)) })
        TableStepper("Row count", data.rows.toString(), data.rows > 1, data.rows < MAX_TABLE_ROWS,
            { onChange(data.removeRow(data.rows - 1)) }, { onChange(data.insertRow(data.rows)) })
    }
    TableStepper("Border width", String.format(java.util.Locale.ROOT, "%.1f", data.borderWidth), data.borderWidth > 0.5f, data.borderWidth < 8f,
        { onChange(data.copy(borderWidth = (data.borderWidth - 0.5f).coerceAtLeast(0.5f))) },
        { onChange(data.copy(borderWidth = (data.borderWidth + 0.5f).coerceAtMost(8f))) })
    TableColors("Border color", data.borderColor, listOf(0xFF4A5568.toInt()) + shapePalette, false) {
        onChange(data.copy(borderColor = requireNotNull(it)))
    }
    TableColors("Fill color", data.fillColor, tableHeaderColors + listOf(0xFFFFFFFF.toInt()), true) {
        onChange(data.copy(fillColor = it))
    }
    // Turning both headers off is how a table has no header colour.
    if (data.hasHeaderRow || data.headerColumn) TableColors("Header color", data.headerColor ?: DEFAULT_TABLE_HEADER,
        tableHeaderColors, false) { onChange(data.copy(headerRow = data.hasHeaderRow, headerColor = it)) }
}

@Composable
private fun TableStepper(label: String, value: String, decrease: Boolean, increase: Boolean,
    onDecrease: () -> Unit, onIncrease: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        IconButton(onClick = onDecrease, enabled = decrease, modifier = Modifier.size(36.dp)) {
            AppGlyph(AppIcon.MINUS, Modifier.size(18.dp), description = "Decrease $label")
        }
        Text(value, Modifier.widthIn(min = 26.dp), style = MaterialTheme.typography.labelLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        IconButton(onClick = onIncrease, enabled = increase, modifier = Modifier.size(36.dp)) {
            AppGlyph(AppIcon.PLUS, Modifier.size(18.dp), description = "Increase $label")
        }
    }
}

@Composable
private fun TableColors(label: String, selected: Int?, colors: List<Int>, none: Boolean, onChange: (Int?) -> Unit) {
    var custom by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
        Box {
            IconButton(onClick = { custom = true }, modifier = Modifier.size(36.dp)) {
                if (selected == null) AppGlyph(AppIcon.OPACITY, Modifier.size(20.dp), description = "Custom $label")
                else Box(Modifier.size(21.dp).background(Color(selected), CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                    .semantics { contentDescription = "Custom $label" })
            }
            DropdownMenu(custom, { custom = false }) {
                Column(Modifier.width(252.dp).padding(12.dp)) {
                    ShapeColorPicker(label, selected, none,
                        palette = colors.distinct().mapIndexed { index, color -> "$label ${index + 1}" to color },
                        onChange = onChange)
                }
            }
        }
    }
}

/** Spreadsheet-like editor: type in cells, add or remove rows and columns, pick the header color. */
@Composable
fun TableEditorDialog(initial: TableData, initialCell: Pair<Int, Int>?, fontSize: Float,
    onDismiss: () -> Unit, onApply: (TableData, Float) -> Unit) {
    var data by remember { mutableStateOf(initial) }
    var focus by remember { mutableStateOf(initialCell ?: (0 to 0)) }
    var size by remember { mutableFloatStateOf(fontSize) }
    var selecting by remember { mutableStateOf(false) }
    var rangeStart by remember { mutableStateOf(focus) }
    var choosingEnd by remember { mutableStateOf(false) }
    val startMerge = data.mergeAt(rangeStart.first, rangeStart.second)
    val endMerge = data.mergeAt(focus.first, focus.second)
    val area = TableMerge(minOf(rangeStart.first, focus.first), minOf(rangeStart.second, focus.second),
        maxOf(startMerge?.bottom ?: rangeStart.first, endMerge?.bottom ?: focus.first),
        maxOf(startMerge?.right ?: rangeStart.second, endMerge?.right ?: focus.second))
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Edit table") }, text = {
        Column(Modifier.heightIn(max = 620.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TableOptions(data, { data = it })
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val (fr, fc) = focus
                AssistChip(enabled = data.rows < MAX_TABLE_ROWS, onClick = { data = data.insertRow(fr) }, label = { Text("Row above") }, leadingIcon = { AppGlyph(AppIcon.TABLE, Modifier.size(18.dp)) })
                AssistChip(enabled = data.rows < MAX_TABLE_ROWS, onClick = { data = data.insertRow(fr + 1); focus = fr + 1 to fc }, label = { Text("Row below") }, leadingIcon = { AppGlyph(AppIcon.TABLE, Modifier.size(18.dp)) })
                AssistChip(enabled = data.columns < MAX_TABLE_COLUMNS, onClick = { data = data.insertColumn(fc) }, label = { Text("Column left") }, leadingIcon = { AppGlyph(AppIcon.TABLE, Modifier.size(18.dp)) })
                AssistChip(enabled = data.columns < MAX_TABLE_COLUMNS, onClick = { data = data.insertColumn(fc + 1); focus = fr to fc + 1 }, label = { Text("Column right") }, leadingIcon = { AppGlyph(AppIcon.TABLE, Modifier.size(18.dp)) })
                AssistChip(enabled = data.rows > 1, onClick = {
                    data = data.removeRow(fr); focus = fr.coerceAtMost(data.rows - 1) to fc
                }, label = { Text("Delete row") }, leadingIcon = { AppGlyph(AppIcon.TRASH, Modifier.size(18.dp)) })
                AssistChip(enabled = data.columns > 1, onClick = {
                    data = data.removeColumn(fc); focus = fr to fc.coerceAtMost(data.columns - 1)
                }, label = { Text("Delete column") }, leadingIcon = { AppGlyph(AppIcon.TRASH, Modifier.size(18.dp)) })
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(selecting, { selecting = !selecting; rangeStart = focus; choosingEnd = false }, label = { Text("Select cells") })
                AssistChip(enabled = selecting && data.mergeCells(area) != data, onClick = {
                    data = data.mergeCells(area); focus = area.top to area.left; selecting = false
                }, label = { Text("Merge cells") })
                AssistChip(enabled = data.mergeAt(focus.first, focus.second) != null, onClick = {
                    data = data.splitCell(focus.first, focus.second)
                }, label = { Text("Split cell") })
                AssistChip(onClick = { data = data.copy(columnWeights = List(data.columns) { 1f }) }, label = { Text("Equal columns") })
                AssistChip(onClick = { data = data.copy(rowWeights = List(data.rows) { 1f }) }, label = { Text("Equal rows") })
            }
            if (selecting) Text("Tap the first cell, then the opposite corner. Turn Select cells off to type.", style = MaterialTheme.typography.bodySmall)
            TableCellStyleControls(data, area) { data = it }
            Box(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
                Box(Modifier.width((data.columns * 120).dp).height((data.rows * 52).dp)) {
                    for (r in 0 until data.rows) for (c in 0 until data.columns) {
                        if (data.hiddenCell(r, c)) continue
                        val merged = data.mergeAt(r, c)
                        val selected = if (selecting) area.contains(r, c) else focus == (r to c)
                        val frame = Modifier.offset(x = (c * 120).dp, y = (r * 52).dp)
                            .width(((1 + (merged?.right ?: c) - c) * 120).dp)
                            .height(((1 + (merged?.bottom ?: r) - r) * 52).dp)
                            .background(data.cellBackground(r, c)?.let { Color(it) } ?: MaterialTheme.colorScheme.surface)
                            .border(if (selected) 2.dp else 0.5.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                        if (selecting) Box(frame.clickable {
                            if (!choosingEnd) { rangeStart = r to c; focus = rangeStart; choosingEnd = true }
                            else { focus = r to c; choosingEnd = false }
                        }.padding(8.dp)) { Text(data.cell(r, c), style = MaterialTheme.typography.bodySmall) }
                        else BasicTextField(data.cell(r, c), { value -> if (value.length <= 16000) data = data.withCell(r, c, value) },
                            textStyle = TextStyle(fontSize = 15.sp, fontWeight = if (data.isHeaderCell(r, c)) FontWeight.Bold else FontWeight.Normal,
                                color = MaterialTheme.colorScheme.onSurface), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = frame.onFocusGained { focus = r to c; rangeStart = focus }.padding(8.dp))
                    }
                }
            }
            if (data.encode().length > 16000) Text("This table contains too much text. Shorten it before saving.", color = MaterialTheme.colorScheme.error)
            Text("Text size: ${sliderPercentText(size, 10f..48f)} (${size.roundToInt()})", style = MaterialTheme.typography.labelLarge)
            StandardSlider(size.coerceIn(10f, 48f), { size = it }, valueRange = 10f..48f)
        }
    }, confirmButton = { TextButton(enabled = data.encode().length <= 16000, onClick = { onApply(data, size) }) { Text("Done") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

/** Fill colour and line width of the chosen cell, or of every cell in the chosen area. */
@Composable
private fun TableCellStyleControls(data: TableData, area: TableMerge, onChange: (TableData) -> Unit) {
    val style = data.cellStyle(area.top, area.left)
    val label = if (area.single || data.mergeAt(area.top, area.left) == area) "Cell ${area.top + 1}, ${area.left + 1}"
        else "${(area.bottom - area.top + 1) * (area.right - area.left + 1)} cells"
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)) {
        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                if (style != null) TextButton(onClick = { onChange(data.withCellStyle(area) { CellStyle() }) }) { Text("Reset cell") }
            }
            Text("Fill", style = MaterialTheme.typography.labelMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // The first choice gives the cell back the table's own colour.
                Box(Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)).background(Color.White)
                    .border(if (style?.fill == null) 2.dp else 1.dp, if (style?.fill == null) MaterialTheme.colorScheme.primary else Color(0x33000000), RoundedCornerShape(6.dp))
                    .clickable { onChange(data.withCellStyle(area) { it.copy(fill = null) }) }
                    .semantics { contentDescription = "Table colour" }, contentAlignment = Alignment.Center) { Text("∅", color = Color(0xFF8A94A6)) }
                (tableCellQuickColors + SWATCH_BLACK).forEach { color ->
                    val on = style?.fill == color
                    Box(Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)).background(Color(color))
                        .border(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else Color(0x33000000), RoundedCornerShape(6.dp))
                        .clickable { onChange(data.withCellStyle(area) { it.copy(fill = color) }) }
                        .semantics { contentDescription = "Cell colour" })
                }
                SpectrumSwatch(style?.fill ?: data.fillColor ?: 0xFFFFFFFF.toInt(), allowOpacity = true, size = 28.dp, square = true) { picked ->
                    onChange(data.withCellStyle(area) { it.copy(fill = picked) })
                }
            }
            val width = style?.border ?: data.borderWidth
            TableStepper("Cell lines ${if (style?.border == null) "(as table)" else ""}".trim(), String.format(java.util.Locale.ROOT, "%.1f", width),
                width > 0.5f, width < 8f,
                { onChange(data.withCellStyle(area) { it.copy(border = (width - 0.5f).coerceAtLeast(0.5f)) }) },
                { onChange(data.withCellStyle(area) { it.copy(border = (width + 0.5f).coerceAtMost(8f)) }) })
        }
    }
}

private fun Modifier.onFocusGained(action: () -> Unit): Modifier = onFocusChanged { if (it.isFocused) action() }

/** The table cell under a normalized page point, following the table's corners (also when rotated). */
fun Ink.tableCellAt(point: InkPoint, pageSize: PageSize): Pair<Int, Int>? {
    val data = table ?: return null
    if (points.size < 4) return null
    fun page(p: InkPoint) = InkPoint(p.x * pageSize.width, p.y * pageSize.height)
    val a = page(points[0]); val b = page(points[1]); val d = page(points[3]); val p = page(point)
    val ux = b.x - a.x; val uy = b.y - a.y; val vx = d.x - a.x; val vy = d.y - a.y
    val det = ux * vy - uy * vx
    if (kotlin.math.abs(det) < 1e-6f) return null
    val px = p.x - a.x; val py = p.y - a.y
    val s = (px * vy - py * vx) / det
    val t = (ux * py - uy * px) / det
    return data.cellAt(s, t)
}
