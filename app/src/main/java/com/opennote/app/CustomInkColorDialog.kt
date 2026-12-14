package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CustomInkColorDialog(initial: Int, allowOpacity: Boolean, onDismiss: () -> Unit, onApply: (Int) -> Unit) {
    val starting = remember(initial) { FloatArray(3).also { android.graphics.Color.colorToHSV(initial, it) } }
    var hue by remember(initial) { mutableFloatStateOf(starting[0]) }
    var saturation by remember(initial) { mutableFloatStateOf(starting[1]) }
    var brightness by remember(initial) { mutableFloatStateOf(starting[2]) }
    var draft by remember(initial) { mutableIntStateOf(initial) }
    fun hex(rgb: Int) = "%06X".format(Locale.ROOT, rgb and 0xFFFFFF)
    var input by remember(initial) { mutableStateOf(hex(initial)) }
    fun updateSpectrum(h: Float, s: Float, v: Float) {
        hue = h; saturation = s; brightness = v
        draft = withInkRgb(draft, Color.hsv(h, s, v).toArgb())
        input = hex(draft)
    }
    val onPick by rememberUpdatedState<(Float, Float) -> Unit>({ s, v -> updateSpectrum(hue, s, v) })
    val validHex = input.length == 6 && input.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Custom color") }, text = {
        Column(Modifier.heightIn(max = 490.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Canvas(Modifier.fillMaxWidth().height(152.dp).clip(RoundedCornerShape(10.dp))
                .semantics { contentDescription = "Color spectrum" }.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun pick(at: Offset) = onPick((at.x / size.width).coerceIn(0f, 1f), 1f - (at.y / size.height).coerceIn(0f, 1f))
                        pick(down.position); down.consume()
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            pick(change.position); change.consume()
                            if (!change.pressed) break
                        }
                    }
                }) {
                drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv(hue, 1f, 1f))))
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                val point = Offset((size.width * saturation).coerceIn(7.dp.toPx(), size.width.coerceAtLeast(14.dp.toPx()) - 7.dp.toPx()),
                    (size.height * (1f - brightness)).coerceIn(7.dp.toPx(), size.height - 7.dp.toPx()))
                drawCircle(Color.Black, 6.dp.toPx(), point, style = Stroke(3.dp.toPx()))
                drawCircle(Color.White, 6.dp.toPx(), point, style = Stroke(1.5.dp.toPx()))
            }
            Text("Hue: ${sliderPercentText(hue, 0f..360f)}", style = MaterialTheme.typography.labelLarge)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxWidth().height(14.dp).clip(CircleShape).background(Brush.horizontalGradient(
                    (0..6).map { Color.hsv(it * 60f, 1f, 1f) })))
                Slider(sliderPercent(hue, 0f..360f), { updateSpectrum(sliderValue(it, 0f..360f), saturation, brightness) },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Hue" }, valueRange = 0f..100f,
                    track = { Spacer(Modifier.fillMaxWidth().height(14.dp)) })
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(32.dp).background(Color(draft), CircleShape).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
                OutlinedTextField(input, { value ->
                    input = value.removePrefix("#").take(6)
                    if (input.length == 6) input.toIntOrNull(16)?.takeIf { it >= 0 }?.let { rgb ->
                        draft = withInkRgb(draft, rgb)
                        val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(draft, it) }
                        if (hsv[1] > 0f) hue = hsv[0]
                        saturation = hsv[1]; brightness = hsv[2]
                    }
                }, Modifier.weight(1f), label = { Text("RGB hex") }, singleLine = true, isError = input.isNotEmpty() && !validHex)
            }
            if (allowOpacity) OpacityControl(draft, onColor = { draft = it })
        }
    }, confirmButton = { TextButton(enabled = validHex, onClick = { onApply(draft) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
