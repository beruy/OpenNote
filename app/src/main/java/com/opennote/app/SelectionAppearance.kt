package com.opennote.app

import androidx.compose.ui.geometry.Rect

val Ink.canRecolorFromSelection: Boolean get() = !locked && !isBackground &&
    (tool == InkTool.PEN || tool == InkTool.HIGHLIGHTER || tool.isShape || tool == InkTool.TEXT)

internal val Ink.canSetSelectionOpacity: Boolean get() = canRecolorFromSelection ||
    (tool == InkTool.IMAGE && !locked && !isBackground)

internal fun Ink.withSelectionOpacity(opacity: Float): Ink {
    val alpha = opacity.coerceIn(.01f, 1f)
    return when {
        !canSetSelectionOpacity -> this
        tool == InkTool.IMAGE -> copy(opacity = alpha)
        tool.isShape -> copy(color = withInkOpacity(color, alpha), fillColor = fillColor?.let { withInkOpacity(it, alpha) })
        else -> copy(color = withInkOpacity(color, alpha))
    }
}

/** RGB edits preserve every object's individual alpha; unsupported and locked objects stay intact. */
fun NoteDocument.recolorSelectedInk(selection: Set<Int>, rgb: Int? = null, opacity: Float? = null): NoteDocument =
    replace(selection.mapNotNull { index ->
        strokes.getOrNull(index)?.let { ink ->
            val colored = if (rgb != null && ink.canRecolorFromSelection) ink.copy(color = withInkRgb(ink.color, rgb)) else ink
            index to (opacity?.let(colored::withSelectionOpacity) ?: colored)
        }
    }.toMap())

/** Screen coordinates: leave room for rotation handles, fall below, then clamp to the canvas. */
fun selectionMenuPosition(left: Float, top: Float, right: Float, bottom: Float,
    canvasWidth: Float, canvasHeight: Float, menuWidth: Float, menuHeight: Float,
    margin: Float, handleGap: Float, visible: Rect? = null): InkPoint {
    val area = visible?.takeIf { it.width > 0f && it.height > 0f } ?: Rect(0f, 0f, canvasWidth, canvasHeight)
    val above = top - handleGap - menuHeight
    val y = if (above >= area.top + margin) above else bottom + margin * 2
    return InkPoint(((left + right - menuWidth) / 2).coerceIn(area.left + margin,
        (area.right - menuWidth - margin).coerceAtLeast(area.left + margin)),
        y.coerceIn(area.top, (area.bottom - menuHeight).coerceAtLeast(area.top)))
}
