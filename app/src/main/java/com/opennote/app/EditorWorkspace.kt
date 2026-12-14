package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Reserves space for the toolbar instead of covering paper or rotating button labels. */
@Composable
fun EditorWorkspace(position: ToolbarPosition, modifier: Modifier = Modifier,
    toolbar: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    when (position) {
        ToolbarPosition.TOP, ToolbarPosition.BOTTOM -> Column(modifier) {
            if (position == ToolbarPosition.TOP) toolbar()
            Column(Modifier.weight(1f).fillMaxWidth(), content = content)
            if (position == ToolbarPosition.BOTTOM) toolbar()
        }
        ToolbarPosition.LEFT, ToolbarPosition.RIGHT -> Row(modifier) {
            if (position == ToolbarPosition.LEFT) toolbar()
            Column(Modifier.weight(1f).fillMaxHeight(), content = content)
            if (position == ToolbarPosition.RIGHT) toolbar()
        }
    }
}
