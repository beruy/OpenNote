package com.opennote.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInParent
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.hypot
import kotlin.math.roundToInt

const val MIN_TEXT_SIZE = 8f
const val MAX_TEXT_SIZE = 120f

/** Size (page units), color and style of a text box. */
data class TextFormat(val size: Float = 28f, val color: Int = 0xFF18243B.toInt(), val style: TextStyleSpec = TextStyleSpec()) {
    companion object {
        fun of(ink: Ink) = TextFormat(ink.width, ink.color, ink.textStyle)
    }
}

/** Text being typed directly on the page: an existing box ([index]) or a new one at [at]. */
data class InlineText(val index: Int?, val at: InkPoint, val text: String, val format: TextFormat)

private val TextBackgrounds = listOf(null, 0xFFFFF3B0.toInt(), 0xFFE3F0FF.toInt(), 0xFFE3F6E5.toInt(), 0xFFFDE2E4.toInt())
private val TextFillColors = TextBackgrounds.filterNotNull() + listOf(0xFF61D4E6, 0xFF8466C5, 0xFF005E70).map { it.toInt() }
private val TextColors = listOf(0xFF18243B, 0xFF2456D9, 0xFFBA2535, 0xFF1E8A4C, 0xFFF08C00, 0xFF7B3FC4).map { it.toInt() }

internal fun TextFont.composeFamily(): FontFamily = resId?.let { FontFamily(androidx.compose.ui.text.font.Font(it)) }
    ?: FontFamily(android.graphics.Typeface.create(family, android.graphics.Typeface.NORMAL))

/**
 * Formatting controls in the quick access bar: color, font, size, alignment, bold / italic /
 * underline / strike-through, and highlight. Changes apply at once to [format].
 */
