package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** Visible labels and selected semantics keep the compact tools accessible. */
@Composable
internal fun EditorToolButton(tool: EditorTool, label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
        Column(Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .widthIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            ToolbarGlyph(when (tool) {
                EditorTool.PEN -> ToolbarIcon.PEN
                EditorTool.HIGHLIGHTER -> ToolbarIcon.HIGHLIGHTER
                EditorTool.ERASER -> ToolbarIcon.ERASER
                EditorTool.LASSO -> ToolbarIcon.LASSO
                EditorTool.SHAPE -> ToolbarIcon.SHAPE
                EditorTool.LASER -> ToolbarIcon.LASER
                EditorTool.HAND -> ToolbarIcon.HAND
                EditorTool.TEXT -> ToolbarIcon.TEXT
                EditorTool.TAPE -> ToolbarIcon.TAPE
            },
                color.copy(alpha = if (enabled) 1f else 0.38f))
            Text(label, style = MaterialTheme.typography.labelSmall, color = color,
                modifier = Modifier.padding(top = 3.dp))
        }
    }
}
