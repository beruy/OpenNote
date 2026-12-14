package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Paint

private val GhostBlue = Color(0xFF2456D9)

/** The selection following the finger across pages; [origin] is this box's position in root coordinates. */
@Composable
internal fun BoxScope.CrossPageGhost(drag: CrossPageDrag, origin: Offset) {
    Canvas(Modifier.matchParentSize()) {
        drag.targetBounds?.let { bounds ->
            drawRoundRect(GhostBlue.copy(alpha = .9f), bounds.topLeft - origin, bounds.size,
                CornerRadius(6f * density), style = Stroke(3f * density))
        }
        val local = drag.pointer - origin
        val view = placedViewport(drag.pageSize, size.width, size.height, drag.scale,
            local.x - drag.grab.x * drag.scale, local.y - drag.grab.y * drag.scale)
        // One layer, so overlapping strokes keep a single, even transparency.
        drawContext.canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = .65f })
        try { drag.strokes.forEach { drawPageInk(it, view) } } finally { drawContext.canvas.restore() }
        if (drag.target >= 0) drawGuideLabel("Move to page ${drag.target + 1}", Offset(local.x, local.y - 30f * density))
    }
}
