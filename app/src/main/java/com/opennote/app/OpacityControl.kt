package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

fun withInkOpacity(color: Int, opacity: Float): Int = (color and 0xFFFFFF) or
    ((opacity.coerceIn(0f,1f)*255).roundToInt() shl 24)
fun withInkRgb(color: Int, rgb: Int): Int = (color and 0xFF000000.toInt()) or (rgb and 0xFFFFFF)

/** Checkerboard communicates transparency; the solid end always matches the selected RGB. */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun OpacityControl(color: Int, label: String = "Opacity", onValueChangeFinished: (() -> Unit)? = null, onColor: (Int) -> Unit) {
    val alpha = (color ushr 24)/255f
    Column {
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
            Text(label,Modifier.weight(1f),style = MaterialTheme.typography.labelLarge)
            Text(sliderPercentText(alpha, 0.01f..1f),style = MaterialTheme.typography.labelLarge)
        }
        Box(Modifier.fillMaxWidth().height(48.dp),contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxWidth().height(24.dp).clip(RoundedCornerShape(12.dp)).testTag("Opacity gradient")) {
                val tile = 6.dp.toPx()
                var x = 0f; var column = 0
                while (x < size.width) {
                    var y = 0f; var row = 0
                    while (y < size.height) {
                        drawRect(if ((column+row)%2 == 0) Color(0xFFF5F5F5) else Color(0xFFBDBDBD),
                            Offset(x,y),Size(tile,tile)); y += tile; row++
                    }
                    x += tile; column++
                }
                val opaque = Color(color).copy(alpha = 1f)
                drawRect(Brush.horizontalGradient(listOf(opaque.copy(alpha = 0f),opaque)))
            }
            Slider(sliderPercent(alpha, 0.01f..1f),{ onColor(withInkOpacity(color,sliderValue(it, 0.01f..1f))) },Modifier.fillMaxWidth()
                .semantics { contentDescription = label }, valueRange = 0f..100f,
                onValueChangeFinished = onValueChangeFinished,
                thumb = {
                    Box(Modifier.size(20.dp).testTag("Opacity thumb").background(MaterialTheme.colorScheme.onSurface,CircleShape)
                        .border(2.dp,MaterialTheme.colorScheme.surface,CircleShape))
                },
                track = { Spacer(Modifier.fillMaxWidth().height(24.dp)) })
        }
    }
}
