package com.opennote.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Each choice uses the actual brush renderer rather than a generic icon. */
@Composable
internal fun BrushStylePicker(current: PenStyle, onStyle: (PenStyle) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val color = MaterialTheme.colorScheme.onSurface.toArgb()
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()
            .semantics { contentDescription = "Choose brush type" }) {
            Text(current.label,Modifier.weight(1f))
            PenPreview(current,color,3f,.5f,modifier = Modifier.fillMaxWidth(.42f).height(32.dp),showDots = false)
            AppGlyph(AppIcon.CHEVRON_DOWN,Modifier.size(18.dp))
        }
        DropdownMenu(open, { open = false }, modifier = Modifier.width(284.dp).heightIn(max = 420.dp)) {
            drawingStyles(true).forEach { candidate ->
                DropdownMenuItem(modifier = Modifier.semantics { selected = candidate == current }, text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(candidate.label,Modifier.weight(1f))
                        PenPreview(candidate,color,3f,.5f,modifier = Modifier.fillMaxWidth(.42f).height(32.dp),showDots = false)
                    }
                }, trailingIcon = { if (candidate == current) AppGlyph(AppIcon.CHECK,Modifier.size(18.dp)) },
                    onClick = { onStyle(candidate);open = false })
            }
        }
    }
}
