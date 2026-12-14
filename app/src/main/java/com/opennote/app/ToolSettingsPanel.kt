package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

val LocalToolAnchorRecorder = staticCompositionLocalOf<((String, IntRect) -> Unit)?> { null }
val LocalToolPanelAnchor = staticCompositionLocalOf<IntRect?> { null }
val LocalToolPanelPosition = staticCompositionLocalOf { ToolbarPosition.TOP }

class ToolPanelPosition(private val tool: IntRect?, private val margin: Int,
    private val position: ToolbarPosition = ToolbarPosition.TOP): PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize,
        layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val anchor = tool ?: IntRect(margin,margin,margin,margin)
        val x = when (position) {
            ToolbarPosition.LEFT -> anchor.right + margin
            ToolbarPosition.RIGHT -> anchor.left - margin - popupContentSize.width
            else -> anchor.left + anchor.width / 2 - popupContentSize.width / 2
        }
        val y = when (position) {
            ToolbarPosition.BOTTOM -> anchor.top - margin - popupContentSize.height
            ToolbarPosition.TOP -> anchor.bottom + margin
            else -> anchor.top
        }
        return IntOffset(x.coerceIn(margin,(windowSize.width-popupContentSize.width-margin).coerceAtLeast(margin)),
            y.coerceIn(margin,(windowSize.height-popupContentSize.height-margin).coerceAtLeast(margin)))
    }
}

/** Toolbar-attached details; no centered dialog or dimmed page behind the controls. */
@Composable
fun ToolSettingsPanel(onDismissRequest: () -> Unit, title: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit, panelWidth: Dp = 340.dp, text: @Composable () -> Unit) {
    val anchor = LocalToolPanelAnchor.current
    val side = LocalToolPanelPosition.current
    val window = LocalWindowInfo.current.containerSize
    val view = LocalView.current
    val density = LocalDensity.current
    val margin = with(density) { 8.dp.roundToPx() }
    val frame = android.graphics.Rect().also(view::getWindowVisibleDisplayFrame)
    val onScreen = IntArray(2).also(view::getLocationOnScreen)
    val inWindow = IntArray(2).also(view::getLocationInWindow)
    val windowTopOnScreen = onScreen[1] - inWindow[1]
    val visibleTop = (frame.top - windowTopOnScreen).coerceIn(0, window.height)
    val visibleBottom = (frame.bottom - windowTopOnScreen).coerceIn(visibleTop, window.height)
    val popupWindowHeight = frame.height().takeIf { it > 0 }?.coerceAtMost(window.height) ?: window.height
    val visibleWidth = frame.width().takeIf { it > 0 }?.coerceAtMost(window.width) ?: window.width
    val width = with(density) { (visibleWidth-2*margin).coerceAtLeast(1).toDp() }.coerceAtMost(panelWidth)
    val available = when (side) {
        ToolbarPosition.TOP -> minOf(visibleBottom, popupWindowHeight)-maxOf(anchor?.bottom ?: margin, visibleTop)-2*margin
        ToolbarPosition.BOTTOM -> minOf(anchor?.top ?: visibleBottom, visibleBottom)-visibleTop-2*margin
        else -> visibleBottom-visibleTop-2*margin
    }
    val height = with(density) { available.coerceAtLeast(1).toDp() }.coerceAtMost(620.dp)
    val provider = remember(anchor,margin,side) { ToolPanelPosition(anchor,margin,side) }
    Popup(popupPositionProvider = provider,onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true,clippingEnabled = true)) {
        Surface(Modifier.width(width).heightIn(max = height).semantics { contentDescription = "Tool settings panel" },
            shape = RoundedCornerShape(22.dp),shadowElevation = 12.dp,color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp,end = 4.dp),verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { ProvideTextStyle(MaterialTheme.typography.titleMedium) { title() } }
                    IconButton(onClick = onDismissRequest) { AppGlyph(AppIcon.CLOSE,Modifier.semantics { contentDescription = "Close tool settings" }) }
                }
                Box(Modifier.weight(1f,fill = false).padding(horizontal = 16.dp)) { text() }
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp),horizontalArrangement = Arrangement.End) { confirmButton() }
            }
        }
    }
}
