package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.unit.IntRect
import kotlin.math.roundToInt

/** Original line icons for the editor toolbar, drawn on a 24-unit grid. */
enum class ToolbarIcon { BACK, PAGES, ADD_PAGE, SEARCH, BOOKMARK, BOOKMARKED, UNDO, REDO, PEN, HIGHLIGHTER, ERASER,
    LASSO, SHAPE, TEXT, IMAGE, TABLE, LIBRARY, RULER, LASER, HAND, MORE, OUTLINE, MIC, FIT,
    ALIGN_LEFT, ALIGN_CENTER, ALIGN_RIGHT, SPLIT, STICKY, BRUSH, QUICK_SWITCH, TAPE, SETTINGS,
    VIEW, NAVIGATION_MENU, QUICK_CONTROLS, ADD, SELECT, CLOSE, READ_ALOUD }

@Composable
fun ToolbarGlyph(icon: ToolbarIcon, color: Color, modifier: Modifier = Modifier, accent: Color = color) {
    AppGlyph(when (icon) {
        ToolbarIcon.BACK -> AppIcon.BACK_ARROW
        ToolbarIcon.PAGES -> AppIcon.GRID
        ToolbarIcon.QUICK_SWITCH -> AppIcon.STACK
        ToolbarIcon.VIEW -> AppIcon.EYE
        ToolbarIcon.NAVIGATION_MENU -> AppIcon.NAVIGATION_MENU
        ToolbarIcon.QUICK_CONTROLS -> AppIcon.CHEVRON_DOWN
        ToolbarIcon.ADD -> AppIcon.PLUS
        ToolbarIcon.SELECT -> AppIcon.SELECT_CIRCLE
        ToolbarIcon.CLOSE -> AppIcon.CLOSE
        ToolbarIcon.ADD_PAGE -> AppIcon.ADD_PAGE
        ToolbarIcon.SEARCH -> AppIcon.SEARCH
        ToolbarIcon.BOOKMARK -> AppIcon.BOOKMARK
        ToolbarIcon.BOOKMARKED -> AppIcon.BOOKMARKED
        ToolbarIcon.UNDO -> AppIcon.UNDO
        ToolbarIcon.REDO -> AppIcon.REDO
        ToolbarIcon.PEN -> AppIcon.PEN
        ToolbarIcon.BRUSH -> AppIcon.BRUSH
        ToolbarIcon.HIGHLIGHTER -> AppIcon.HIGHLIGHTER
        ToolbarIcon.ERASER -> AppIcon.ERASER
        ToolbarIcon.LASSO -> AppIcon.LASSO
        ToolbarIcon.SHAPE -> AppIcon.SHAPE
        ToolbarIcon.TEXT -> AppIcon.TEXT
        ToolbarIcon.IMAGE -> AppIcon.IMAGE
        ToolbarIcon.TABLE -> AppIcon.TABLE
        ToolbarIcon.LIBRARY -> AppIcon.LIBRARY
        ToolbarIcon.RULER -> AppIcon.RULER
        ToolbarIcon.LASER -> AppIcon.LASER
        ToolbarIcon.HAND -> AppIcon.HAND
        ToolbarIcon.MORE -> AppIcon.MORE
        ToolbarIcon.OUTLINE -> AppIcon.OUTLINE
        ToolbarIcon.MIC -> AppIcon.MIC
        ToolbarIcon.FIT -> AppIcon.FIT
        ToolbarIcon.ALIGN_LEFT -> AppIcon.ALIGN_LEFT
        ToolbarIcon.ALIGN_CENTER -> AppIcon.ALIGN_CENTER
        ToolbarIcon.ALIGN_RIGHT -> AppIcon.ALIGN_RIGHT
        ToolbarIcon.SPLIT -> AppIcon.SPLIT
        ToolbarIcon.STICKY -> AppIcon.STICKY
        ToolbarIcon.TAPE -> AppIcon.TAPE
        ToolbarIcon.SETTINGS -> AppIcon.SETTINGS
        ToolbarIcon.READ_ALOUD -> AppIcon.SPEAKER
    }, modifier, color, accent)
}

/** An icon-only toolbar button with a tinted rounded background when selected. */
@Composable
fun ToolbarButton(icon: ToolbarIcon, description: String, selected: Boolean = false, enabled: Boolean = true,
    accent: Color = MaterialTheme.colorScheme.primary, size: Dp = 44.dp, onClick: () -> Unit) {
    val toolbarAction = LocalEditorToolbarAction.current
    val recorder = LocalToolAnchorRecorder.current
    val floating = LocalFloatingToolbar.current
    val scheme = MaterialTheme.colorScheme
    val tint = when {
        !enabled -> scheme.onSurfaceVariant.copy(alpha = 0.35f)
        selected && floating -> scheme.onSurface
        selected -> scheme.primary
        floating -> scheme.onSurface
        else -> scheme.onSurfaceVariant
    }
    val background = when {
        selected && floating -> if (scheme.surface.luminance() > .5f) Color(0xFFC4E7F7) else scheme.primaryContainer
        selected -> scheme.primaryContainer
        floating && icon == ToolbarIcon.VIEW -> scheme.surfaceVariant.copy(alpha = 0.55f)
        else -> Color.Transparent
    }
    Box(Modifier.size(size).onGloballyPositioned { coordinates ->
        if (recorder != null) {
            val bounds = coordinates.boundsInWindow()
            recorder(description,IntRect(bounds.left.roundToInt(),bounds.top.roundToInt(),bounds.right.roundToInt(),bounds.bottom.roundToInt()))
        }
    }.clip(CircleShape)
        .background(background)
        .clickable(enabled = enabled, role = Role.Button, onClick = { toolbarAction(); onClick() })
        .semantics { contentDescription = description; this.selected = selected },
        contentAlignment = Alignment.Center) {
        ToolbarGlyph(icon, tint, accent = if (enabled) accent else tint)
    }
}

