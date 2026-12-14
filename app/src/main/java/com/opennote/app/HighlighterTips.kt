package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun HighlighterTipPicker(square: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Line tip appearance",style = MaterialTheme.typography.labelLarge)
            Text(if (square) "Square" else "Round",style = MaterialTheme.typography.bodySmall)
        }
        listOf(true,false).forEach { candidate ->
            val color = if (square == candidate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            Surface(shape = CircleShape,color = if (square == candidate) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant) {
                Box(Modifier.size(48.dp).selectable(square == candidate,role = Role.RadioButton,onClick = { onChange(candidate) })
                    .semantics { contentDescription = if (candidate) "Square highlighter tip" else "Round highlighter tip" },
                    contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(28.dp)) {
                        drawLine(color,Offset(size.width*.3f,size.height*.5f),Offset(size.width*.7f,size.height*.5f),
                            size.height*.5f,cap = if (candidate) StrokeCap.Square else StrokeCap.Round)
                    }
                }
            }
        }
    }
}
