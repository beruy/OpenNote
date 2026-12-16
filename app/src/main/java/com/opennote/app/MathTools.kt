package com.opennote.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** The math symbol bar and the scientific calculator float over the page; each is moved by its grip. */
@Composable
internal fun MathPanels(notes: NoteViewModel) {
    val reader = LocalReader.current
    val reading = reader?.notebookReading
    if (!notes.showMathBar && !notes.showCalculator && !notes.readAloudActive && !notes.showLayers && reading == null) return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val width = with(density) { maxWidth.toPx() }
        val height = with(density) { maxHeight.toPx() }
        if (notes.showMathBar) FloatingPanel(notes, "math_bar", Offset(with(density) { 24.dp.toPx() }, with(density) { 76.dp.toPx() }),
            width, height, "Move the symbol bar") { grip -> MathSymbolBar(notes, grip) }
        if (notes.showCalculator) FloatingPanel(notes, "calculator",
            Offset((width - with(density) { 436.dp.toPx() }).coerceAtLeast(0f), with(density) { 150.dp.toPx() }),
            width, height, "Move the calculator") { grip -> CalculatorPanel(notes, grip) }
        if (notes.showLayers) FloatingPanel(notes, "layers",
            Offset((width - with(density) { 356.dp.toPx() }).coerceAtLeast(0f), with(density) { 120.dp.toPx() }),
            width, height, "Move the layers window") { grip -> LayersPanel(notes, grip) }
        if (notes.readAloudActive) FloatingPanel(notes, "read_aloud",
            Offset(((width - with(density) { 640.dp.toPx() }) / 2).coerceAtLeast(0f), (height - with(density) { 140.dp.toPx() }).coerceAtLeast(0f)),
            width, height, "Move the read-aloud player") { grip -> ReadAloudBar(notes, grip) }
        if (reader != null && reading != null) FloatingPanel(notes, "reader_read_aloud",
            Offset(((width - with(density) { 720.dp.toPx() }) / 2).coerceAtLeast(0f), (height - with(density) { 140.dp.toPx() }).coerceAtLeast(0f)),
            width, height, "Move the read-aloud player") { grip ->
            NotebookReadAloudBar(reading, shownPage = notes.notebook.current, onVoices = { reader.showSettings(notes) }, onClose = reader::stopNotebookReading, grip = grip)
        }
    }
}

/**
 * A panel at a remembered place; dragging its grip moves it, and it always keeps a corner on screen.
 * [content] places the grip (described by [gripDescription]) where the panel wants it.
 */
@Composable
private fun FloatingPanel(notes: NoteViewModel, key: String, default: Offset, width: Float, height: Float,
    gripDescription: String, content: @Composable (PanelGrip) -> Unit) {
    var offset by remember(key) { mutableStateOf(notes.panelOffset(key) ?: default) }
    val margin = with(LocalDensity.current) { 64.dp.toPx() }
    fun kept(value: Offset) = Offset(value.x.coerceIn(0f, (width - margin).coerceAtLeast(0f)),
        value.y.coerceIn(0f, (height - margin).coerceAtLeast(0f)))
    val drag = Modifier.pointerInput(key, width, height) {
        detectDragGestures(onDragEnd = { notes.savePanelOffset(key, offset) }) { change, drag ->
            change.consume()
            offset = kept(offset + drag)
        }
    }
    Box(Modifier.offset { kept(offset).let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }) { content(PanelGrip(drag, gripDescription)) }
}

/** The drag handle of a floating panel: the gesture that moves the panel and its spoken description. */
internal class PanelGrip(val drag: Modifier, val description: String)

