package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

private const val MIN_PEN_WIDTH = 1f

/**
 * Pen settings: style, thickness, pressure sensitivity, stabilization, and color. Changes apply
 * at once, so the preview and the next stroke always match what the panel shows.
 */
@Composable
fun PenPanel(notes: NoteViewModel, colors: List<Pair<String, Color>>, onCustomColor: () -> Unit, onDismiss: () -> Unit) {
    val color = notes.penColor
    val style = notes.penStyle
    val brush = style.isBrush
    val maxWidth = style.maxDrawingWidth
    var width by remember(brush, notes.penWidth) { mutableFloatStateOf(notes.penWidth) }
    var sensitivity by remember(brush, notes.pressureSensitivity) { mutableFloatStateOf(notes.pressureSensitivity) }
    fun setWidth(value: Float) {
        width = wholePercentValue(value.coerceIn(MIN_PEN_WIDTH, maxWidth), MIN_PEN_WIDTH..maxWidth)
        notes.selectPenWidth(width)
    }
    ToolSettingsPanel(onDismissRequest = onDismiss,
        title = { Text(if (notes.penStyle.isBrush) "Creative brush" else "Pen") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        text = {
            Column(Modifier.widthIn(max = 460.dp).heightIn(max = 600.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PenPreview(style, color, width, sensitivity, lineStyle = notes.penLineStyle)
                Text(if (brush) "Brush type" else "Pen type", style = MaterialTheme.typography.labelLarge)
                DrawingStylePicker(style, notes::selectPenStyle)

                Text("Thickness", style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = width > MIN_PEN_WIDTH, onClick = { setWidth(stepWholePercent(width, MIN_PEN_WIDTH..maxWidth, -1)) }) { AppGlyph(AppIcon.MINUS, description = "Decrease") }
                    StandardSlider(width, { width = wholePercentValue(it, MIN_PEN_WIDTH..maxWidth) },
                        onValueChangeFinished = { setWidth(width) },
                        valueRange = MIN_PEN_WIDTH..maxWidth, steps = WHOLE_PERCENT_STEPS,
                        modifier = Modifier.weight(1f).semantics { contentDescription = if (brush) "Brush thickness" else "Pen thickness" })
                    TextButton(enabled = width < maxWidth, onClick = { setWidth(stepWholePercent(width, MIN_PEN_WIDTH..maxWidth, 1)) }) { AppGlyph(AppIcon.PLUS, description = "Increase") }
                    Text(sliderPercentText(width, MIN_PEN_WIDTH..maxWidth), Modifier.width(44.dp))
                }

                LinePatternPicker(notes.penLineStyle, notes::selectPenLineStyle)
                OpacityControl(color, onColor = notes::selectPenColor)

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Hold to draw shape", style = MaterialTheme.typography.labelLarge)
                        Text("Keep the tip down briefly at the end to make an editable shape or curve.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(notes.holdToShape, notes::selectHoldToShape,
                        modifier = Modifier.semantics { contentDescription = "Hold to draw shape" })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Auto shapes while writing", style = MaterialTheme.typography.labelLarge)
                        Text("Convert large shapes and curves when you lift the pen.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(notes.autoShapes, notes::selectAutoShapes, Modifier.semantics { contentDescription = "Auto shapes while writing" })
                }
                if (notes.holdToShape || notes.autoShapes) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Auto-start shape editing", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    Switch(notes.autoEditPenShape, notes::selectAutoEditPenShape, Modifier.semantics { contentDescription = "Auto-start shape editing" })
                }
                if (!brush) Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Scribble to erase", style = MaterialTheme.typography.labelLarge)
                        Text("Scribble back and forth over writing to erase it.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(notes.scribbleToErase, notes::selectScribbleToErase,
                        modifier = Modifier.semantics { contentDescription = "Scribble to erase" })
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Circle to lasso", style = MaterialTheme.typography.labelLarge)
                        Text("Circle objects and hold the pen still to select them.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(notes.circleToLasso, notes::selectCircleToLasso, Modifier.semantics { contentDescription = "Circle to lasso" })
                }

                if (style.usesPressure) {
                    Text("Pressure sensitivity ${(sensitivity * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge)
                    StandardSlider(sensitivity, { sensitivity = it },
                        modifier = Modifier.semantics { contentDescription = "Pressure sensitivity" },
                        onValueChangeFinished = { notes.selectPressureSensitivity(sensitivity) })
                }

                var level by remember(brush, notes.stabilization) { mutableFloatStateOf(notes.stabilization.toFloat()) }
                Text("Stabilization ${sliderPercentText(level, 0f..MAX_STABILIZATION.toFloat())}",
                    style = MaterialTheme.typography.labelLarge)
                StandardSlider(level, { level = it }, onValueChangeFinished = { notes.selectStabilization(level.roundToInt()) },
                    modifier = Modifier.semantics { contentDescription = "Stabilization" },
                    valueRange = 0f..MAX_STABILIZATION.toFloat(), steps = MAX_STABILIZATION - 1)
                Text("Smooths shaky lines as you write. Keeps the pen tip aligned; ruler and protractor strokes stay exact.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                Text("Color", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    colors.forEach { (name,value) -> ColorSwatch(value,(value.toArgb() and 0xFFFFFF) == (color and 0xFFFFFF),"$name ink") {
                        notes.selectPenColor(withInkRgb(color,value.toArgb()))
                    } }
                    CustomColorSwatch(onCustomColor)
                }
                HorizontalDivider()
                Text(if (brush) "Favorite brushes" else "Favorite pens", style = MaterialTheme.typography.labelLarge)
                notes.penPresets.forEachIndexed { index, preset ->
                    if (preset.style.isBrush != brush) return@forEachIndexed
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { notes.applyPenPreset(preset) }, modifier = Modifier.weight(1f)) {
                            Box(Modifier.size(14.dp).background(Color(preset.color), CircleShape))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text("${preset.style.label} · ${sliderPercentText(preset.width, MIN_PEN_WIDTH..maxWidth)}")
                                val pressure = preset.pressureSensitivity?.let { "Pressure ${sliderPercentText(it)}" }
                                val smoothing = preset.stabilization?.let { "Stabilization ${sliderPercentText(it.toFloat(), 0f..MAX_STABILIZATION.toFloat())}" }
                                val details = listOfNotNull(pressure, smoothing)
                                if (details.isNotEmpty()) Text(details.joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                            }
                            LinePatternSample(preset.lineStyle, Modifier.width(34.dp).height(24.dp), Color(preset.color))
                        }
                        IconButton(onClick = { notes.removePenPreset(index) }) {
                            AppGlyph(AppIcon.CLOSE, description = "Remove ${preset.style.label} favorite")
                        }
                    }
                }
                TextButton(onClick = notes::savePenPreset, enabled = notes.penPresets.count { it.style.isBrush == brush } < 8) {
                    Text(if (brush) "Save current brush as favorite" else "Save current pen as favorite")
                }
            }
        })
}

