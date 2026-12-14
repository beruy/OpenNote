package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp

/** The label remains available to screen readers; the visible choice is the actual stroke. */
@Composable
fun LinePatternSample(style: ShapeLineStyle, modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface) {
    Canvas(modifier.width(96.dp).height(28.dp).semantics { contentDescription = "${style.label} line" }) {
        val w = 2.5.dp.toPx()
        val path = Path().apply {
            moveTo(4.dp.toPx(),size.height*.7f)
            cubicTo(size.width*.35f,size.height*.7f,size.width*.4f,size.height*.15f,size.width*.55f,size.height*.3f)
            cubicTo(size.width*.7f,size.height*.45f,size.width*.65f,size.height*.8f,size.width-4.dp.toPx(),size.height*.35f)
        }
        drawPath(path,color,style = Stroke(w, cap = StrokeCap.Round,
            pathEffect = lineStyleIntervals(style,w)?.let { PathEffect.dashPathEffect(it) }))
    }
}

@Composable
fun LinePatternPicker(current: ShapeLineStyle, onChange: (ShapeLineStyle) -> Unit, compact: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!compact) Text("Line type",Modifier.weight(1f),style = MaterialTheme.typography.labelLarge)
        Box {
            TextButton(onClick = { open = true }, modifier = Modifier.semantics { contentDescription = "Choose line type" }) {
                LinePatternSample(current,Modifier.width(if (compact) 48.dp else 72.dp).height(28.dp))
            }
            DropdownMenu(open,onDismissRequest = { open = false }) {
                ShapeLineStyle.entries.forEach { candidate ->
                    DropdownMenuItem(
                        modifier = Modifier.semantics { selected = candidate == current },
                        text = { LinePatternSample(candidate,Modifier.width(140.dp).height(32.dp)) },
                        trailingIcon = { if (candidate == current) AppGlyph(AppIcon.CHECK) },
                        onClick = { onChange(candidate);open = false })
                }
            }
        }
    }
}