@Composable
internal fun Grip(grip: PanelGrip) {
    Box(grip.drag.size(36.dp).semantics { contentDescription = grip.description }, contentAlignment = Alignment.Center) {
        Text("⠿", fontSize = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MathSymbolBar(notes: NoteViewModel, grip: PanelGrip) {
    var group by remember { mutableIntStateOf(0) }
    var info by remember { mutableStateOf<String?>(null) }
    Surface(Modifier.widthIn(max = 760.dp), shape = RoundedCornerShape(14.dp), tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Column(Modifier.padding(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Grip(grip)
                // The tabs scroll sideways when they do not fit, so the close button always stays visible.
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MATH_SYMBOL_GROUPS.forEachIndexed { index, (name, _) ->
                        FilterChip(group == index, { group = index; info = null }, label = { Text(name) })
                    }
                }
                IconButton(onClick = notes::toggleMathBar) { AppGlyph(AppIcon.CLOSE, description = "Close the symbol bar") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                MATH_SYMBOL_GROUPS[group].second.forEach { symbol ->
                    Box(Modifier.widthIn(min = 40.dp).height(40.dp).clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { notes.insertMathSymbol(symbol); info = symbol.description.ifEmpty { null } }
                        .padding(horizontal = 6.dp)
                        .semantics { contentDescription = symbol.description.ifEmpty { symbol.label } },
                        contentAlignment = Alignment.Center) { Text(symbol.label, fontSize = 20.sp) }
                }
            }
            info?.let {
                Text(it, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private class CalculatorKey(val label: String, val weight: Float = 1f, val strong: Boolean = false, val action: (NoteViewModel) -> Unit)
private fun type(label: String, text: String = label) = CalculatorKey(label) { it.typeInCalculator(text) }

private val CALCULATOR_KEYS: List<List<CalculatorKey>> = listOf(
    listOf(CalculatorKey("AC") { it.clearCalculator() }, CalculatorKey("⌫") { it.calculatorBackspace() },
        type("("), type(")"), type("Ans"), type("÷")),
    listOf(type("sin", "sin("), type("cos", "cos("), type("tan", "tan("), type("ln", "ln("), type("log", "log("), type("×")),
    listOf(type("sin⁻¹", "asin("), type("cos⁻¹", "acos("), type("tan⁻¹", "atan("), type("√"), type("x²", "²"), type("−")),
    listOf(type("7"), type("8"), type("9"), type("xʸ", "^"), type("∛"), type("+")),
    listOf(type("4"), type("5"), type("6"), type("×10ⁿ", "×10^"), type("n!", "!"), type("π")),
    listOf(type("1"), type("2"), type("3"), type("x⁻¹", "⁻¹"), type("|x|", "abs("), type("e")),
    listOf(type("°"), type("′"), type("″")),
    listOf(type("0"), type("."), CalculatorKey("=", 2f, strong = true) { it.evaluateCalculator() },
        CalculatorKey("Insert", 2f) { it.insertCalculatorResult() }))

@Composable
private fun CalculatorPanel(notes: NoteViewModel, grip: PanelGrip) {
    if (notes.calculatorMinimized) {
        // A small chip in the calculator's place; dragging its grip moves it, tapping it opens the calculator again.
        Surface(shape = RoundedCornerShape(24.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Grip(grip)
                Row(Modifier.clip(RoundedCornerShape(24.dp)).clickable { notes.minimizeCalculator(false) }
                    .padding(start = 4.dp, end = 14.dp, top = 8.dp, bottom = 8.dp)
                    .semantics { contentDescription = "Open the calculator" }, verticalAlignment = Alignment.CenterVertically) {
                    AppGlyph(AppIcon.GRID)
                    Spacer(Modifier.width(8.dp))
                    Text(notes.calculatorHistory.firstOrNull()?.second ?: "Calculator", Modifier.widthIn(max = 200.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        return
    }
    val input = notes.calculatorInput
    val preview = if (input.text.isBlank()) null else notes.calculatorPreview()
    // Sized for writing with the S Pen on a tablet: large, bold text and keys.
    Surface(Modifier.width(420.dp), shape = RoundedCornerShape(16.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Grip(grip)
                Text("Calculator", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontSize = 18.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = notes::toggleCalculatorDegrees) {
                    Text(if (notes.calculatorDegrees) "DEG" else "RAD", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
                // Results as decimals or as degrees/hours, minutes and seconds.
                TextButton(onClick = notes::toggleCalculatorSexagesimal) {
                    Text(if (notes.calculatorSexagesimal) "°′″" else "DEC", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
                IconButton(onClick = { notes.minimizeCalculator(true) }, Modifier.semantics { contentDescription = "Minimize the calculator" }) {
                    Text("—", fontSize = 18.sp)
                }
                IconButton(onClick = notes::toggleCalculator) { AppGlyph(AppIcon.CLOSE, description = "Close the calculator") }
            }
            // Read-only for the on-screen keyboard: the keys below and the symbol bar type into it.
            OutlinedTextField(input, { notes.calculatorInput = it }, Modifier.fillMaxWidth(), readOnly = true, singleLine = true,
                textStyle = MaterialTheme.typography.titleLarge.copy(fontSize = 30.sp, fontWeight = FontWeight.Bold))
            Text(when {
                preview == null -> " "
                preview.isSuccess -> "= ${preview.getOrNull()}"
                else -> preview.exceptionOrNull()?.message ?: "Cannot calculate"
            }, Modifier.fillMaxWidth(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (preview?.isFailure == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                fontSize = 22.sp, fontWeight = FontWeight.Bold)
            notes.calculatorHistory.take(3).forEach { (expression, result) ->
                Text("$expression = $result", Modifier.fillMaxWidth().clickable { notes.typeInCalculator(result) }.padding(vertical = 2.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            CALCULATOR_KEYS.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { key ->
                        Box(Modifier.weight(key.weight).height(52.dp).clip(RoundedCornerShape(8.dp))
                            .background(if (key.strong) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { key.action(notes) }, contentAlignment = Alignment.Center) {
                            Text(key.label, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                                color = if (key.strong) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}