@Composable
internal fun DrawingStylePicker(current: PenStyle, onStyle: (PenStyle) -> Unit) {
    if (current.isBrush) { BrushStylePicker(current,onStyle); return }
    val tint = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        drawingStyles(false).forEach { style ->
            Surface(Modifier.weight(1f),shape = RoundedCornerShape(14.dp),
                color = if (current == style) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.fillMaxWidth().selectable(current == style,role = Role.RadioButton,onClick = { onStyle(style) })
                    .padding(vertical = 6.dp),horizontalAlignment = Alignment.CenterHorizontally) {
                    PenPreview(style,tint.toArgb(),3f,.8f,modifier = Modifier.fillMaxWidth().height(30.dp),showDots = false)
                    Text(style.label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/** An S-shaped sample stroke with rising and falling pressure, drawn with the real ink renderer. */
@Composable
internal fun PenPreview(style: PenStyle, color: Int, width: Float, sensitivity: Float,
    modifier: Modifier = Modifier,
    lineStyle: ShapeLineStyle = ShapeLineStyle.SOLID, tool: InkTool = InkTool.PEN,
    highlighterSquareTip: Boolean = false, showDots: Boolean = true, straight: Boolean = false) {
    val dots = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .18f)
    Canvas(modifier.fillMaxWidth().height(96.dp).clipToBounds()) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val spacing = 24.dp.toPx()
        var x = spacing / 2
        while (showDots && x < size.width) {
            var y = spacing / 2
            while (y < size.height) {
                drawCircle(dots, .8.dp.toPx(), androidx.compose.ui.geometry.Offset(x, y)); y += spacing
            }
            x += spacing
        }
        val fit = PageViewport(size.width, size.height)
        // Zoom so that the page's width fills the preview; the page centre is in the middle.
        val view = fit.copy(zoom = size.width / PAGE_WIDTH / fit.fitScale)
        val halfBand = size.height / view.scale / 2 * 0.55f
        val count = 80
        val points = List(count) { i ->
            val t = i / (count - 1f)
            val x = 0.08f + 0.84f * t
            val y = PAGE_HEIGHT / 2 + if (straight) 0f else halfBand * sin(2 * PI * t).toFloat()
            val pressure = adjustPressure(0.25f + 0.75f * sin(PI * t).toFloat(), sensitivity)
            InkPoint(x, y / PAGE_HEIGHT, pressure)
        }
        val strokeWidth = if (tool == InkTool.HIGHLIGHTER) highlighterWidth(width) else width * 2f * style.widthScale
        drawPageInk(Ink(points, color, strokeWidth, tool = tool, penStyle = style, lineStyle = lineStyle, highlighterSquareTip = highlighterSquareTip), view)
    }
}