/** The small dot preserves the color itself while marking the active preset. */
@Composable
fun ColorSwatch(color: Color, selected: Boolean, description: String, size: Dp = 30.dp, onClick: () -> Unit) {
    val toolbarAction = LocalEditorToolbarAction.current
    Box(Modifier.size(size + 8.dp).clip(CircleShape).clickable(role = Role.RadioButton, onClick = { toolbarAction(); onClick() })
        .semantics { contentDescription = description; this.selected = selected }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(size - 4.dp).background(color, CircleShape)
            .border(0.5.dp, Color(0x33000000), CircleShape))
        if (selected) Box(Modifier.align(Alignment.BottomCenter).size(4.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape))
    }
}

/** Black, offered next to every set of ready-made colours. */
const val SWATCH_BLACK = 0xFF000000.toInt()

/**
 * A rainbow swatch that opens the colour spectrum, for picking any colour by eye. [initial] is
 * where the spectrum starts; [allowOpacity] adds the opacity slider.
 */
@Composable
fun SpectrumSwatch(initial: Int, allowOpacity: Boolean = false, size: Dp = 26.dp, square: Boolean = false, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val shape = if (square) androidx.compose.foundation.shape.RoundedCornerShape(6.dp) else CircleShape
    Box(Modifier.size(size).clip(shape).background(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green,
        Color.Cyan, Color.Blue, Color.Magenta, Color.Red))).clickable(role = Role.Button) { open = true }
        .semantics { contentDescription = "Color spectrum" })
    if (open) CustomInkColorDialog(initial or (if (allowOpacity) 0 else 0xFF000000.toInt()), allowOpacity,
        onDismiss = { open = false }) { open = false; onPick(it) }
}

/** The "more colors" swatch: a color wheel that opens the custom color dialog. */
@Composable
fun CustomColorSwatch(onClick: () -> Unit) {
    val toolbarAction = LocalEditorToolbarAction.current
    Box(Modifier.size(38.dp).clip(CircleShape).clickable(role = Role.Button, onClick = { toolbarAction(); onClick() })
        .semantics { contentDescription = "Custom color" }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(26.dp).background(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green,
            Color.Cyan, Color.Blue, Color.Magenta, Color.Red)), CircleShape))
    }
}

/** A stroke-width preset drawn as a short line of that thickness. */
@Composable
fun WidthPreset(width: Float, selected: Boolean, color: Color, description: String = "Width ${width.toInt()}", onClick: () -> Unit) {
    val toolbarAction = LocalEditorToolbarAction.current
    Box(Modifier.size(width = 40.dp, height = 40.dp).clip(CircleShape)
        .clickable(role = Role.RadioButton, onClick = { toolbarAction(); onClick() })
        .semantics { contentDescription = description; this.selected = selected }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(width = 26.dp, height = 20.dp)) {
            drawLine(color, Offset(2f, size.height / 2), Offset(size.width - 2f, size.height / 2),
                (width * 1.6f).coerceIn(2f, size.height), cap = StrokeCap.Round)
        }
        if (selected) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp).size(4.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape))
    }
}

/** The floating mini toolbar under the main toolbar (Notewise calls it the quick access bar). */
@Composable
fun QuickAccessBar(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Surface(modifier, shape = RoundedCornerShape(28.dp), tonalElevation = 0.dp, shadowElevation = 3.dp,
        color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.heightIn(min = 46.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp), content = content)
    }
}

@Composable
fun QuickDivider() {
    VerticalDivider(Modifier.height(24.dp).padding(horizontal = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
fun QuickText(label: String, enabled: Boolean = true, selected: Boolean = false, icon: AppIcon? = null, fontFamily: androidx.compose.ui.text.font.FontFamily? = null,
    anchorName: String? = null, onClick: () -> Unit) {
    val recorder=LocalToolAnchorRecorder.current
    TextButton(onClick = onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        modifier=Modifier.onGloballyPositioned { coordinates ->
            if(anchorName!=null && recorder!=null) {
                val bounds=coordinates.boundsInWindow()
                recorder(anchorName,IntRect(bounds.left.roundToInt(),bounds.top.roundToInt(),bounds.right.roundToInt(),bounds.bottom.roundToInt()))
            }
        },
        colors = ButtonDefaults.textButtonColors(contentColor = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface)) {
        val symbolOnly = label == "+" || label == "−"
        val menu = label.endsWith("▾")
        if (icon != null) {
            AppGlyph(icon, Modifier.size(18.dp), description = if (symbolOnly) {
                if (label == "+") "Increase" else "Decrease"
            } else null)
            if (!symbolOnly) Spacer(Modifier.width(6.dp))
        }
        if (!symbolOnly || icon == null) Text(label.removeSuffix("▾").trimEnd(),
            style = MaterialTheme.typography.labelLarge, fontFamily = fontFamily, maxLines = 1)
        if (menu) { Spacer(Modifier.width(4.dp)); AppGlyph(AppIcon.CHEVRON_DOWN, Modifier.size(14.dp)) }
    }
}
