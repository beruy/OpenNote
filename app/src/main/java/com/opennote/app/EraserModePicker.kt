package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp

@Composable
fun EraserModePicker(partial: Boolean, onChange: (Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(true,false).forEach { candidate ->
            FilterChip(selected = partial == candidate,onClick = { onChange(candidate) },
                label = { Text(if (candidate) "Partial" else "Whole stroke") },
                leadingIcon = {
                    val color = MaterialTheme.colorScheme.onSurface
                    Canvas(Modifier.size(32.dp,24.dp)) {
                        val y = size.height*.65f
                        if (candidate) {
                            drawLine(color,Offset(0f,y),Offset(size.width*.35f,y),2.dp.toPx(),StrokeCap.Round)
                            drawLine(color,Offset(size.width*.7f,y),Offset(size.width,y),2.dp.toPx(),StrokeCap.Round)
                        } else drawLine(color.copy(alpha = .3f),Offset(0f,y),Offset(size.width,y),2.dp.toPx(),StrokeCap.Round)
                        drawCircle(color,4.dp.toPx(),Offset(size.width*.5f,size.height*.35f))
                    }
                })
        }
    }
}