@Composable
fun TextFormatBar(format: TextFormat, onChange: (TextFormat) -> Unit, onCustomColor: () -> Unit) {
    val style = format.style
    (TextColors + SWATCH_BLACK).forEach { color ->
        ColorSwatch(Color(color), format.color == color, if (color == SWATCH_BLACK) "Black text" else "Text color", size = 24.dp) {
            onChange(format.copy(color = color))
        }
    }
    CustomColorSwatch(onCustomColor)
    QuickDivider()
    var fonts by remember { mutableStateOf(false) }
    Box {
        QuickText("${style.font.label} ▾", fontFamily = style.font.composeFamily()) { fonts = true }
    }
    if (fonts) FontPicker(style.font, { fonts = false }) { font ->
        fonts = false; onChange(format.copy(style = style.copy(font = font)))
    }
    QuickText("−", icon = AppIcon.MINUS, enabled = format.size > MIN_TEXT_SIZE) { onChange(format.copy(size = (format.size - 2f).coerceAtLeast(MIN_TEXT_SIZE))) }
    var sizes by remember { mutableStateOf(false) }
    Box {
        QuickText("${format.size.roundToInt()}") { sizes = true }
        DropdownMenu(expanded = sizes, onDismissRequest = { sizes = false }) {
            listOf(12, 16, 20, 24, 28, 36, 48, 64, 80, 100).forEach { value ->
                DropdownMenuItem(leadingIcon = { AppGlyph(AppIcon.TEXT) }, text = { Text("$value") }, onClick = { sizes = false; onChange(format.copy(size = value.toFloat())) })
            }
        }
    }
    QuickText("+", icon = AppIcon.PLUS, enabled = format.size < MAX_TEXT_SIZE) { onChange(format.copy(size = (format.size + 2f).coerceAtMost(MAX_TEXT_SIZE))) }
    QuickDivider()
    TextAlignment.entries.forEach { alignment ->
        ToolbarButton(when (alignment) {
            TextAlignment.LEFT -> ToolbarIcon.ALIGN_LEFT; TextAlignment.CENTER -> ToolbarIcon.ALIGN_CENTER; TextAlignment.RIGHT -> ToolbarIcon.ALIGN_RIGHT
        }, "Align ${alignment.label.lowercase()}", style.alignment == alignment, size = 36.dp) {
            onChange(format.copy(style = style.copy(alignment = alignment)))
        }
    }
    QuickDivider()
    StyleToggle("Bold", AppIcon.BOLD, style.bold) { onChange(format.copy(style = style.copy(bold = !style.bold))) }
    StyleToggle("Italic", AppIcon.ITALIC, style.italic) { onChange(format.copy(style = style.copy(italic = !style.italic))) }
    StyleToggle("Underline", AppIcon.UNDERLINE, style.underline) { onChange(format.copy(style = style.copy(underline = !style.underline))) }
    StyleToggle("Strike-through", AppIcon.STRIKE, style.strike) { onChange(format.copy(style = style.copy(strike = !style.strike))) }
    QuickDivider()
    TextBackgroundControl(format, onChange)
    TextBackgrounds.forEach { background ->
        val selectedBackground = style.background?.and(0xFFFFFF) == background?.and(0xFFFFFF)
        Box(Modifier.size(32.dp).clip(RoundedCornerShape(6.dp)).clickable(role = Role.RadioButton) {
            val fill = background?.let { withInkRgb(style.background ?: it, it) }
            onChange(format.copy(style = style.copy(background = fill)))
        }.semantics { contentDescription = if (background == null) "No highlight" else "Highlight"; selected = selectedBackground },
            contentAlignment = Alignment.Center) {
            Box(Modifier.size(22.dp).background(background?.let { Color(it) } ?: Color.White, RoundedCornerShape(4.dp))
                .border(if (selectedBackground) 2.dp else 1.dp,
                    if (selectedBackground) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
                if (background == null) Text("A", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** Shared by the text toolbar and the compact menu on a selected text box. */
@Composable
internal fun TextBackgroundControl(format: TextFormat, onChange: (TextFormat) -> Unit, compact: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    val style = format.style
    val fill = style.background
    val rgb = fill?.and(0xFFFFFF)
    fun setFill(color: Int?) = onChange(format.copy(style = style.copy(background = color)))
    fun setRgb(color: Int) = setFill(withInkRgb(fill ?: 0xFF000000.toInt(), color))
    Box {
        if (compact) Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { open = true }
            .semantics { contentDescription = "Text background" }, contentAlignment = Alignment.Center) {
            if (fill != null) Box(Modifier.size(20.dp).background(Color(fill), RoundedCornerShape(4.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp)))
            else AppGlyph(AppIcon.FILL)
        } else QuickText("Text background") { open = true }
        DropdownMenu(open, { open = false }) {
            Column(Modifier.width(280.dp).padding(horizontal = 12.dp, vertical = 4.dp)) {
                Text("Fill color", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { setFill(null) }) { Text("None") }
                    (TextFillColors + SWATCH_BLACK).forEachIndexed { i, color ->
                        ColorSwatch(Color(color), rgb == (color and 0xFFFFFF), "Text fill color ${i + 1}", size = 24.dp) { setRgb(color and 0xFFFFFF) }
                    }
                    SpectrumSwatch(rgb?.let { it or 0xFF000000.toInt() } ?: TextFillColors.first(), size = 26.dp) { setRgb(it and 0xFFFFFF) }
                }
                var hex by remember(rgb) { mutableStateOf(rgb?.let { "%06X".format(it) }.orEmpty()) }
                OutlinedTextField(hex, { value ->
                    hex = value.filter { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }.take(6)
                    if (hex.length == 6) setRgb(hex.toInt(16))
                }, label = { Text("Custom fill (#RRGGBB)") }, singleLine = true)
                TextButton(onClick = { setFill(format.color) }) { Text("Use text color as fill") }
                fill?.let {
                    Text("Opacity: ${((it ushr 24) * 100f / 255f).roundToInt()}%")
                    StandardSlider((it ushr 24) / 255f, { alpha -> setFill((it and 0xFFFFFF) or ((alpha * 255).roundToInt() shl 24)) },
                        modifier = Modifier.semantics { contentDescription = "Text background opacity" })
                }
                TextBackgroundStep("Corner radius", (style.backgroundRounding * 100).roundToInt(), 100, "%") {
                    onChange(format.copy(style = style.copy(backgroundRounding = it / 100f)))
                }
                TextBackgroundStep("Padding", style.padding.roundToInt(), 40) {
                    onChange(format.copy(style = style.copy(padding = it.toFloat())))
                }
            }
        }
    }
}

@Composable
private fun TextBackgroundStep(label: String, value: Int, max: Int, unit: String = "", onChange: (Int) -> Unit) {
    Text("$label: ${sliderPercentText(value.toFloat(), 0f..max.toFloat())}" + if (max == 100) "" else " ($value$unit)")
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onChange(value - 1) }, enabled = value > 0) { AppGlyph(AppIcon.MINUS, description = "Decrease ${label.lowercase()}") }
        StandardSlider(value.toFloat(), { onChange(it.roundToInt()) }, valueRange = 0f..max.toFloat(),
            modifier = Modifier.weight(1f).semantics { contentDescription = "Text background ${label.lowercase()}" })
        IconButton(onClick = { onChange(value + 1) }, enabled = value < max) { AppGlyph(AppIcon.PLUS, description = "Increase ${label.lowercase()}") }
    }
}

@Composable
private fun StyleToggle(description: String, icon: AppIcon, on: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(36.dp).clip(RoundedCornerShape(8.dp))
        .background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
        .clickable(role = Role.Checkbox, onClick = onClick)
        .semantics { contentDescription = description; selected = on }, contentAlignment = Alignment.Center) {
        AppGlyph(icon, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * The text field drawn over the page while typing, matching the box's position, width, font and
 * size at the current zoom. The keyboard opens at once.
 */
@Composable
fun InlineTextEditor(edit: InlineText, existing: Ink?, view: PageViewport,
    onBoundsChange: (TextBounds?) -> Unit = {}, onTextChange: (String) -> Unit) {
    val page = view.pageSize
    val format = edit.format
    // The box: an existing text keeps its frame; a new one starts at the tap, up to 60% of the page wide.
    val (leftPage, topPage, widthPage) = if (existing != null && existing.points.size >= 4) {
        val a = existing.points[0]; val b = existing.points[1]
        Triple(a.x * page.width, a.y * page.height, hypot((b.x - a.x) * page.width, (b.y - a.y) * page.height))
    } else {
        // The new box widens with the text, the same way it will be saved.
        val w = textBoxWidth(edit.text, format.size, page, format.style)
        val x = edit.at.x.coerceIn(0f, 1f - w) * page.width
        Triple(x, edit.at.y * page.height, w * page.width)
    }
    val origin = view.toScreen(InkPoint(leftPage, topPage))
    val density = LocalDensity.current
    val style = format.style
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    // State-based input keeps the IME composition, selection, and Android 14+ handwriting gestures intact.
    val field = remember(edit.index, edit.at) { TextFieldState(edit.text) }
    val currentChange by rememberUpdatedState(onTextChange)
    val currentText by rememberUpdatedState(edit.text)
    LaunchedEffect(field) {
        snapshotFlow { field.text.toString() }.distinctUntilChanged().collect { text ->
            if (text != currentText) currentChange(text)
        }
    }
    LaunchedEffect(edit.text, field) {
        if (field.text.toString() != edit.text) field.edit { replace(0, length, edit.text) }
    }
    DisposableEffect(field) { onDispose { onBoundsChange(null) } }
    BasicTextField(state = field, inputTransformation = InputTransformation.maxLength(16000),
        textStyle = TextStyle(
            fontSize = with(density) { (format.size * view.scale).toSp() },
            color = Color(format.color),
            fontFamily = style.font.composeFamily(),
            fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal,
            textDecoration = TextDecoration.combine(listOfNotNull(
                TextDecoration.Underline.takeIf { style.underline }, TextDecoration.LineThrough.takeIf { style.strike })),
            textAlign = when (style.alignment) { TextAlignment.LEFT -> TextAlign.Start; TextAlignment.CENTER -> TextAlign.Center; TextAlignment.RIGHT -> TextAlign.End },
        ),
        cursorBrush = SolidColor(Color(0xFF2456D9)),
        modifier = Modifier.offset { IntOffset(origin.x.roundToInt(), origin.y.roundToInt()) }
            .width(with(density) { (widthPage * view.scale).toDp() })
            .heightIn(min = with(density) { (format.size * view.scale * 1.4f).toDp() })
            .background(style.background?.let { Color(it) } ?: Color.White.copy(alpha = 0.6f),
                RoundedCornerShape((style.backgroundRounding * 50).roundToInt()))
            .border(1.5.dp, Color(0xFF2456D9))
            .focusRequester(focus)
            .onGloballyPositioned {
                val bounds = it.boundsInParent()
                onBoundsChange(TextBounds(bounds.left, bounds.top, bounds.right, bounds.bottom))
            }.padding(with(density) { (style.inset(widthPage,
                textBoxHeight(edit.text, format.size, widthPage / page.width, page, style) * page.height) * view.scale).toDp() }))
}

/** Width (fraction of the page) for a new text box: fits its longest line, 12–60% of the page. */
fun textBoxWidth(text: String, size: Float, page: PageSize, style: TextStyleSpec = TextStyleSpec()): Float {
    val longest = text.lines().maxOfOrNull { it.length }?.coerceAtLeast(4) ?: 4
    return ((longest * size * 0.58f + 2 * style.padding) / page.width).coerceIn(0.12f, 0.6f)
}

/** Height (fraction of the page) that holds the text wrapped at [width] (fraction of the page). */
fun textBoxHeight(text: String, size: Float, width: Float, page: PageSize, style: TextStyleSpec = TextStyleSpec()): Float {
    var height = size * 1.35f + 2 * style.padding
    repeat(5) {
        val inset = style.inset(width * page.width, height)
        val charsPerLine = ((width * page.width - 2 * inset) / (size * 0.55f)).coerceAtLeast(1f)
        val lines = text.lines().sumOf { kotlin.math.ceil(it.length.coerceAtLeast(1) / charsPerLine).toInt() }
        height = lines * size * 1.35f + 2 * inset
    }
    return (height / page.height + 0.01f).coerceIn(0.02f, 0.95f)
}
