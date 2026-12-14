package com.opennote.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** A consistent 0–100 UI scale, preserving the physical settings stored in existing pages. */
@Composable
internal fun PaperRulingSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit, labelStyle: TextStyle = MaterialTheme.typography.bodyLarge) {
    val percent = ((value - range.start) / (range.endInclusive - range.start) * 100f).coerceIn(0f, 100f)
    Text("$label: ${percent.roundToInt()}%", style = labelStyle)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("0", style = MaterialTheme.typography.labelSmall)
        StandardSlider(value = percent, onValueChange = {
            onValueChange((range.start + (range.endInclusive - range.start) * it.coerceIn(0f, 100f) / 100f)
                .coerceIn(range.start, range.endInclusive))
        }, valueRange = 0f..100f, steps = 99, modifier = Modifier.weight(1f).semantics {
            contentDescription = label
            stateDescription = "${percent.roundToInt()}%"
        })
        Text("100", style = MaterialTheme.typography.labelSmall)
    }
}
