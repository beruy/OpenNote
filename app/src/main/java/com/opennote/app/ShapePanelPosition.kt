package com.opennote.app

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider

/** Anchor coordinates are in the window, so zoom and page panning never move the toolbar panel. */
class ShapePanelPosition(private val toolbar: IntRect?, private val margin: Int): PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val anchor=toolbar ?: IntRect(margin,margin,windowSize.width-margin,margin)
        val maxX=(windowSize.width-popupContentSize.width-margin).coerceAtLeast(margin)
        val maxY=(windowSize.height-popupContentSize.height-margin).coerceAtLeast(margin)
        return IntOffset((anchor.right-popupContentSize.width).coerceIn(margin,maxX),anchor.top.coerceIn(margin,maxY))
    }
}
